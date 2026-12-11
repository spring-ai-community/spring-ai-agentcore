# Spring AI AgentCore Memory Example

A complete example demonstrating Amazon AgentCore Short-Term & Long-Term Memory integration with Spring AI for persistent conversation history.

Short-term memory uses the Spring AI Session API (`SessionMemoryAdvisor`), which `spring-ai-agentcore-memory` auto-configures when `agentcore.memory.memory-id` is set. The controller injects `AgentCoreSessionMemory`, which bundles the session advisor with the long-term memory advisors, and `SessionService` to read and clear the history.

This example creates and uses the AgentCore Long-Term Memory Summary Strategy.

## The `userId:sessionSuffix` session id

The session id is passed with `SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY` and has the form `userId:sessionSuffix`; the example uses `testActor:testSession`. AgentCore has no session-metadata store, so `AgentCoreSessionRepository` derives the session's user from the `userId` segment, which is also the AgentCore actor id the long-term memory namespaces use. In a real application, take the user id from the authenticated principal, never from request input.

## Prerequisites

- Java 17+
- Maven 3.6+
- AWS credentials configured locally

## Architecture

```
  User          ChatClient   Session Advisor      LTM Advisor      AgentCore       LLM
   │                │                │                │                │            │
   │  prompt        │                │                │                │            │
   │───────────────>│                │                │                │            │
   │                │                │                │                │            │
   │                │  1. get history│                │                │            │
   │                │───────────────>│                │                │            │
   │                │                │  listEvents    │                │            │
   │                │                │────────────────────────────────>│            │
   │                │                │<────────────────────────────────│            │
   │                │<───────────────│  messages      │                │            │
   │                │                │                │                │            │
   │                │  2. retrieve LTM                │                │            │
   │                │────────────────────────────────>│                │            │
   │                │                │                │  searchMemories│            │
   │                │                │                │───────────────>│            │
   │                │                │                │<───────────────│            │
   │                │<────────────────────────────────│  memories      │            │
   │                │                │                │                │            │
   │                │  3. invoke (history + LTM + prompt)              │            │
   │                │──────────────────────────────────────────────────────────────>│
   │                │<──────────────────────────────────────────────────────────────│
   │                │                │                │                │  response  │
   │                │                │                │                │            │
   │                │  4. save messages               │                │            │
   │                │───────────────>│                │                │            │
   │                │                │  putEvents     │                │            │
   │                │                │────────────────────────────────>│            │
   │                │                │<────────────────────────────────│            │
   │                │                │                │                │            │
   │<───────────────│  response      │                │                │            │
   │                │                │                │                │            │
```

## Quick Start

### Local Setup

1. Setup your local AWS credentials / auth

1. Create the AgentCore Memory:
    ```bash
    mvn spring-boot:test-run
    ```
1. Export the `AGENTCORE_MEMORY_ID` and `SUMMARY_STRATEGY_ID` env vars
1. Start the Spring web application
    ```bash
    mvn spring-boot:run
    ```
1. Test the application:
    ```bash
    # --- Short-Term Memory (STM) ---
    # Tell your name
    curl -X POST http://localhost:8080/api/short \
        -H "Content-Type: application/json" \
        -d '{"message": "My name is Andrei"}'
    
    # Ask for your name (memory recall)
    curl -X POST http://localhost:8080/api/short \
        -H "Content-Type: application/json" \
        -d '{"message": "What is my name?"}'

    # --- Long-Term Memory (LTM) ---
    # Ask something to be persisted in LTM
    curl -X POST http://localhost:8080/api/long \
        -H "Content-Type: application/json" \
        -d '{"message": "I love hiking in the Alps"}'

    # Get conversation history
    curl http://localhost:8080/api/history
 
    # List the long-term memory strategies in use
    curl http://localhost:8080/api/ltm/strategies

    # Clear conversation
    curl -X DELETE http://localhost:8080/api/history
    ```

## Cleanup

With the `AGENTCORE_MEMORY_ID` env var set, run:
```bash
mvn spring-boot:test-run
```

## Custom Namespace Pattern

This example demonstrates using a custom namespace pattern for the Summary strategy. 

In `application.properties`:
```properties
agentcore.memory.long-term.summary.namespace-pattern=custom-namespace/strategies/{memoryStrategyId}/actors/{actorId}/sessions/{sessionId}
```

The same pattern is configured in `SetupTeardown.java` when creating the memory strategy:
```java
.namespaces(List.of("custom-namespace/strategies/{memoryStrategyId}/actors/{actorId}/sessions/{sessionId}"))
```

**Important**: The namespace pattern in your Spring configuration must match the namespace configured in your AgentCore Memory strategy. The library validates this at startup and will fail with a clear error if there's a mismatch.

### Auto-Registration (deprecated)

`agentcore.memory.long-term.namespace.auto-register` is deprecated and will be removed in 3.0.0: it replaces the namespace of the memory strategy in AWS at startup. On a mismatch, use the property and value shown in the startup error, or change the memory's namespace with the AWS console, CLI or your infrastructure tooling.

## Autodiscovery Mode

Instead of manually configuring each strategy, you can use autodiscovery to automatically detect strategies from your AgentCore Memory:

```properties
agentcore.memory.long-term.auto-discovery=true
```

**Autodiscovery behavior:**
- Queries AWS to discover all strategies in your memory
- Creates advisors for supported types: `SEMANTIC`, `SUMMARIZATION`, `USER_PREFERENCE`, `EPISODIC`
- Uses discovered namespace and default `topK` values

**Overriding discovered settings:**

```properties
agentcore.memory.long-term.auto-discovery=true
# Override topK for a discovered strategy (strategy-id must match)
agentcore.memory.long-term.summary.strategy-id=${SUMMARY_STRATEGY_ID}
agentcore.memory.long-term.summary.top-k=5
```

The override only applies if `strategy-id` matches the discovered strategy ID.
