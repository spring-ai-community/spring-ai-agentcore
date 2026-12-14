#!/bin/bash
# Inbound: the caller sends a Cognito access token; the JWT Runtime verifies it.
# Outbound: the agent forwards the same token to the JWT Gateway.
set -euo pipefail
cd "$(dirname "$0")"

PROMPT="${1:-What is the weather in Paris?}"
STREAM="${STREAM:-false}"   # STREAM=true streams the answer as server-sent events
ACCEPT=$([ "$STREAM" = true ] && echo text/event-stream || echo application/json)
USERNAME="${USERNAME:-demo-user}"
PASSWORD="${PASSWORD:-DemoPassword1}"
ARN=$(terraform output -raw jwt_agent_runtime_arn)
REGION=$(echo "$ARN" | cut -d: -f4)
POOL_ID=$(terraform output -raw cognito_user_pool_id)
CLIENT_ID=$(terraform output -raw cognito_client_id)
SESSION="jwt-session-$(date +%s)-0123456789abcdefghij"

if ! aws cognito-idp admin-get-user --user-pool-id "$POOL_ID" --username "$USERNAME" --region "$REGION" >/dev/null 2>&1; then
  aws cognito-idp admin-create-user --user-pool-id "$POOL_ID" --username "$USERNAME" \
    --message-action SUPPRESS --region "$REGION" >/dev/null
  aws cognito-idp admin-set-user-password --user-pool-id "$POOL_ID" --username "$USERNAME" \
    --password "$PASSWORD" --permanent --region "$REGION"
fi

TOKEN=$(aws cognito-idp initiate-auth --client-id "$CLIENT_ID" --auth-flow USER_PASSWORD_AUTH \
  --auth-parameters "USERNAME=$USERNAME,PASSWORD=$PASSWORD" --region "$REGION" \
  --query AuthenticationResult.AccessToken --output text)

ENCODED_ARN=$(python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$ARN")
curl -sS -X POST "https://bedrock-agentcore.$REGION.amazonaws.com/runtimes/$ENCODED_ARN/invocations?qualifier=DEFAULT" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -H "Accept: $ACCEPT" \
  -H "X-Amzn-Bedrock-AgentCore-Runtime-Session-Id: $SESSION" \
  -d "$(printf '{"prompt":"%s","stream":%s}' "$PROMPT" "$STREAM")"
echo
