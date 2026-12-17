# Spring AI AgentCore Evaluations

This module provides integration with Amazon Bedrock AgentCore Evaluate API for evaluating agent responses in Spring AI applications.

## Features

- **Built-in Evaluators**: Use pre-built evaluators like `Builtin.Helpfulness`, `Builtin.Correctness`
- **Custom Evaluators**: Support for custom evaluators created via the AgentCore control plane
- **Spring AI Advisor Integration**: Seamlessly integrate with ChatClient via `CallAdvisor` and `StreamAdvisor`
- **Async Evaluation**: Non-blocking evaluation by default
- **Sampling**: Configure evaluation sample rate to control costs
- **Micrometer Metrics**: Built-in metrics for monitoring evaluation scores, latency, and errors
- **Callbacks**: Custom callbacks for evaluation events
- **Online Evaluation**: Span attributes that let AgentCore score the agent's traces in CloudWatch

## Quick Start

### 1. Add Dependency

```xml
<dependency>
    <groupId>org.springaicommunity</groupId>
    <artifactId>spring-ai-agentcore-evaluations</artifactId>
    <version>${spring-ai-agentcore.version}</version>
</dependency>
```

### 2. Configure Properties

```yaml
spring:
  ai:
    agentcore:
      evaluations:
        enabled: true
        region: us-east-1
        evaluator-ids:
          - Builtin.Helpfulness
          - Builtin.Correctness
        async: true
        sample-rate: 1.0
        metrics-enabled: true
```

### 3. Use with ChatClient

```java
@Autowired
private AgentCoreEvaluationAdvisor evaluationAdvisor;

@Autowired
private ChatClient.Builder chatClientBuilder;

public String chat(String userMessage) {
    ChatClient chatClient = chatClientBuilder
        .defaultAdvisors(evaluationAdvisor)
        .build();
    
    return chatClient.prompt()
        .user(userMessage)
        .call()
        .content();
}
```

## Configuration Properties

| Property | Description | Default |
|----------|-------------|---------|
| `spring.ai.agentcore.evaluations.enabled` | Enable/disable evaluations | `false` |
| `spring.ai.agentcore.evaluations.region` | AWS region for AgentCore | SDK default region chain |
| `spring.ai.agentcore.evaluations.evaluator-ids` | List of evaluator IDs | `[Builtin.Helpfulness]` |
| `spring.ai.agentcore.evaluations.async` | Run evaluations asynchronously | `true` |
| `spring.ai.agentcore.evaluations.sample-rate` | Sampling rate (0.0-1.0) | `1.0` |
| `spring.ai.agentcore.evaluations.metrics-enabled` | Enable Micrometer metrics | `true` |
| `spring.ai.agentcore.evaluations.include-history` | Include prior messages of the prompt (system, earlier turns, tool responses) in the evaluated span; the payload grows with conversation length | `false` |
| `spring.ai.agentcore.evaluations.pass-threshold` | Score at or above which a result counts as passing in `EvaluationEvent.allPassing()` | `0.5` |
| `spring.ai.agentcore.evaluations.executor-pool-size` | Threads in the pool that runs asynchronous evaluations and the per-evaluator calls | `10` |

## Session Id

The evaluation session id is read from the request context keys `sessionId`, `conversationId` and `MemoryAdvisor.CONVERSATION_ID` (`chat_memory_conversation_id`, the key chat memory advisors use), in that order. Blank values are skipped. Without one, each evaluation gets a random session id. Pass your own id as an advisor param:

```java
chatClient.prompt().user(message).advisors(a -> a.param("sessionId", id)).call().content();
```

The session id is sent to the Evaluate API as `session.id`. It also appears in the advisor's log lines: the DEBUG line written when an evaluation completes and the ERROR line written when it fails. Chat memory conversation ids often contain a user id: AgentCore Memory conversation ids are `actorId` or `actorId:sessionId`. If that id should not leave your application, pass a separate, non-blank `sessionId`. A blank `sessionId` is skipped like a missing one, so the session id falls back to `conversationId` or the chat memory conversation id.

## Online Evaluation

With online evaluation, AgentCore Evaluations reads the agent's spans from CloudWatch and scores a sample of the sessions itself, with no `Evaluate` call from the agent. The service accepts only spans with an instrumentation scope that starts with `opentelemetry.instrumentation.`, and it reads the prompt and the answer from the agent invocation span. The Spring AI spans have neither by default.

Enable the online evaluation support:

```yaml
spring:
  ai:
    agentcore:
      evaluations:
        online:
          enabled: true
management:
  tracing:
    sampling:
      probability: 1.0
```

It adds:

- an OpenTelemetry `Tracer` with the scope `opentelemetry.instrumentation.spring_ai` for the Micrometer tracing bridge, so all Micrometer spans get this scope;
- an `ObservationFilter` that marks the `ChatClient` span as `invoke_agent` and adds `gen_ai.task.input` (the user prompt) and `gen_ai.task.output` (the answer), and adds `gen_ai.tool.name`, `gen_ai.tool.call.id`, `gen_ai.tool.call.arguments`, and `gen_ai.tool.call.result` to tool call spans.

The application also needs `micrometer-tracing-bridge-otel`, and the Spring AI spans must reach the exporter of the ADOT Java agent, for example with an `OpenTelemetry` bean that returns `GlobalOpenTelemetry.get()` (see `examples/spring-ai-agentcore-observability`). Each span needs `session.id`. Then create an online evaluation configuration in AgentCore for the agent's log group and service name.

