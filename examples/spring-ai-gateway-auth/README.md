# AgentCore Gateway authentication

An agent whose tools come from an AgentCore Gateway over MCP, deployed to AgentCore Runtime twice, once for each authentication setup:

| Profile | Inbound (checked by AgentCore Runtime) | Outbound (added by the agent) |
|---|---|---|
| `iam` | Caller signs with SigV4; Runtime with the IAM authorizer | MCP requests signed with SigV4, using the Runtime execution role → Gateway with the `AWS_IAM` authorizer |
| `jwt` | Caller sends a Cognito access token; Runtime with a JWT authorizer | The same token forwarded → Gateway with a JWT authorizer |

The agent ([`GatewayAgent`](src/main/java/org/springaicommunity/example/gatewayauth/GatewayAgent.java)) has no authentication code. The Gateway credentials are configuration, in [`application-iam.properties`](src/main/resources/application-iam.properties) and [`application-jwt.properties`](src/main/resources/application-jwt.properties):

```properties
agentcore.auth.targets.gateway.url=${GATEWAY_URL}/mcp
agentcore.auth.targets.gateway.type=sigv4                 # iam profile
agentcore.auth.targets.gateway.type=bearer-passthrough    # jwt profile
```

See the [identity module README](../../spring-ai-agentcore-identity/README.md#authenticating-the-agents-calls) for how the targets work.

## Deploy

The [`terraform`](terraform) stack creates everything the example needs and nothing else: an ECR repository, a Lambda tool (`get_weather`), the two Gateways with the tool as target, a Cognito user pool, and the two Runtimes. All resources carry the tag `purpose=spring-ai-agentcore-example-gateway-auth`.

Prerequisites: AWS credentials, Terraform, Docker, Maven, JDK 17+, and access to the model in [`application.properties`](src/main/resources/application.properties).

```bash
cd terraform
terraform init
terraform apply -target=aws_ecr_repository.agent   # the repository for the image
./build-and-push.sh                                 # builds the linux/arm64 image and pushes it
terraform apply                                     # Gateways, Cognito, Lambda, Runtimes
```

## Invoke

```bash
./invoke-iam.sh "What is the weather in Paris?"   # AWS CLI, SigV4
./invoke-jwt.sh "What is the weather in Berlin?"  # creates a Cognito user, sends its access token

# the same, streamed as server-sent events: the tools are called after the
# invocation method has returned
STREAM=true ./invoke-iam.sh "What is the weather in Paris?"
STREAM=true ./invoke-jwt.sh "What is the weather in Berlin?"
```

All answer with the Lambda's forecast (sunny, 21°C). Without a token, the JWT Runtime answers `401`.

## Run locally

With the `iam` profile the agent runs locally against the deployed IAM Gateway, signing with your AWS credentials (they need `bedrock-agentcore:InvokeGateway` on the Gateway):

```bash
GATEWAY_URL=$(terraform -chdir=terraform output -raw iam_gateway_url | sed 's|/mcp$||') \
  mvn spring-boot:run -Dspring-boot.run.profiles=iam
curl -X POST localhost:8080/invocations -H 'Content-Type: application/json' -d '{"prompt":"What is the weather in Paris?"}'
```

## Clean up

```bash
cd terraform && terraform destroy
```

The Runtime and Lambda log groups (`/aws/bedrock-agentcore/runtimes/springAiGwAuth*`, `/aws/lambda/springAiGwAuth-weather`) are created by the services; delete them in CloudWatch if you no longer need them.
