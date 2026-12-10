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

/**
 * Thread-local holder for the {@code Authorization} header of the current AgentCore
 * invocation, set by {@link CallerAuthorizationCallback} before the invocation and
 * cleared after it.
 *
 * @author Andrei Shakirin
 */
public class CallerAuthorizationHolder {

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
	 * Removes the {@code Authorization} header of the current thread.
	 */
	public void clear() {
		this.authorization.remove();
	}

}
