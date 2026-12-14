output "ecr_repository_url" {
  value = aws_ecr_repository.agent.repository_url
}

output "iam_gateway_url" {
  value = aws_bedrockagentcore_gateway.iam.gateway_url
}

output "jwt_gateway_url" {
  value = aws_bedrockagentcore_gateway.jwt.gateway_url
}

output "iam_agent_runtime_arn" {
  value = aws_bedrockagentcore_agent_runtime.iam.agent_runtime_arn
}

output "jwt_agent_runtime_arn" {
  value = aws_bedrockagentcore_agent_runtime.jwt.agent_runtime_arn
}

output "cognito_user_pool_id" {
  value = aws_cognito_user_pool.users.id
}

output "cognito_client_id" {
  value = aws_cognito_user_pool_client.agent.id
}
