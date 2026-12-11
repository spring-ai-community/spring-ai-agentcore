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

import org.jspecify.annotations.Nullable;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Authenticates {@code RestClient} and {@code RestTemplate} requests to the configured
 * targets; requests to other URLs pass unchanged. Add it to a client with
 * {@code RestClient.builder().requestInterceptor(interceptor)}. Register it after
 * interceptors that change the body, since SigV4 signs the body as it is here.
 *
 * @author Andrei Shakirin
 */
public class AgentCoreAuthClientHttpRequestInterceptor implements ClientHttpRequestInterceptor {

	private final AgentCoreRequestAuthenticator authenticator;

	private final @Nullable CallerAuthorizationHolder holder;

	public AgentCoreAuthClientHttpRequestInterceptor(AgentCoreRequestAuthenticator authenticator,
			@Nullable CallerAuthorizationHolder holder) {
		this.authenticator = authenticator;
		this.holder = holder;
	}

	@Override
	public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
			throws IOException {
		this.authenticator
			.headers(request.getMethod().name(), request.getURI(), body,
					() -> (this.holder != null) ? this.holder.current() : null)
			.forEach(request.getHeaders()::set);
		return execution.execute(request, body);
	}

}
