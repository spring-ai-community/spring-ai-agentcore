# Spring AI AgentCore Starter

A Spring Boot starter that enables existing Spring Boot applications to conform to the Amazon AgentCore Runtime contract with minimal configuration.

## Features

- **Auto-configuration**: Automatically sets up AgentCore endpoints when added as dependency
- **Annotation-based**: Simple `@AgentCoreInvocation` annotation to mark agent methods
- **SSE Streaming**: Server-Sent Events support with `Flux<String>` return types
- **Smart health checks**: Built-in `/ping` endpoint with Spring Boot Actuator integration
- **Async task tracking**: Convenient methods for background task tracking
- **Rate limiting**: Built-in Bucket4j throttling for invocations and ping endpoints

## Quick Start

### 1. Add Dependency

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springaicommunity</groupId>
            <artifactId>spring-ai-agentcore-bom</artifactId>
            <version>${version}</version>  <!-- Use latest: 1.0.0-RC2, 1.0.0-RC3, etc. -->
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

    <!-- Choose one web stack. -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <!-- Or use spring-boot-starter-webflux for a reactive Netty application. -->
</dependencies>
```

### 2. Create Agent Method

```java
@Service
public class MyAgentService {

    @AgentCoreInvocation
    public String handleUserPrompt(MyRequest request) {
        return "You said: " + request.prompt;
    }
}
```

### 3. Run Application

The application will automatically expose:
- `POST /invocations` - Agent processing endpoint
- `GET /ping` - Health check endpoint

## Supported Method Signatures

### Basic POJO Method
```java
@AgentCoreInvocation
public MyResponse processRequest(MyRequest request) {
    return new MyResponse("Processed: " + request.prompt());
}

