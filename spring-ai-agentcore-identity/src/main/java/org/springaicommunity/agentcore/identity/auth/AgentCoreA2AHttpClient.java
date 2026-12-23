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
import org.a2aproject.sdk.client.http.RedirectHeaderPolicy;
import org.a2aproject.sdk.client.http.RedirectHeaderPolicy.RedirectedRequest;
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
 * With {@code followRedirects(true)}, this client follows one redirect itself: the
 * headers of the request are filtered with its {@link RedirectHeaderPolicy},
 * {@link RedirectHeaderPolicy#DEFAULT} unless one is passed, and the follow-up request
 * gets the credentials of the target that matches its URL, or none. The delegate is
 * called without redirects, so a policy configured on the delegate does not apply; pass
 * it to this client instead. The follow-up request is sent with the delegate, also to
 * another origin.
 *
 * @author Andrei Shakirin
 */
public class AgentCoreA2AHttpClient implements A2AHttpClient {

	private final A2AHttpClient delegate;

	private final AgentCoreRequestAuthenticator authenticator;

	private final @Nullable CallerAuthorizationHolder holder;

	private final RedirectHeaderPolicy redirectHeaderPolicy;

	public AgentCoreA2AHttpClient(A2AHttpClient delegate, AgentCoreRequestAuthenticator authenticator,
			@Nullable CallerAuthorizationHolder holder) {
		this(delegate, authenticator, holder, RedirectHeaderPolicy.DEFAULT);
	}

	public AgentCoreA2AHttpClient(A2AHttpClient delegate, AgentCoreRequestAuthenticator authenticator,
			@Nullable CallerAuthorizationHolder holder, RedirectHeaderPolicy redirectHeaderPolicy) {
		this.delegate = delegate;
		this.authenticator = authenticator;
		this.holder = holder;
		this.redirectHeaderPolicy = redirectHeaderPolicy;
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

		/**
		 * Returns the follow-up request for a redirect response, with the headers of this
		 * request that may be sent to its target.
		 * @param response the response
		 * @return the follow-up request, or {@code null} when the response is no redirect
		 * that may be followed
		 */
		@Nullable RedirectedRequest redirect(A2AHttpResponse response) {
			return AgentCoreA2AHttpClient.this.redirectHeaderPolicy
				.redirectedRequest(URI.create(this.url), response.status(), response.headers().firstValue("Location"),
						this.headers)
				.orElse(null);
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
			A2AHttpResponse response = this.prepare(AgentCoreA2AHttpClient.this.delegate.createGet(), "GET", null)
				.get();
			RedirectedRequest redirect = (this.followRedirects) ? this.redirect(response) : null;
			if (redirect == null) {
				return response;
			}
			return AgentCoreA2AHttpClient.this.createGet()
				.url(redirect.target().toString())
				.addHeaders(redirect.headers())
				.get();
		}

		@Override
		public CompletableFuture<Void> getAsyncSSE(Consumer<ServerSentEvent> messageConsumer,
				Consumer<Throwable> errorConsumer, Runnable completeRunnable) throws IOException, InterruptedException {
			return this.prepare(AgentCoreA2AHttpClient.this.delegate.createGet(), "GET", null)
				.getAsyncSSE(messageConsumer, errorConsumer, completeRunnable);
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
			A2AHttpResponse response = this.request().post();
			RedirectedRequest redirect = (this.followRedirects) ? this.redirect(response) : null;
			if (redirect == null) {
				return response;
			}
			String target = redirect.target().toString();
			if (redirect.redirectAsGet()) {
				return AgentCoreA2AHttpClient.this.createGet().url(target).addHeaders(redirect.headers()).get();
			}
			PostBuilder followUp = AgentCoreA2AHttpClient.this.createPost().url(target).addHeaders(redirect.headers());
			return ((this.body != null) ? followUp.body(this.body) : followUp).post();
		}

		@Override
		public CompletableFuture<Void> postAsyncSSE(Consumer<ServerSentEvent> messageConsumer,
				Consumer<Throwable> errorConsumer, Runnable completeRunnable) throws IOException, InterruptedException {
			return this.request().postAsyncSSE(messageConsumer, errorConsumer, completeRunnable);
		}

		private PostBuilder request() {
			PostBuilder builder = this.prepare(AgentCoreA2AHttpClient.this.delegate.createPost(), "POST", this.body);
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
