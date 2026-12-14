data "aws_caller_identity" "current" {}

locals {
  account_id = data.aws_caller_identity.current.account_id
  image_tag  = fileexists("${path.module}/image-version.txt") ? trimspace(file("${path.module}/image-version.txt")) : var.image_tag
  image_uri  = "${aws_ecr_repository.agent.repository_url}:${local.image_tag}"
}

# ---------------------------------------------------------------------------
# Agent image
# ---------------------------------------------------------------------------

resource "aws_ecr_repository" "agent" {
  name         = lower(var.name)
  force_delete = true
}

# ---------------------------------------------------------------------------
# Users: Cognito issues the JWTs that the JWT Runtime and the JWT Gateway accept
# ---------------------------------------------------------------------------

resource "aws_cognito_user_pool" "users" {
  name = "${var.name}-users"

  password_policy {
    minimum_length    = 8
    require_lowercase = true
    require_numbers   = true
    require_symbols   = false
    require_uppercase = true
  }
}

resource "aws_cognito_user_pool_client" "agent" {
  name                = "${var.name}-client"
  user_pool_id        = aws_cognito_user_pool.users.id
  generate_secret     = false
  explicit_auth_flows = ["ALLOW_USER_PASSWORD_AUTH", "ALLOW_REFRESH_TOKEN_AUTH"]
}

locals {
  cognito_discovery_url = "https://cognito-idp.${var.region}.amazonaws.com/${aws_cognito_user_pool.users.id}/.well-known/openid-configuration"
}

# ---------------------------------------------------------------------------
# Tool: a Lambda function behind both Gateways
# ---------------------------------------------------------------------------

data "archive_file" "weather" {
  type        = "zip"
  source_file = "${path.module}/lambda/weather.py"
  output_path = "${path.module}/.build/weather.zip"
}

resource "aws_iam_role" "weather_lambda" {
  name = "${var.name}WeatherLambdaRole"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "lambda.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_iam_role_policy_attachment" "weather_lambda_logs" {
  role       = aws_iam_role.weather_lambda.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"
}

resource "aws_lambda_function" "weather" {
  function_name    = "${var.name}-weather"
  role             = aws_iam_role.weather_lambda.arn
  runtime          = "python3.12"
  handler          = "weather.handler"
  filename         = data.archive_file.weather.output_path
  source_code_hash = data.archive_file.weather.output_base64sha256
}

# ---------------------------------------------------------------------------
# Gateways: one with the AWS_IAM authorizer, one with a JWT authorizer
# ---------------------------------------------------------------------------

resource "aws_iam_role" "gateway" {
  name = "${var.name}GatewayRole"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "bedrock-agentcore.amazonaws.com" }
      Action    = "sts:AssumeRole"
      Condition = { StringEquals = { "aws:SourceAccount" = local.account_id } }
    }]
  })
}

resource "aws_iam_role_policy" "gateway" {
  name = "InvokeWeatherTool"
  role = aws_iam_role.gateway.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = "lambda:InvokeFunction"
      Resource = aws_lambda_function.weather.arn
    }]
  })
}

resource "aws_bedrockagentcore_gateway" "iam" {
  name            = "${lower(var.name)}-iam"
  role_arn        = aws_iam_role.gateway.arn
  authorizer_type = "AWS_IAM"
  protocol_type   = "MCP"
}

resource "aws_bedrockagentcore_gateway" "jwt" {
  name            = "${lower(var.name)}-jwt"
  role_arn        = aws_iam_role.gateway.arn
  authorizer_type = "CUSTOM_JWT"
  protocol_type   = "MCP"

  authorizer_configuration {
    custom_jwt_authorizer {
      discovery_url   = local.cognito_discovery_url
      allowed_clients = [aws_cognito_user_pool_client.agent.id]
    }
  }
}

locals {
  gateways = {
    iam = aws_bedrockagentcore_gateway.iam.gateway_id
    jwt = aws_bedrockagentcore_gateway.jwt.gateway_id
  }
}

