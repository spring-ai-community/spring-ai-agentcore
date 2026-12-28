# Spring AI Web Search Example

Asks the model a question about current events. The model answers with the `webSearch` tool from `spring-ai-agentcore-web-search` and cites the URLs it used.

## Prerequisites

- Java 17+ and Maven
- AWS credentials allowed to invoke the Bedrock model and `bedrock-agentcore:InvokeWebSearch` (see the [module README](../../spring-ai-agentcore-web-search/README.md#iam))

## Running

```bash
# From the project root
mvn clean install -DskipTests

cd examples/spring-ai-web-search
mvn spring-boot:run
# or with another question
mvn spring-boot:run -Dspring-boot.run.arguments=--app.question="What is new in Amazon Bedrock AgentCore?"
```

## Configuration

See `src/main/resources/application.properties`. To restrict the search, set `agentcore.web-search.include-domains` or `agentcore.web-search.exclude-domains`.
