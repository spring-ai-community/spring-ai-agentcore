# Spring AI AgentCore Identity

Spring Boot integration for the Amazon Bedrock AgentCore Identity **data plane**. It retrieves workload access tokens, API keys, and OAuth 2.0 credentials and integrates workload tokens delivered by AgentCore Runtime with synchronous and reactive `@AgentCoreInvocation` methods.

## Dependency

```xml
<dependency>
    <groupId>org.springaicommunity</groupId>
    <artifactId>spring-ai-agentcore-identity</artifactId>
</dependency>
```

The runtime starter is optional. Add it when the application is hosted on AgentCore Runtime and should consume the automatically delivered workload access token.

## Configuration

The auto-configured `BedrockAgentCoreClient` uses the standard AWS SDK region and credentials provider chains. A custom `BedrockAgentCoreClient` bean overrides it.

## Workload access tokens

```java
String jwtToken = identity.getWorkloadAccessTokenForJwt(jwt, workloadName);
String userToken = identity.getWorkloadAccessTokenForUserId(userId, workloadName);
String iamToken = identity.getWorkloadAccessToken(workloadName);
```

JWT identification is recommended for production because AgentCore validates the JWT. User-ID identification treats the ID as an opaque caller-supplied value and therefore requires appropriately restricted IAM policies.

## API keys

Use an explicit workload token outside AgentCore Runtime:

```java
String apiKey = identity.getApiKey(workloadAccessToken, credentialProviderName);
```

Inside an `@AgentCoreInvocation`, the ambient overload uses the workload token from the Runtime request header:

```java
@AgentCoreInvocation
String invoke(Request request) {
    return identity.getApiKey(credentialProviderName);
}
```

The ambient token is cleared after every invocation. For a reactive `@AgentCoreInvocation`, Identity captures it into the returned publisher's Reactor `Context` under `WorkloadAccessTokenAccessor.KEY`. Identity deliberately does not enable Reactor's JVM-global automatic context-propagation hook or register an accessor with Micrometer's global registry. Consequently, the ambient `getApiKey(credentialProviderName)` overload is only available on the synchronous invocation thread; it is not transparently restored on scheduler threads.

`AgentCoreIdentityTemplate` uses the synchronous AWS client. Call it directly from normal servlet handlers. In WebFlux or another reactive pipeline, read the token from Reactor `Context`, pass it explicitly, and move the blocking call off the event loop:

```java
Mono<String> apiKey = Mono.deferContextual(context -> Mono
    .fromCallable(() -> identity.getApiKey(
        context.get(WorkloadAccessTokenAccessor.KEY), credentialProviderName))
    .subscribeOn(Schedulers.boundedElastic()));
```

AWS SDK service and client exceptions propagate unchanged so applications retain the original AWS error details and retry metadata.

## OAuth 2.0

### M2M and on-behalf-of token exchange

```java
String accessToken = identity.getOauthAccessToken(oauth -> oauth
    .workloadIdentityToken(workloadAccessToken)
    .resourceCredentialProviderName(credentialProviderName)
    .oauth2Flow(Oauth2FlowType.M2_M)
    .scopes("read"));
```

For on-behalf-of token exchange, use `Oauth2FlowType.ON_BEHALF_OF_TOKEN_EXCHANGE` and configure `resources(...)` and `audiences(...)` when required by the provider.

### User federation

USER_FEDERATION can return either an access token or an authorization session. Use the complete response API:

```java
GetResourceOauth2TokenResponse response = identity.getOauthToken(oauth -> oauth
    .workloadIdentityToken(workloadAccessToken)
    .resourceCredentialProviderName(credentialProviderName)
    .oauth2Flow(Oauth2FlowType.USER_FEDERATION)
    .scopes("calendar.read")
    .resourceOauth2ReturnUrl("https://app.example.com/oauth/callback")
    .customState(csrfState));

if (response.authorizationUrl() != null) {
    // Send the user to response.authorizationUrl() and retain response.sessionUri().
}
```

After validating the browser session and CSRF state in the HTTPS callback, bind the authorization session to the same user:

```java
identity.completeResourceTokenAuth(response.sessionUri(), originalUserJwt);
// Or: identity.completeResourceTokenAuthForUserId(response.sessionUri(), originalUserId);
```

Call `getOauthToken(...)` again after authorization to obtain the access token. Authorization URLs and session URIs are short-lived; do not expose workload access tokens or downstream access tokens to browser code.

## Authenticating the agent's calls

AgentCore Runtime checks inbound requests (IAM SigV4 or a JWT authorizer) before they reach the agent, so the agent needs no inbound filter. For the calls the agent makes itself, for example to an AgentCore Gateway over MCP, configure targets:

```properties
# Gateway with the AWS_IAM authorizer: sign with SigV4 (AWS default credentials chain)
agentcore.auth.targets.weather-gateway.url=https://<gateway-id>.gateway.bedrock-agentcore.us-east-1.amazonaws.com/mcp
agentcore.auth.targets.weather-gateway.type=sigv4

# Gateway with a JWT authorizer: forward the caller's token
agentcore.auth.targets.crm-gateway.url=https://<other-gateway-id>.gateway.bedrock-agentcore.us-east-1.amazonaws.com/mcp
agentcore.auth.targets.crm-gateway.type=bearer-passthrough
```

A request gets credentials only when its URL matches a target: same scheme, host and port, and a path at or below the target path. Other requests are not changed, so the credentials do not reach other hosts.

| Property | Description | Default |
|---|---|---|
| `agentcore.auth.targets.<name>.url` | Base URL of the target | required |
| `agentcore.auth.targets.<name>.type` | `sigv4` or `bearer-passthrough` | required |
| `agentcore.auth.targets.<name>.service` | SigV4 signing name | `bedrock-agentcore` |
| `agentcore.auth.targets.<name>.region` | SigV4 signing region | AWS default region chain |

Where the credentials are added:

- **MCP clients:** Spring AI's streamable HTTP and SSE connections (`spring-ai-starter-mcp-client`) pick up `AgentCoreMcpRequestCustomizer` automatically.
- **`RestClient`:** add the `AgentCoreAuthClientHttpRequestInterceptor` bean with `RestClient.builder().requestInterceptor(interceptor)`.
- **A2A clients:** with `a2a-java-sdk-http-client` 1.5.0 or later on the classpath, the `AgentCoreA2AHttpClient` bean wraps the A2A SDK's `JdkA2AHttpClient`.
  - **Injecting:** use `@Qualifier(AgentCoreA2AHttpClient.BEAN_NAME)` and pass the client to `A2ACardResolver.builder().httpClient(...)` and to the client transport, for example `new JSONRPCTransportConfig(a2aHttpClient)`. It is not injected where any `A2AHttpClient` is asked for, so code that sends requests to URLs chosen by others, such as an A2A server's push notifications, gets no credentials.
  - **Your own client:** the bean backs off when the application defines an `A2AHttpClient`. To authenticate its requests, wrap it with `new AgentCoreA2AHttpClient(client, authenticator, holder)` in a bean defined with `@Bean(name = AgentCoreA2AHttpClient.BEAN_NAME, defaultCandidate = false)`; it replaces the auto-configured one and is injected with the same qualifier.
  - **Redirects:** a request that gets credentials follows one redirect within the same origin, sent again with the credentials of the target that matches the new URL, or none; a redirect to another origin is not followed. The wrapped client follows the redirects of requests without credentials.
  - **AgentCore Runtime:** the A2A SDK client rejects URLs with an encoded slash (`%2F`), which the invocation URL of a Runtime contains; call an A2A agent on AgentCore Runtime through an AgentCore Gateway Runtime target.

`sigv4` signs the method, URL and body with the AWS SDK signer. All `sigv4` targets use the same credentials: an `AwsCredentialsProvider` bean or the default chain, on AgentCore Runtime the execution role. The body is part of the signature because AgentCore Gateway rejects an unsigned payload. For this reason `WebClient` is not supported yet: a `WebClient` filter does not see the body.

`bearer-passthrough` forwards the `Authorization` header of the current `@AgentCoreInvocation`; AgentCore Runtime has verified the token and passes it on only if `Authorization` is in the Runtime's request header allowlist. It needs the runtime starter. The header reaches the tools of a blocking (`call()`) and of a streaming (`stream()`, a returned `Flux` or `Mono`) invocation: a returned stream runs after the invocation method has returned, so the header is written into its Reactor context, where the MCP clients of Spring AI's tool callbacks find it, both synchronous and asynchronous ones. When you call an `McpAsyncClient` yourself, outside a returned stream, write the header into the Reactor context under `CallerAuthorizationHolder.CONTEXT_KEY`. Set `spring.ai.mcp.client.initialized=false`, since there is no caller token at startup; the client then connects on the first invocation. The forwarding sets the synchronous MCP clients' transport context provider, which replaces one set by another library such as [mcp-security](https://github.com/spring-ai-community/mcp-security). Use mcp-security instead when the agent should get its own OAuth 2.0 token, for example with client credentials.

See [`examples/spring-ai-gateway-auth`](../examples/spring-ai-gateway-auth) for both setups deployed to AgentCore Runtime.

## Scope

This module wraps the AgentCore Identity data-plane operations:

- `GetWorkloadAccessToken`
- `GetWorkloadAccessTokenForJWT`
- `GetWorkloadAccessTokenForUserId`
- `GetResourceApiKey`
- `GetResourceOauth2Token`
- `CompleteResourceTokenAuth`

Workload identity and credential-provider administration is intentionally control-plane infrastructure. Create and update workload identities, allowed OAuth return URLs, API-key providers, and OAuth providers with the AWS CLI, CloudFormation/CDK/Terraform, or `BedrockAgentCoreControlClient`.