resource "aws_bedrockagentcore_gateway_target" "weather" {
  for_each           = local.gateways
  name               = "weather"
  gateway_identifier = each.value

  credential_provider_configuration {
    gateway_iam_role {}
  }

  target_configuration {
    mcp {
      lambda {
        lambda_arn = aws_lambda_function.weather.arn
        tool_schema {
          inline_payload {
            name        = "get_weather"
            description = "Current weather of a city"
            input_schema {
              type = "object"
              property {
                name        = "city"
                type        = "string"
                description = "Name of the city"
                required    = true
              }
            }
          }
        }
      }
    }
  }
}

# ---------------------------------------------------------------------------
# Runtimes: the same image, one with the IAM authorizer (the default), one with
# the JWT authorizer
# ---------------------------------------------------------------------------

resource "aws_iam_role" "runtime" {
  name = "${var.name}RuntimeRole"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "bedrock-agentcore.amazonaws.com" }
      Action    = "sts:AssumeRole"
      Condition = {
        StringEquals = { "aws:SourceAccount" = local.account_id }
        ArnLike      = { "aws:SourceArn" = "arn:aws:bedrock-agentcore:${var.region}:${local.account_id}:*" }
      }
    }]
  })
}

resource "aws_iam_role_policy" "runtime" {
  name = "AgentExecution"
  role = aws_iam_role.runtime.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "PullImage"
        Effect   = "Allow"
        Action   = ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer"]
        Resource = aws_ecr_repository.agent.arn
      },
      {
        Sid      = "EcrToken"
        Effect   = "Allow"
        Action   = "ecr:GetAuthorizationToken"
        Resource = "*"
      },
      {
        Sid      = "Logs"
        Effect   = "Allow"
        Action   = ["logs:CreateLogGroup", "logs:CreateLogStream", "logs:PutLogEvents", "logs:DescribeLogStreams"]
        Resource = "arn:aws:logs:${var.region}:${local.account_id}:log-group:/aws/bedrock-agentcore/runtimes/*"
      },
      {
        Sid      = "Logs2"
        Effect   = "Allow"
        Action   = "logs:DescribeLogGroups"
        Resource = "arn:aws:logs:${var.region}:${local.account_id}:log-group:*"
      },
      {
        Sid    = "Model"
        Effect = "Allow"
        Action = ["bedrock:InvokeModel", "bedrock:InvokeModelWithResponseStream"]
        Resource = [
          "arn:aws:bedrock:*::foundation-model/*",
          "arn:aws:bedrock:*:${local.account_id}:inference-profile/*"
        ]
      },
      {
        # SigV4 to the IAM Gateway is signed with this role's credentials
        Sid      = "InvokeIamGateway"
        Effect   = "Allow"
        Action   = "bedrock-agentcore:InvokeGateway"
        Resource = aws_bedrockagentcore_gateway.iam.gateway_arn
      }
    ]
  })
}

resource "aws_bedrockagentcore_agent_runtime" "iam" {
  agent_runtime_name = "${var.name}Iam"
  role_arn           = aws_iam_role.runtime.arn

  agent_runtime_artifact {
    container_configuration {
      container_uri = local.image_uri
    }
  }

  network_configuration {
    network_mode = "PUBLIC"
  }

  environment_variables = {
    SPRING_PROFILES_ACTIVE = "iam"
    GATEWAY_URL            = trimsuffix(aws_bedrockagentcore_gateway.iam.gateway_url, "/mcp")
  }

  depends_on = [aws_iam_role_policy.runtime]
}

resource "aws_bedrockagentcore_agent_runtime" "jwt" {
  agent_runtime_name = "${var.name}Jwt"
  role_arn           = aws_iam_role.runtime.arn

  agent_runtime_artifact {
    container_configuration {
      container_uri = local.image_uri
    }
  }

  network_configuration {
    network_mode = "PUBLIC"
  }

  authorizer_configuration {
    custom_jwt_authorizer {
      discovery_url   = local.cognito_discovery_url
      allowed_clients = [aws_cognito_user_pool_client.agent.id]
    }
  }

  # the agent forwards the caller's token to the JWT Gateway
  request_header_configuration {
    request_header_allowlist = ["Authorization"]
  }

  environment_variables = {
    SPRING_PROFILES_ACTIVE = "jwt"
    GATEWAY_URL            = trimsuffix(aws_bedrockagentcore_gateway.jwt.gateway_url, "/mcp")
  }

  depends_on = [aws_iam_role_policy.runtime]
}
