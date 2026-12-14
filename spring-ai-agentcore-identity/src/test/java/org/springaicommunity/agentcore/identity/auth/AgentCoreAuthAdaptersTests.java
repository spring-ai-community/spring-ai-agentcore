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
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.common.McpTransportContext;
import org.junit.jupiter.api.Test;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Target;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Type;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

import org.springframework.ai.model.tool.internal.ToolCallReactiveContextHolder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.mock.http.client.MockClientHttpRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

/**
 * Tests for the MCP and {@code RestClient} adapters and the invocation callback.
 */
class AgentCoreAuthAdaptersTests {

	private static final String SIGNED = "https://signed.example.com/mcp";

	private static final String FORWARDED = "https://forwarded.example.com/mcp";

	private final AgentCoreRequestAuthenticator authenticator = new AgentCoreRequestAuthenticator(
			Map.of("signed", new Target(SIGNED, Type.SIGV4, null, "us-east-1"), "forwarded",
					new Target(FORWARDED, Type.BEARER_PASSTHROUGH, null, null)),
			StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIDEXAMPLE", "secret")));

	private final CallerAuthorizationHolder holder = new CallerAuthorizationHolder();

	private final AgentCoreMcpRequestCustomizer mcpCustomizer = new AgentCoreMcpRequestCustomizer(this.authenticator,
			this.holder);

	@Test
	void mcpCustomizerSignsRequestsToASigV4Target() {
		HttpRequest request = this.customize(SIGNED, "{}", McpTransportContext.EMPTY);

		assertThat(request.headers().firstValue("Authorization"))
			.hasValueSatisfying((value) -> assertThat(value).startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/"));
	}

	@Test
	void mcpCustomizerForwardsTheAuthorizationFromTheTransportContext() {
		// the request is sent from another thread: the holder is empty there
		McpTransportContext context = McpTransportContext
			.create(Map.of(CallerAuthorizationHolder.CONTEXT_KEY, "Bearer from-context"));

		HttpRequest request = this.customize(FORWARDED, "{}", context);

		assertThat(request.headers().firstValue("Authorization")).hasValue("Bearer from-context");
	}

	@Test
	void mcpCustomizerFallsBackToTheHolderOfTheCurrentThread() {
		this.holder.set("Bearer from-holder");
		try {
			HttpRequest request = this.customize(FORWARDED, "{}", McpTransportContext.EMPTY);

			assertThat(request.headers().firstValue("Authorization")).hasValue("Bearer from-holder");
		}
		finally {
			this.holder.clear();
		}
	}

	@Test
	void mcpCustomizerLeavesOtherRequestsUnchanged() {
		this.holder.set("Bearer secret");
		try {
			HttpRequest request = this.customize("https://elsewhere.example.com/mcp", "{}", McpTransportContext.EMPTY);

			assertThat(request.headers().map()).isEmpty();
		}
		finally {
			this.holder.clear();
		}
	}

	@Test
	void syncClientCustomizerCapturesTheHolderOnTheCallingThread() {
		this.holder.set("Bearer abc");
		try {
			McpTransportContext context = captureTransportContext(new AgentCoreMcpSyncClientCustomizer(this.holder));

			assertThat(context.get(CallerAuthorizationHolder.CONTEXT_KEY)).isEqualTo("Bearer abc");
		}
		finally {
			this.holder.clear();
		}
	}

	@Test
	void restClientInterceptorAuthenticatesMatchingRequests() throws Exception {
		AgentCoreAuthClientHttpRequestInterceptor interceptor = new AgentCoreAuthClientHttpRequestInterceptor(
				this.authenticator, this.holder);
		ClientHttpRequestExecution execution = mock(ClientHttpRequestExecution.class);
		MockClientHttpRequest forwarded = new MockClientHttpRequest(HttpMethod.POST, URI.create(FORWARDED));
		MockClientHttpRequest other = new MockClientHttpRequest(HttpMethod.POST,
				URI.create("https://elsewhere.example.com/"));

		this.holder.set("Bearer abc");
		try {
			interceptor.intercept(forwarded, new byte[0], execution);
			interceptor.intercept(other, new byte[0], execution);
		}
		finally {
			this.holder.clear();
		}

		assertThat(forwarded.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer abc");
		assertThat(other.getHeaders().containsHeader(HttpHeaders.AUTHORIZATION)).isFalse();
		then(execution).should(times(2)).execute(any(), any());
	}

	@Test
	void holderFindsTheHeaderInTheToolCallContextOfAStreamingRequest() {
		// set by Spring AI's ToolCallingAdvisor while it runs the tools of a stream
		ToolCallReactiveContextHolder.setContext(Context.of(CallerAuthorizationHolder.CONTEXT_KEY, "Bearer abc"));
		try {
			assertThat(this.holder.get()).isNull();
			assertThat(this.holder.current()).isEqualTo("Bearer abc");
		}
		finally {
			ToolCallReactiveContextHolder.clearContext();
		}
	}

	@Test
	void callbackKeepsTheAuthorizationHeaderForTheInvocation() {
		CallerAuthorizationCallback callback = new CallerAuthorizationCallback(this.holder);
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer abc");

		callback.beforeInvocation(Map.of(), headers);
		assertThat(this.holder.get()).isEqualTo("Bearer abc");
		callback.afterInvocation(Map.of(), headers);
		assertThat(this.holder.get()).isNull();
	}

	private HttpRequest customize(String url, String body, McpTransportContext context) {
		URI uri = URI.create(url);
		HttpRequest.Builder builder = HttpRequest.newBuilder(uri);
		return Mono.from(this.mcpCustomizer.customize(builder, "POST", uri, body, context)).block().build();
	}

	// Builds a sync client spec, applies the customizer, and reads the context the spec's
	// provider supplies on the current thread.
	private static McpTransportContext captureTransportContext(AgentCoreMcpSyncClientCustomizer customizer) {
		AtomicReference<Supplier<McpTransportContext>> provider = new AtomicReference<>();
		McpClient.SyncSpec spec = mock(McpClient.SyncSpec.class);
		given(spec.transportContextProvider(any())).willAnswer((invocation) -> {
			provider.set(invocation.getArgument(0));
			return spec;
		});
		customizer.customize("gateway", spec);
		return provider.get().get();
	}

}
