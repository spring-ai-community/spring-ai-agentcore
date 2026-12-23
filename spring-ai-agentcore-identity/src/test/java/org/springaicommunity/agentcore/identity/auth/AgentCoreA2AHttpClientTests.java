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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.A2AHttpResponse;
import org.a2aproject.sdk.client.http.ServerSentEvent;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Target;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Type;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link AgentCoreA2AHttpClient}.
 */
class AgentCoreA2AHttpClientTests {

	private static final String SIGNED = "https://signed.example.com/carrier/";

	private static final String FORWARDED = "https://forwarded.example.com/agent/";

	private final RecordingClient sent = new RecordingClient();

	private final CallerAuthorizationHolder holder = new CallerAuthorizationHolder();

	private final AgentCoreA2AHttpClient client = new AgentCoreA2AHttpClient(this.sent,
			new AgentCoreRequestAuthenticator(
					Map.of("signed", new Target(SIGNED, Type.SIGV4, null, "us-east-1"), "forwarded",
							new Target(FORWARDED, Type.BEARER_PASSTHROUGH, null, null)),
					StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIDEXAMPLE", "secret"))),
			this.holder);

	@Test
	void signsAPostAndKeepsItsHeadersAndBody() throws Exception {
		this.client.createPost().url(SIGNED).addHeader("A2A-Version", "1.0").body("{}").post();

		assertThat(this.sent.method).isEqualTo("POST");
		assertThat(this.sent.url).isEqualTo(SIGNED);
		assertThat(this.sent.body).isEqualTo("{}");
		assertThat(this.sent.headers.get("Authorization")).startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/")
			.contains("/us-east-1/bedrock-agentcore/aws4_request");
		assertThat(this.sent.headers).containsEntry("A2A-Version", "1.0").containsKey("X-Amz-Date");
	}

	@Test
	void signsAStreamingPost() throws Exception {
		this.client.createPost().url(SIGNED).body("{}").postAsyncSSE((event) -> {
		}, (error) -> {
		}, () -> {
		});

		assertThat(this.sent.method).isEqualTo("POST-SSE");
		assertThat(this.sent.headers.get("Authorization")).startsWith("AWS4-HMAC-SHA256");
	}

	@Test
	void signsTheGetOfTheAgentCard() throws Exception {
		this.client.createGet().url(SIGNED + ".well-known/agent-card.json").get();

		assertThat(this.sent.method).isEqualTo("GET");
		assertThat(this.sent.url).endsWith("/.well-known/agent-card.json");
		assertThat(this.sent.headers.get("Authorization")).startsWith("AWS4-HMAC-SHA256");
	}

	@Test
	void signsADelete() throws Exception {
		this.client.createDelete().url(SIGNED + "tasks/1").delete();

		assertThat(this.sent.method).isEqualTo("DELETE");
		assertThat(this.sent.headers.get("Authorization")).startsWith("AWS4-HMAC-SHA256");
	}

	@Test
	void forwardsTheCallerAuthorization() throws Exception {
		this.holder.set("Bearer caller");
		try {
			this.client.createPost().url(FORWARDED).body("{}").post();
		}
		finally {
			this.holder.clear();
		}

		assertThat(this.sent.headers).containsEntry("Authorization", "Bearer caller");
	}

	@Test
	void leavesRequestsToOtherHostsUnchanged() throws Exception {
		this.holder.set("Bearer caller");
		try {
			this.client.createPost()
				.url("https://elsewhere.example.com/")
				.addHeader("A2A-Version", "1.0")
				.body("{}")
				.post();
		}
		finally {
			this.holder.clear();
		}

		assertThat(this.sent.headers).containsOnlyKeys("A2A-Version");
	}

	/**
	 * Records the request that the authenticating client passes on.
	 */
	static class RecordingClient implements A2AHttpClient {

		@Nullable String method;

		@Nullable String url;

		@Nullable String body;

		final Map<String, String> headers = new LinkedHashMap<>();

		@Override
		public GetBuilder createGet() {
			return new Get();
		}

		@Override
		public PostBuilder createPost() {
			return new Post();
		}

		@Override
		public DeleteBuilder createDelete() {
			return new Delete();
		}

		private abstract class Recording<T extends Builder<T>> implements Builder<T> {

			@Override
			public T url(String url) {
				RecordingClient.this.url = url;
				return this.self();
			}

			@Override
			public T addHeaders(Map<String, String> headers) {
				RecordingClient.this.headers.putAll(headers);
				return this.self();
			}

			@Override
			public T addHeader(String name, String value) {
				RecordingClient.this.headers.put(name, value);
				return this.self();
			}

			abstract T self();

			@Nullable A2AHttpResponse sent(String method) {
				RecordingClient.this.method = method;
				return null;
			}

		}

		private final class Get extends Recording<GetBuilder> implements GetBuilder {

			@Override
			GetBuilder self() {
				return this;
			}

			@Override
			public @Nullable A2AHttpResponse get() {
				return this.sent("GET");
			}

			@Override
			public CompletableFuture<Void> getAsyncSSE(Consumer<ServerSentEvent> messageConsumer,
					Consumer<Throwable> errorConsumer, Runnable completeRunnable) {
				this.sent("GET-SSE");
				return CompletableFuture.completedFuture(null);
			}

		}

		private final class Post extends Recording<PostBuilder> implements PostBuilder {

			@Override
			PostBuilder self() {
				return this;
			}

			@Override
			public PostBuilder body(String body) {
				RecordingClient.this.body = body;
				return this;
			}

			@Override
			public @Nullable A2AHttpResponse post() {
				return this.sent("POST");
			}

			@Override
			public CompletableFuture<Void> postAsyncSSE(Consumer<ServerSentEvent> messageConsumer,
					Consumer<Throwable> errorConsumer, Runnable completeRunnable) {
				this.sent("POST-SSE");
				return CompletableFuture.completedFuture(null);
			}

		}

		private final class Delete extends Recording<DeleteBuilder> implements DeleteBuilder {

			@Override
			DeleteBuilder self() {
				return this;
			}

			@Override
			public @Nullable A2AHttpResponse delete() {
				return this.sent("DELETE");
			}

		}

	}

}