record MyRequest(String prompt) {}
record MyResponse(String message) {}
```

### With AgentCore Context
```java
@AgentCoreInvocation
public MyResponse processWithContext(MyRequest request, AgentCoreContext context) {
    var sessionId = context.getHeader(AgentCoreHeaders.SESSION_ID);
    return new MyResponse("Session " + sessionId + ": " + request.prompt());
}
```

### Map Method (Flexible)
```java
@AgentCoreInvocation
public Map<String, Object> processData(Map<String, Object> data) {
    return Map.of(
        "input", data,
        "response", "Processed: " + data.get("message"),
        "timestamp", System.currentTimeMillis()
    );
}
```

### String Method (text/plain support)
```java
@AgentCoreInvocation
public String handlePrompt(String prompt) {
    return "Response: " + prompt;
}
```

### Binary Response with byte[]
#### Option A: return byte[] directly, requires to add parameter "--accept" with value "application/octet-stream" in invoke-agent-runtime
```java
@AgentCoreInvocation
public byte[] generateBinaryData(MyRequest request) {
  return ("Binary response for: " + request.prompt()).getBytes();
}
```

#### Option B: wrap byte[] into ResponseEntity
```java
@AgentCoreInvocation
public ResponseEntity<byte[]> generateBinaryData(MyRequest request) {
    return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(("Binary response for: " + request.prompt()).getBytes());
}
```

### Binary Streaming with InputStream
#### Option A: return InputStreamResource directly, requires to add parameter "--accept" with value "application/octet-stream" in invoke-agent-runtime
```java
@AgentCoreInvocation
public InputStreamResource streamBinaryData(String prompt) {
  InputStream stream = new ByteArrayInputStream(("Stream: " + prompt).getBytes());
  return new InputStreamResource(stream);
}
```

#### Option B: wrap InputStreamResource into ResponseEntity
```java
@AgentCoreInvocation
public ResponseEntity<InputStreamResource> streamBinaryData(String prompt) {
    InputStream stream = new ByteArrayInputStream(("Stream: " + prompt).getBytes());
    return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(new InputStreamResource(stream));
}
```

### SSE Streaming with Spring AI
```java
@AgentCoreInvocation
public Flux<String> streamingAgent(String prompt) {
    return chatClient.prompt().user(prompt).stream().content();
}
```

## Configuration

The starter uses fixed configuration per AgentCore contract:
- **Port**: 8080 (required by AgentCore)
- **Endpoints**: `/invocations`, `/ping` (fixed paths)
- **Health Integration**: Automatically integrates with Spring Boot Actuator when available

### Health Monitoring

The `/ping` endpoint provides intelligent health monitoring:

**Without Spring Boot Actuator:**
- Returns static "Healthy" status
- Always responds with HTTP 200

**With Spring Boot Actuator:**
```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```
- Integrates with Actuator health checks
- Maps Actuator status to AgentCore format:
  - `UP` → "Healthy" (HTTP 200)
  - `DOWN` → "Unhealthy" (HTTP 503)
  - Other → "Unknown" (HTTP 503)
- Tracks status change timestamps
- Thread-safe concurrent access

### Background Task Tracking

Amazon AgentCore Runtime monitors agent health and may shut down agents that appear idle. When your agent starts long-running background tasks (like file processing, data analysis, or calling other long-running agents), the runtime needs to know the agent is still actively working to avoid premature termination.

The starter includes `AgentCoreTaskTracker` to communicate this state to the runtime:

```java
@AgentCoreInvocation
public String asyncTaskHandling(MyRequest request, AgentCoreContext context) {
    agentCoreTaskTracker.increment();  // Tell runtime: "I'm starting background work"

    CompletableFuture.runAsync(() -> {
        // Long-running background work
    }).thenRun(agentCoreTaskTracker::decrement);  // Tell runtime: "Background work completed"

    return "Task started";
}
```

The '/ping' endpoint will return **HealthyBusy** while the AgentCoreTaskTracker is greater than 0.

**How the Runtime Uses This Information:**
- **"Healthy"**: Agent is ready, no background tasks → Runtime may scale down if idle
- **"HealthyBusy"**: Agent is healthy but actively processing → Runtime keeps agent alive
- **"Unhealthy"**: Agent has issues → Runtime may restart or replace agent

This prevents the runtime from shutting down your agent while it's processing important background work.

No additional configuration is required.

### Rate Limiting

The starter includes built-in rate limiting using Bucket4j to protect against excessive requests. Rate limiting is deactivated by default and will be active only if limits are defined in properties.

**Configuration:**
```properties
# Customize rate limits in requests per minute (optional)
agentcore.throttle.invocations-limit=50
agentcore.throttle.ping-limit=200
```

**Rate Limit Response (429):**
```json
{"error":"Rate limit exceeded"}
```

Rate limits are applied per client and reset every minute. A client is identified by the remote address of the connection, and IPv6 addresses are grouped by their `/64` prefix. Request headers such as `X-Forwarded-For` are not read, because clients can set them to any value. The limits apply to the endpoints however their path is written (for example `/invocations;x=1` or `/%69nvocations`) and under a context path or WebFlux base path.

Behind a load balancer or reverse proxy, every request comes from the proxy's address, so all clients share one limit unless the server replaces the remote address with the client's. Only some forwarded-header setups do that safely:

| Setup | Remote address used for the limit |
|---|---|
| Default (no forwarded-header support) | The connection's peer. Safe, but one limit for everyone behind a proxy |
| Tomcat with `server.forward-headers-strategy=native` | The rightmost `X-Forwarded-For` entry that is not a trusted proxy. Trusted proxies match `server.tomcat.remoteip.internal-proxies`, which defaults to all private and loopback addresses: restrict it to your proxies' addresses if other hosts on the private network can reach the application |
| Reactor Netty (WebFlux) with `native` | The leftmost `X-Forwarded-For` value, which clients can set |
| `server.forward-headers-strategy=framework` (servlet or WebFlux) | The leftmost `X-Forwarded-For` value, which clients can set |

Spring Boot turns on `native` by itself when it detects Kubernetes. For a WebFlux application on Kubernetes, set `server.forward-headers-strategy=none` unless the proxy in front of it replaces `X-Forwarded-For` rather than appending to it.

## API Reference

### POST /invocations

**Request (defined by user):**
```json
{
  "prompt": "Your prompt here"
}
```

**Success Response (200) (defined by user):**
```json
{
  "response": "Agent response",
  "status": "success"
}
```

**Error Responses:**

| Exception thrown by the `@AgentCoreInvocation` method | HTTP status |
|---|---|
| `IllegalArgumentException`, for example from `AgentCoreMemoryConversationIdParser` when the user or session id is missing | 400 |
| `ResponseStatusException` | the exception's status, for example `new ResponseStatusException(HttpStatus.BAD_REQUEST, "...")` |
| Any other exception | 500 |

Throw `IllegalArgumentException` (or `ResponseStatusException`) for invalid caller input, so that client errors don't show up as server faults. The mapping applies to exceptions thrown by the method itself; once a streaming response (`Flux`, SSE) has started, the status can no longer change.

On AgentCore Runtime, the `InvokeAgentRuntime` caller does not receive this status as the HTTP status. A 400 from the container reaches the caller as `RuntimeClientError` (HTTP 424), with the container's status only in the message: `Received error (400) from runtime. Please check your CloudWatch logs for more information.` The response body is not forwarded. Direct calls to the container, for example when running locally, receive the status and body unchanged.

### GET /ping

**Response (200):**
```json
{
  "status": "Healthy",
  "time_of_last_update": 1697123456
}
```

**Response (503) - When Actuator detects issues:**
```json
{
  "status": "Unhealthy",
  "time_of_last_update": 1697123456
}
```

## Examples

See the `examples/` directory for complete working examples:

- **`simple-spring-boot-app/`** - Minimal AgentCore agent with async task tracking
- **`spring-ai-sse-chat-client/`** - SSE streaming with Spring AI and Amazon Bedrock
- **`spring-ai-simple-chat-client/`** - Traditional Spring AI integration (without AgentCore starter)

## Requirements

- Java 17+
- Spring Boot 4.x
- Maven or Gradle

## License

This project is licensed under the Apache License 2.0.