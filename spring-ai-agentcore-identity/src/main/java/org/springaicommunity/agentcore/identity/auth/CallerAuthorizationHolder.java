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

import org.jspecify.annotations.Nullable;

import org.springframework.ai.model.tool.internal.ToolCallReactiveContextHolder;
import org.springframework.util.ClassUtils;

/**
 * Thread-local holder for the {@code Authorization} header of the current AgentCore
 * invocation, set by {@link CallerAuthorizationCallback} before the invocation and
 * cleared after it.
 *
 * <p>
 * A streaming invocation runs after the invocation method has returned, so
 * {@link CallerAuthorizationContextPropagationCallback} also writes the header into the
 * Reactor context of the returned stream under {@link #CONTEXT_KEY}. {@link #current()}
 * finds it there during the tool calls of a streaming {@code ChatClient} request.
 *
 * @author Andrei Shakirin
 */
public class CallerAuthorizationHolder {

	/**
	 * Key of the {@code Authorization} header in a Reactor context and in an MCP
	 * transport context.
	 */
	public static final String CONTEXT_KEY = "org.springaicommunity.agentcore.identity.callerAuthorization";

	private static final boolean SPRING_AI_TOOLS_PRESENT = ClassUtils.isPresent(
			"org.springframework.ai.model.tool.internal.ToolCallReactiveContextHolder",
			CallerAuthorizationHolder.class.getClassLoader());

	private final ThreadLocal<String> authorization = new ThreadLocal<>();

	/**
	 * Sets the {@code Authorization} header for the current thread.
	 * @param authorization the header value
	 */
	public void set(String authorization) {
		this.authorization.set(authorization);
	}

	/**
	 * Returns the {@code Authorization} header of the current thread.
	 * @return the header value, or {@code null} when none is set
	 */
	public @Nullable String get() {
		return this.authorization.get();
	}

	/**
	 * Returns the {@code Authorization} header of the current invocation: the one of the
	 * current thread or, in a tool call of a streaming {@code ChatClient} request, the
	 * one in the Reactor context of the request.
	 * @return the header value, or {@code null} when none is found
	 */
	public @Nullable String current() {
		String value = this.get();
		if (value == null && SPRING_AI_TOOLS_PRESENT) {
			value = ToolCallContext.authorization();
		}
		return value;
	}

	/**
	 * Removes the {@code Authorization} header of the current thread.
	 */
	public void clear() {
		this.authorization.remove();
	}

	// Separate class, so Spring AI is only loaded when it is present.
	private static final class ToolCallContext {

		static @Nullable String authorization() {
			// Spring AI's ToolCallingAdvisor sets the request's Reactor context while it
			// runs
			// the tool calls of a streaming request
			Object value = ToolCallReactiveContextHolder.getContext().getOrDefault(CONTEXT_KEY, null);
			return (value instanceof String authorization) ? authorization : null;
		}

	}

}
