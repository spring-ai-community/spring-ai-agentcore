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

import org.reactivestreams.Publisher;
import org.springaicommunity.agentcore.service.AgentCoreInvocationCallback;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.springframework.http.HttpHeaders;

/**
 * Carries the caller's {@code Authorization} header into a reactive invocation result. A
 * returned {@code Flux} or {@code Mono} runs after the invocation method has returned and
 * {@link CallerAuthorizationCallback} has cleared the holder, so the header is written
 * into its Reactor context under {@link CallerAuthorizationHolder#CONTEXT_KEY}.
 *
 * @author Andrei Shakirin
 */
public class CallerAuthorizationContextPropagationCallback implements AgentCoreInvocationCallback {

	private final CallerAuthorizationHolder holder;

	public CallerAuthorizationContextPropagationCallback(CallerAuthorizationHolder holder) {
		this.holder = holder;
	}

	@Override
	public void beforeInvocation(Object request, HttpHeaders headers) {
	}

	@Override
	public Object processResult(Object request, HttpHeaders headers, Object result) {
		String authorization = this.holder.get();
		if (authorization == null) {
			return result;
		}
		if (result instanceof Flux<?> flux) {
			return flux.contextWrite((context) -> context.put(CallerAuthorizationHolder.CONTEXT_KEY, authorization));
		}
		if (result instanceof Mono<?> mono) {
			return mono.contextWrite((context) -> context.put(CallerAuthorizationHolder.CONTEXT_KEY, authorization));
		}
		if (result instanceof Publisher<?> publisher) {
			return Flux.from(publisher)
				.contextWrite((context) -> context.put(CallerAuthorizationHolder.CONTEXT_KEY, authorization));
		}
		return result;
	}

	@Override
	public void afterInvocation(Object request, HttpHeaders headers) {
	}

}
