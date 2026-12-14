#!/bin/bash
# Builds the agent image (linux/arm64, as AgentCore Runtime requires) and pushes it to
# the ECR repository of this stack. Run `terraform apply -target=aws_ecr_repository.agent` first.
set -euo pipefail
cd "$(dirname "$0")"

REPO_URL=$(terraform output -raw ecr_repository_url)
REGION=$(echo "$REPO_URL" | cut -d. -f4)
VERSION="v$(date +%Y%m%d-%H%M%S)"

# the library modules from this repository, then the example
(cd ../../.. && mvn -q install -DskipTests -pl spring-ai-agentcore-runtime-starter,spring-ai-agentcore-identity -am)
(cd .. && mvn -q clean package -DskipTests)

docker build --platform linux/arm64 -t "$REPO_URL:$VERSION" ..
aws ecr get-login-password --region "$REGION" | docker login --username AWS --password-stdin "${REPO_URL%%/*}"
docker push "$REPO_URL:$VERSION"
echo "$VERSION" > image-version.txt
echo "Pushed $REPO_URL:$VERSION"
