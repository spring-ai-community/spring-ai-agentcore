# Spring AI AgentCore Web Search

A Spring AI tool, `webSearch`, backed by the AWS-managed [AgentCore Web Search](https://docs.aws.amazon.com/bedrock-agentcore/latest/APIReference/API_InvokeWebSearch.html) (`InvokeWebSearch`). The model searches the web and gets ranked results with title, URL, publication date and an extract of the page text. No Gateway or browser session is needed.

## Usage

```xml
<dependency>
    <groupId>org.springaicommunity</groupId>
    <artifactId>spring-ai-agentcore-web-search</artifactId>
</dependency>
```

```java
@Bean
ChatClient chatClient(ChatClient.Builder builder,
        @Qualifier("webSearchToolCallbackProvider") ToolCallbackProvider webSearch) {
    return builder.defaultToolCallbacks(webSearch).build();
}
```

Without an LLM, call `AgentCoreWebSearchClient.search(WebSearchRequest.of("query"))`.

The model can set, per call:

- `query`: up to 200 characters
- `maxResults`: limited by `max-results`
- `includeDomains` and `excludeDomains`
- `publishedAfter`: an ISO-8601 date, such as `2026-12-01`

## Configuration

| Property | Default | Description |
|---|---|---|
| `agentcore.web-search.web-search-id` | `web-search.v1` | The web search tool |
| `agentcore.web-search.max-results` | `5` | Results per call when the model asks for none, and the most it can ask for (1–25) |
| `agentcore.web-search.max-text-length` | `2000` | Maximum length of the page text of each result |
| `agentcore.web-search.country` | – | ISO 3166-1 alpha-2 code to refine the results for, such as `DE` (`GB`, not `UK`) |
| `agentcore.web-search.include-domains` | – | The only domains to search; the model can narrow them, not widen them |
| `agentcore.web-search.exclude-domains` | – | Domains never to return, in addition to the ones the model excludes |
| `agentcore.web-search.tool-description` | built in | The tool description for the model |

The auto-configuration backs off for your own `AgentCoreWebSearchClient`, for a bean named `webSearchToolCallbackProvider` and for a `BedrockAgentCoreClient`. Define your own `BedrockAgentCoreClient` to choose the region.

## IAM

```json
{
  "Effect": "Allow",
  "Action": "bedrock-agentcore:InvokeWebSearch",
  "Resource": "arn:aws:bedrock-agentcore:<region>:aws:tool/web-search.v1"
}
```

## Security

Results contain text from third-party websites, which can include instructions meant to manipulate the model (prompt injection). The default tool description tells the model to treat page text as data. Limit the sources with `include-domains` or `exclude-domains`, and do not give the same agent tools that act on sensitive data without review.

## Errors

- **Invalid input:** an empty query, a query over 200 characters, or a date that isn't ISO-8601 is reported to the model as a tool error, so the model can correct it.
- **Service errors:** these are reported the same way. The AWS SDK retries throttling (429) and 503 errors.

## Integration tests

```bash
AGENTCORE_IT=true AWS_REGION=us-east-1 mvn verify -Pintegration -pl spring-ai-agentcore-web-search
```
