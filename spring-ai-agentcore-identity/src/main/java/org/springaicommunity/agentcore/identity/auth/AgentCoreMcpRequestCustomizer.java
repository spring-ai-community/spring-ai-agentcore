/*
 * Copyright 2025-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springaicommunity.agentcore.identity.auth;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import io.modelcontextprotocol.client.transport.customizer.McpAsyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Type;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.util.context.ContextView;

/**
 * Authenticates the HTTP requests of MCP clients (Spring AI's streamable HTTP and SSE
 * connections) to the configured targets. SigV4 signing runs off the calling thread,
 * because resolving credentials can block.
 *
 * <p>
 * For {@link Type#BEARER_PASSTHROUGH}, the caller's {@code Authorization} header is read,
 * under {@link CallerAuthorizationHolder#CONTEXT_KEY}, from the
 * {@link McpTransportContext} that {@link AgentCoreMcpSyncClientCustomizer} fills for
 * synchronous clients, else from the Reactor context of the request (asynchronous clients
 * in a streaming invocation), else from {@link CallerAuthorizationHolder#current()}.
 *
 * @author Andrei Shakirin
 */
public class AgentCoreMcpRequestCustomizer implements McpAsyncHttpClientRequestCustomizer {

	private final AgentCoreRequestAuthenticator authenticator;

	private final @Nullable CallerAuthorizationHolder holder;

	public AgentCoreMcpRequestCustomizer(AgentCoreRequestAuthenticator authenticator,
			@Nullable CallerAuthorizationHolder holder) {
		this.authenticator = authenticator;
		this.holder = holder;
	}

	@Override
	public Publisher<HttpRequest.Builder> customize(HttpRequest.Builder builder, String method, URI endpoint,
			@Nullable String body, McpTransportContext context) {
		Type type = this.authenticator.typeOf(endpoint);
		if (type == null) {
			return Mono.just(builder);
		}
		// the transport sends the body as UTF-8 (BodyPublishers.ofString)
		byte[] bytes = (body != null) ? body.getBytes(StandardCharsets.UTF_8) : null;
		Mono<Map<String, String>> headers = Mono.deferContextual((reactorContext) -> Mono.fromCallable(
				() -> this.authenticator.headers(method, endpoint, bytes, () -> this.caller(context, reactorContext))));
		if (type == Type.SIGV4) {
			headers = headers.subscribeOn(Schedulers.boundedElastic());
		}
		return headers.map((values) -> {
			values.forEach(builder::setHeader);
			return builder;
		});
	}

	private @Nullable String caller(@Nullable McpTransportContext context, ContextView reactorContext) {
		Object authorization = (context != null) ? context.get(CallerAuthorizationHolder.CONTEXT_KEY) : null;
		if (authorization == null) {
			authorization = reactorContext.getOrDefault(CallerAuthorizationHolder.CONTEXT_KEY, null);
		}
		if (authorization instanceof String value) {
			return value;
		}
		return (this.holder != null) ? this.holder.current() : null;
	}

}
