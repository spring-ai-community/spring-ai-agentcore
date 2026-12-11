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

import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springaicommunity.agentcore.service.AgentCoreInvocationCallback;

import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;

/**
 * Keeps the {@code Authorization} header of an AgentCore invocation in a
 * {@link CallerAuthorizationHolder} while the invocation runs. AgentCore Runtime forwards
 * the header only when its request header allowlist contains {@code Authorization}.
 *
 * @author Andrei Shakirin
 */
public class CallerAuthorizationCallback implements AgentCoreInvocationCallback {

	private final CallerAuthorizationHolder holder;

	public CallerAuthorizationCallback(CallerAuthorizationHolder holder) {
		this.holder = holder;
	}

	@Override
	public void beforeInvocation(Object request, HttpHeaders headers) {
		String authorization = headers.getFirst(AgentCoreHeaders.AUTHORIZATION);
		if (authorization != null) {
			this.holder.set(authorization);
		}
	}

	@Override
	public void afterInvocation(Object request, HttpHeaders headers) {
		this.holder.clear();
	}

	@Override
	public int getOrder() {
		return Ordered.HIGHEST_PRECEDENCE;
	}

}
