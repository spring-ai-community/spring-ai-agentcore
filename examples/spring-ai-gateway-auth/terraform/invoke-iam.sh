#!/bin/bash
# Inbound: the AWS CLI signs the call to the IAM Runtime with SigV4.
# Outbound: the agent signs its MCP calls to the IAM Gateway with SigV4.
set -euo pipefail
cd "$(dirname "$0")"

PROMPT="${1:-What is the weather in Paris?}"
ARN=$(terraform output -raw iam_agent_runtime_arn)
REGION=$(echo "$ARN" | cut -d: -f4)
SESSION="iam-session-$(date +%s)-0123456789abcdefghij"

aws bedrock-agentcore invoke-agent-runtime \
  --agent-runtime-arn "$ARN" \
  --runtime-session-id "$SESSION" \
  --content-type application/json \
  --payload "$(printf '{"prompt":"%s"}' "$PROMPT" | base64)" \
  --region "$REGION" \
  /dev/stdout
echo
