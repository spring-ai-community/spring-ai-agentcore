# Spring AI AgentCore SDK

[![Maven Central](https://img.shields.io/maven-central/v/org.springaicommunity/spring-ai-agentcore-bom?label=Maven%20Central)](https://central.sonatype.com/artifact/org.springaicommunity/spring-ai-agentcore-bom)

📖 **[Documentation](https://springaicommunity.mintlify.app/projects/incubating/spring-ai-bedrock-agentcore)**

An open-source library that brings Amazon Bedrock AgentCore capabilities into Spring AI through familiar patterns: annotations, auto-configuration, and composable advisors.

## Modules

| Module | Description |
|--------|-------------|
| [Runtime Starter](spring-ai-agentcore-runtime-starter/) | Auto-configures `/invocations` and `/ping` endpoints, SSE streaming, health checks, rate limiting |
| [Identity](spring-ai-agentcore-identity/) | Workload tokens, API keys, OAuth 2.0 credentials, Runtime header integration, reactive propagation |
| [Payments](spring-ai-agentcore-payments/) | x402 payments for paid APIs and content: paying tool wrapper, paid HTTP tool, payment session budgets |
| [Memory](spring-ai-agentcore-memory/) | Short-term (conversation history) and long-term memory (semantic, preferences, summaries, episodic) |
| [Browser](spring-ai-agentcore-browser/) | Web navigation, content extraction, screenshots, form interaction via Playwright |
| [Code Interpreter](spring-ai-agentcore-code-interpreter/) | Secure Python/JavaScript/TypeScript execution with file retrieval |
| [Web Search](spring-ai-agentcore-web-search/) | `webSearch` tool backed by the AWS-managed AgentCore Web Search, with domain, date and result limits |
| [Artifact Store](spring-ai-agentcore-artifact-store/) | Session-scoped, TTL-based storage for generated files |
| [Common](spring-ai-agentcore-common/) | Shared utilities — automatic User-Agent tagging for AWS SDK clients |
| [BOM](spring-ai-agentcore-bom/) | Bill of Materials for version alignment |

## Quick Start

Add the BOM (use the latest version from the Maven Central badge above) and the
modules you need. Importing the BOM aligns every module version, so the module
dependencies below are declared without a `<version>`:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springaicommunity</groupId>
            <artifactId>spring-ai-agentcore-bom</artifactId>
            <version>LATEST_VERSION</version> <!-- see the Maven Central badge above -->
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>org.springaicommunity</groupId>
        <artifactId>spring-ai-agentcore-runtime-starter</artifactId>
    </dependency>
    <!-- Add as needed -->
    <dependency>
        <groupId>org.springaicommunity</groupId>
        <artifactId>spring-ai-agentcore-identity</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springaicommunity</groupId>
        <artifactId>spring-ai-agentcore-memory</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springaicommunity</groupId>
        <artifactId>spring-ai-agentcore-browser</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springaicommunity</groupId>
        <artifactId>spring-ai-agentcore-code-interpreter</artifactId>
    </dependency>
</dependencies>
```

Create an agent with memory, browser, and code interpreter:

```java
@Service
public class MyAgent {

    private final ChatClient chatClient;
    private final AgentCoreSessionMemory memory;

    public MyAgent(
            ChatClient.Builder builder,
            AgentCoreSessionMemory memory,
            @Qualifier("browserToolCallbackProvider") ToolCallbackProvider browserTools,
            @Qualifier("codeInterpreterToolCallbackProvider") ToolCallbackProvider codeInterpreterTools) {
        this.memory = memory;
        this.chatClient = builder
                .defaultToolCallbacks(browserTools, codeInterpreterTools)
                .build();
    }

    @AgentCoreInvocation
    public Flux<String> chat(PromptRequest request, AgentCoreContext context) {
        String sessionId = context.getHeader(AgentCoreHeaders.SESSION_ID);

        return chatClient.prompt()
                .user(request.prompt())
                .advisors(memory.advisors)
                .advisors(a -> a.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY,
                        AgentCoreMemoryConversationIdParser.of("user", sessionId)))
                .stream()
                .content();
    }
}

record PromptRequest(String prompt) {}
```

This gives you a production-ready agent with streaming, conversation memory, web browsing, and code execution — deployed to AgentCore Runtime or standalone.

> Memory uses the Spring AI Session API. The ChatMemory API, deprecated in Spring AI 2.1,
> is still available on request; see the [memory module README](spring-ai-agentcore-memory/README.md#session-api-spring-ai-session).

## Deployment

The SDK supports two deployment models:

- **AgentCore Runtime** — Fully managed: package as ARM64 container, push to ECR, create a runtime. Scales to zero, pay-per-use.
- **Standalone** — Use any module independently on EKS, ECS, EC2, or on-premises.

See [examples/terraform/](examples/terraform/) for infrastructure-as-code with IAM and OAuth2 authentication.

## Examples

| Example | Description |
|---------|-------------|
| [simple-spring-boot-app](examples/simple-spring-boot-app/) | Minimal agent with request handling |
| [spring-ai-sse-chat-client](examples/spring-ai-sse-chat-client/) | Streaming responses with SSE |
| [spring-ai-memory-integration](examples/spring-ai-memory-integration/) | Short-term and long-term memory |
| [spring-ai-identity](examples/spring-ai-identity/) | Standalone JWT exchange, API-key retrieval, and OAuth credential retrieval |
| [spring-ai-identity-agentcore](examples/spring-ai-identity-agentcore/) | Ambient Runtime workload-token and API-key retrieval |
| [spring-ai-extended-chat-client](examples/spring-ai-extended-chat-client/) | OAuth auth with per-user memory isolation |
| [spring-ai-browser](examples/spring-ai-browser/) | Web browsing and screenshots |
| [spring-ai-web-search](examples/spring-ai-web-search/) | Answering with current web results and cited sources |
| [spring-ai-payments](examples/spring-ai-payments/) | Paying for x402 APIs: interceptor, `paidHttpRequest` tool and own integration |
| [spring-ai-simple-chat-client](examples/spring-ai-simple-chat-client/) | Traditional Spring AI (without runtime starter) |
| [spring-ai-reactive-runtime](examples/spring-ai-reactive-runtime/) | AgentCore runtime on a reactive (Netty) server with reactive throttling |

## Requirements

- Java 17+
- Spring Boot 4.x
- An AWS account

## Development

```bash
mvn clean install              # Build
mvn test                       # Unit tests
mvn spring-javaformat:apply    # Format (required before commit)
```

### Building the examples

The [`examples/`](examples/) tree is a separate multi-module Maven build that depends on
the AgentCore modules. Run `mvn -DskipTests install` at the repo root first so the
examples can resolve the locally built snapshot artifacts, then:

```bash
mvn clean verify -f examples/pom.xml
```

Each module also has an [AGENTS.md](AGENTS.md) file providing context for AI coding assistants (project structure, conventions, key classes).

## License

Apache License 2.0
