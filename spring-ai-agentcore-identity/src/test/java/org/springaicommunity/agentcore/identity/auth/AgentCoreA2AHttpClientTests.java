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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.A2AHttpHeaders;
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

		Request request = this.sent.last();
		assertThat(request.method()).isEqualTo("POST");
		assertThat(request.url()).isEqualTo(SIGNED);
		assertThat(request.body()).isEqualTo("{}");
		assertThat(request.headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/")
			.contains("/us-east-1/bedrock-agentcore/aws4_request");
		assertThat(request.headers()).containsEntry("A2A-Version", "1.0").containsKey("X-Amz-Date");
	}

	@Test
	void signsAStreamingPost() throws Exception {
		this.client.createPost().url(SIGNED).body("{}").postAsyncSSE((event) -> {
		}, (error) -> {
		}, () -> {
		});

		assertThat(this.sent.last().method()).isEqualTo("POST-SSE");
		assertThat(this.sent.last().headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256");
	}

	@Test
	void signsTheGetOfTheAgentCard() throws Exception {
		this.client.createGet().url(SIGNED + ".well-known/agent-card.json").get();

		assertThat(this.sent.last().method()).isEqualTo("GET");
		assertThat(this.sent.last().url()).endsWith("/.well-known/agent-card.json");
		assertThat(this.sent.last().headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256");
	}

	@Test
	void signsADelete() throws Exception {
		this.client.createDelete().url(SIGNED + "tasks/1").delete();

		assertThat(this.sent.last().method()).isEqualTo("DELETE");
		assertThat(this.sent.last().headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256");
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

		assertThat(this.sent.last().headers()).containsEntry("Authorization", "Bearer caller");
	}

	@Test
	void replacesAnAuthorizationHeaderInAnotherCase() throws Exception {
		this.client.createPost().url(SIGNED).addHeader("authorization", "Bearer other").body("{}").post();

		assertThat(this.sent.last().headers()).doesNotContainKey("authorization");
		assertThat(this.sent.last().headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256");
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

		assertThat(this.sent.last().headers()).containsOnlyKeys("A2A-Version");
	}

	@Test
	void signsASameOriginRedirectForItsUrl() throws Exception {
		this.sent.respond(redirect(301, "/carrier/.well-known/agent-card.json"));

		A2AHttpResponse response = this.client.createGet().url(SIGNED).followRedirects(true).get();

		assertThat(response.status()).isEqualTo(200);
		assertThat(this.sent.requests).hasSize(2).allSatisfy((request) -> {
			assertThat(request.followRedirects()).isFalse();
			assertThat(request.headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256");
		});
		assertThat(this.sent.last().url()).isEqualTo(SIGNED + ".well-known/agent-card.json");
		assertThat(this.sent.last().headers().get("Authorization"))
			.isNotEqualTo(this.sent.requests.get(0).headers().get("Authorization"));
	}

	@Test
	void resendsAPostOnA307WithItsBody() throws Exception {
		this.sent.respond(redirect(307, "/carrier/v2/"));

		this.client.createPost().url(SIGNED).body("{}").followRedirects(true).post();

		assertThat(this.sent.last().method()).isEqualTo("POST");
		assertThat(this.sent.last().url()).isEqualTo(SIGNED + "v2/");
		assertThat(this.sent.last().body()).isEqualTo("{}");
		assertThat(this.sent.last().headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256");
	}

	@Test
	void followsA303OnAPostWithAGet() throws Exception {
		this.sent.respond(redirect(303, "/carrier/tasks/1"));

		this.client.createPost().url(SIGNED).body("{}").followRedirects(true).post();

		assertThat(this.sent.last().method()).isEqualTo("GET");
		assertThat(this.sent.last().url()).isEqualTo(SIGNED + "tasks/1");
		assertThat(this.sent.last().body()).isNull();
		assertThat(this.sent.last().headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256");
	}

	@Test
	void doesNotFollowARedirectOfAPostToAnotherOrigin() throws Exception {
		this.sent.respond(redirect(307, "https://elsewhere.example.com/"));

		A2AHttpResponse response = this.client.createPost().url(SIGNED).body("{}").followRedirects(true).post();

		assertThat(response.status()).isEqualTo(307);
		assertThat(this.sent.requests).hasSize(1);
	}

	@Test
	void sendsNoCredentialsToARedirectThatNoTargetCovers() throws Exception {
		this.sent.respond(redirect(302, "https://forwarded.example.com/other/"));
		this.holder.set("Bearer caller");
		try {
			this.client.createGet().url(FORWARDED).followRedirects(true).get();
		}
		finally {
			this.holder.clear();
		}

		assertThat(this.sent.requests).hasSize(2);
		assertThat(this.sent.last().url()).isEqualTo("https://forwarded.example.com/other/");
		assertThat(this.sent.last().headers()).doesNotContainKey("Authorization");
	}

	@Test
	void doesNotFollowARedirectToAnotherOrigin() throws Exception {
		this.sent.respond(redirect(302, "https://elsewhere.example.com/"));

		A2AHttpResponse response = this.client.createGet().url(SIGNED).followRedirects(true).get();

		assertThat(response.status()).isEqualTo(302);
		assertThat(this.sent.requests).hasSize(1);
	}

	@Test
	void letsTheDelegateFollowRedirectsOfRequestsWithoutCredentials() throws Exception {
		this.client.createGet().url("https://elsewhere.example.com/").followRedirects(true).get();

		assertThat(this.sent.last().followRedirects()).isTrue();
	}

	private static A2AHttpResponse redirect(int status, String location) {
		return new Response(status, A2AHttpHeaders.of(Map.of("Location", List.of(location))));
	}

	record Request(String method, @Nullable String url, Map<String, String> headers, @Nullable String body,
			boolean followRedirects) {
	}

	record Response(int status, A2AHttpHeaders headers) implements A2AHttpResponse {

		@Override
		public boolean success() {
			return this.status >= 200 && this.status < 300;
		}

		@Override
		public String body() {
			return "";
		}

	}

	/**
	 * Records the requests that the authenticating client passes on and returns the
	 * prepared responses, then {@code 200}.
	 */
	static class RecordingClient implements A2AHttpClient {

		final List<Request> requests = new ArrayList<>();

		private final Deque<A2AHttpResponse> responses = new ArrayDeque<>();

		void respond(A2AHttpResponse response) {
			this.responses.add(response);
		}

		Request last() {
			return this.requests.get(this.requests.size() - 1);
		}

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

			private @Nullable String url;

			private final Map<String, String> headers = new LinkedHashMap<>();

			@Nullable String body;

			boolean followRedirects;

			@Override
			public T url(String url) {
				this.url = url;
				return this.self();
			}

			@Override
			public T addHeaders(Map<String, String> headers) {
				this.headers.putAll(headers);
				return this.self();
			}

			@Override
			public T addHeader(String name, String value) {
				this.headers.put(name, value);
				return this.self();
			}

			abstract T self();

			A2AHttpResponse send(String method) {
				RecordingClient.this.requests
					.add(new Request(method, this.url, Map.copyOf(this.headers), this.body, this.followRedirects));
				A2AHttpResponse response = RecordingClient.this.responses.poll();
				return (response != null) ? response : new Response(200, A2AHttpHeaders.EMPTY);
			}

		}

		private final class Get extends Recording<GetBuilder> implements GetBuilder {

			@Override
			GetBuilder self() {
				return this;
			}

			@Override
			public GetBuilder followRedirects(boolean follow) {
				this.followRedirects = follow;
				return this;
			}

			@Override
			public A2AHttpResponse get() {
				return this.send("GET");
			}

			@Override
			public CompletableFuture<Void> getAsyncSSE(Consumer<ServerSentEvent> messageConsumer,
					Consumer<Throwable> errorConsumer, Runnable completeRunnable) {
				this.send("GET-SSE");
				return CompletableFuture.completedFuture(null);
			}

		}

		private final class Post extends Recording<PostBuilder> implements PostBuilder {

			@Override
			PostBuilder self() {
				return this;
			}

			@Override
			public PostBuilder followRedirects(boolean follow) {
				this.followRedirects = follow;
				return this;
			}

			@Override
			public PostBuilder body(String body) {
				this.body = body;
				return this;
			}

			@Override
			public A2AHttpResponse post() {
				return this.send("POST");
			}

			@Override
			public CompletableFuture<Void> postAsyncSSE(Consumer<ServerSentEvent> messageConsumer,
					Consumer<Throwable> errorConsumer, Runnable completeRunnable) {
				this.send("POST-SSE");
				return CompletableFuture.completedFuture(null);
			}

		}

		private final class Delete extends Recording<DeleteBuilder> implements DeleteBuilder {

			@Override
			DeleteBuilder self() {
				return this;
			}

			@Override
			public A2AHttpResponse delete() {
				return this.send("DELETE");
			}

		}

	}

}
