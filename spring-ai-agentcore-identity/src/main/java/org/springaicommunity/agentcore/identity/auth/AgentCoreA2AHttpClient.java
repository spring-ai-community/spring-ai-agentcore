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

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.A2AHttpResponse;
import org.a2aproject.sdk.client.http.ServerSentEvent;
import org.jspecify.annotations.Nullable;

/**
 * Authenticates the HTTP requests of A2A clients (A2A Java SDK) to the configured
 * targets; requests to other URLs pass unchanged. Wraps the {@link A2AHttpClient} that
 * sends the requests, for example {@code JdkA2AHttpClient}, and is passed to
 * {@code A2ACardResolver} and to the client transports instead of it.
 *
 * <p>
 * The credentials are added when a request is sent and replace headers of the same name.
 * SigV4 signs the body as UTF-8, the encoding the A2A SDK's HTTP client sends it in.
 *
 * <p>
 * Redirects are followed by the delegate, with its redirect header policy. Only the first
 * request gets credentials: a redirect within the same origin keeps them, also to a path
 * that no target covers, and a {@code sigv4} signature no longer matches the new URL; a
 * redirect to another origin gets none.
 *
 * @author Andrei Shakirin
 */
public class AgentCoreA2AHttpClient implements A2AHttpClient {

	private final A2AHttpClient delegate;

	private final AgentCoreRequestAuthenticator authenticator;

	private final @Nullable CallerAuthorizationHolder holder;

	public AgentCoreA2AHttpClient(A2AHttpClient delegate, AgentCoreRequestAuthenticator authenticator,
			@Nullable CallerAuthorizationHolder holder) {
		this.delegate = delegate;
		this.authenticator = authenticator;
		this.holder = holder;
	}

	@Override
	public GetBuilder createGet() {
		return new AuthenticatingGet();
	}

	@Override
	public PostBuilder createPost() {
		return new AuthenticatingPost();
	}

	@Override
	public DeleteBuilder createDelete() {
		return new AuthenticatingDelete();
	}

	/**
	 * Collects the URL and the headers of a request until it is sent.
	 *
	 * @param <T> the builder type
	 */
	private abstract class Authenticating<T extends Builder<T>> implements Builder<T> {

		private @Nullable String url;

		private final Map<String, String> headers = new LinkedHashMap<>();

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

		/**
		 * Passes URL and headers, with the credentials of the target, to the delegate's
		 * builder.
		 * @param builder the builder of the delegate
		 * @param method the HTTP method
		 * @param body the request body, or {@code null}
		 * @param <B> the builder type of the delegate
		 * @return the builder of the delegate
		 */
		<B extends Builder<B>> B prepare(B builder, String method, @Nullable String body) {
			if (this.url == null) {
				throw new IllegalStateException("The URL of the request is not set");
			}
			Map<String, String> all = new LinkedHashMap<>(this.headers);
			byte[] bytes = (body != null) ? body.getBytes(StandardCharsets.UTF_8) : null;
			AgentCoreA2AHttpClient.this.authenticator.headers(method, URI.create(this.url), bytes, this::caller)
				.forEach((name, value) -> {
					// HTTP header names are case-insensitive: send one value only
					all.keySet().removeIf(name::equalsIgnoreCase);
					all.put(name, value);
				});
			return builder.url(this.url).addHeaders(all);
		}

		private @Nullable String caller() {
			CallerAuthorizationHolder holder = AgentCoreA2AHttpClient.this.holder;
			return (holder != null) ? holder.current() : null;
		}

	}

	private final class AuthenticatingGet extends Authenticating<GetBuilder> implements GetBuilder {

		private boolean followRedirects;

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
		public A2AHttpResponse get() throws IOException, InterruptedException {
			return this.request().get();
		}

		@Override
		public CompletableFuture<Void> getAsyncSSE(Consumer<ServerSentEvent> messageConsumer,
				Consumer<Throwable> errorConsumer, Runnable completeRunnable) throws IOException, InterruptedException {
			return this.request().getAsyncSSE(messageConsumer, errorConsumer, completeRunnable);
		}

		private GetBuilder request() {
			return this.prepare(AgentCoreA2AHttpClient.this.delegate.createGet(), "GET", null)
				.followRedirects(this.followRedirects);
		}

	}

	private final class AuthenticatingPost extends Authenticating<PostBuilder> implements PostBuilder {

		private @Nullable String body;

		private boolean followRedirects;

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
		public A2AHttpResponse post() throws IOException, InterruptedException {
			return this.request().post();
		}

		@Override
		public CompletableFuture<Void> postAsyncSSE(Consumer<ServerSentEvent> messageConsumer,
				Consumer<Throwable> errorConsumer, Runnable completeRunnable) throws IOException, InterruptedException {
			return this.request().postAsyncSSE(messageConsumer, errorConsumer, completeRunnable);
		}

		private PostBuilder request() {
			PostBuilder builder = this.prepare(AgentCoreA2AHttpClient.this.delegate.createPost(), "POST", this.body)
				.followRedirects(this.followRedirects);
			return (this.body != null) ? builder.body(this.body) : builder;
		}

	}

	private final class AuthenticatingDelete extends Authenticating<DeleteBuilder> implements DeleteBuilder {

		@Override
		DeleteBuilder self() {
			return this;
		}

		@Override
		public A2AHttpResponse delete() throws IOException, InterruptedException {
			return this.prepare(AgentCoreA2AHttpClient.this.delegate.createDelete(), "DELETE", null).delete();
		}

	}

}