The spans now contain the content of the conversation. Mask personal data before the spans leave the application.

## Built-in Evaluators

AgentCore provides several built-in evaluators:

- `Builtin.Helpfulness` - Evaluates how helpful the response is
- `Builtin.Correctness` - Evaluates factual accuracy
- `Builtin.Harmfulness` - Detects potentially harmful content
- `Builtin.Coherence` - Evaluates response coherence

## Accessing Evaluation Results

Results are stored in the response context. This is reliable only with `async: false`: in async mode the call returns before the evaluation finishes, so use a callback or the metrics instead. With `stream()`, the evaluation runs after the last chunk is emitted, so the results never reach the chunks, also with `async: false`; use a callback or the metrics there as well.

```java
ChatClientResponse response = chatClient.prompt()
    .user("What is the capital of France?")
    .call()
    .chatClientResponse();

List<EvaluationResult> results = AgentCoreEvaluationAdvisor.resultsFrom(response);

for (EvaluationResult result : results) {
    System.out.println("Evaluator: " + result.evaluatorId());
    System.out.println("Score: " + result.score());
    System.out.println("Label: " + result.label());
    System.out.println("Explanation: " + result.explanation());
}
```

## Ground Truth

To evaluate against a golden dataset, pass the expected outcome as `ReferenceInputs`. Evaluators such as `Builtin.Correctness` compare the answer with `expectedResponse`, `Builtin.GoalSuccessRate` checks the `assertions`, and the trajectory evaluators (`Builtin.TrajectoryExactOrderMatch`, `Builtin.TrajectoryInOrderMatch`, `Builtin.TrajectoryAnyOrderMatch`) compare the tool calls with `expectedToolNames`.

```java
ReferenceInputs reference = new ReferenceInputs(
    "The capital of France is Paris.",          // expected response of this turn
    List.of("The agent answers with a city name"), // assertions for the session
    List.of());                                 // expected tool names

ChatClientResponse response = chatClient.prompt()
    .user("What is the capital of France?")
    .advisors(a -> a.param(AgentCoreEvaluationAdvisor.REFERENCE_INPUTS_KEY, reference))
    .call()
    .chatClientResponse();
```

The ground truth is matched to the evaluated turn through the session and trace ids of its spans, so no ids need to be set. With the client, use `evaluate(evaluatorId, spans, reference)` or `evaluateAll(evaluatorIds, spans, reference, executor)`. A field an evaluator does not use is listed in `EvaluationResult.ignoredReferenceInputFields()`.

## Tool Calls

The advisor includes the tool calls of a turn in the evaluated spans, so the tool-level evaluators (`Builtin.ToolSelectionAccuracy`, `Builtin.ToolParameterAccuracy`) and the trajectory evaluators can score them. It runs inside the `ChatClient` tool loop and evaluates each turn once, on the final answer; the rounds in which the model asks for tool calls are not evaluated on their own.

This needs the advisor to run after (inside) the `ToolCallingAdvisor`, which is the case with the default order (`1000` vs. `ToolCallingAdvisor.DEFAULT_ORDER`). An advisor order at or below `ToolCallingAdvisor.DEFAULT_ORDER` places it outside the tool loop, where the tool calls are not visible.

A turn that ends with a `returnDirect` tool is not evaluated: its result goes back to the caller without a final model call, so the advisor only sees the round in which the model asked for the tool.

With the client, add tool calls to the spans with `SpanEventBuilder.toolCall(id, name, arguments, result)`.

Each `EvaluationResult` also carries `evaluatorArn`, `evaluatorName`, `evaluationDimensionName` (for evaluators that score several dimensions) and the `sessionId`, `traceId` and `spanId` the result applies to.

## Custom Callbacks

Register a callback to receive evaluation events:

```java
@Bean
public AgentCoreEvaluationAdvisor evaluationAdvisor(AgentCoreEvaluationClient client) {
    return AgentCoreEvaluationAdvisor.builder(client)
        .evaluatorIds(List.of("Builtin.Helpfulness"))
        .callback(event -> {
            log.info("Evaluation completed for session {}: {} results",
                event.sessionId(), event.results().size());
        })
        .build();
}
```

## Metrics

When Micrometer is on the classpath and metrics are enabled, the following metrics are published:

| Metric | Type | Description |
|--------|------|-------------|
| `agentcore.evaluation.score` | Distribution Summary | Score distribution by evaluator |
| `agentcore.evaluation.count` | Counter | Count of evaluations by evaluator and label |
| `agentcore.evaluation.latency` | Timer | Evaluation API call duration |
| `agentcore.evaluation.errors` | Counter | Failed evaluations by evaluator and error code |

## Manual Usage

For more control, use the client directly:

```java
@Autowired
private AgentCoreEvaluationClient evaluationClient;

public void evaluate(String prompt, String response) {
    SpanEventBuilder spanBuilder = SpanEventBuilder
        .agentInvocation("trace-id", "session-id")
        .promptEvent(prompt)
        .completionEvent(response);
    
    List<Map<String, Object>> spans = spanBuilder.buildSessionSpans();
    
    List<EvaluationResult> results = evaluationClient.evaluate(
        "Builtin.Helpfulness", spans);
    
    for (EvaluationResult result : results) {
        System.out.println("Score: " + result.score());
    }
}
```

## AWS Credentials

The module uses the default AWS credential provider chain. Ensure your application has appropriate IAM permissions for the `bedrock-agentcore:Evaluate` action.

## License

Apache License 2.0
