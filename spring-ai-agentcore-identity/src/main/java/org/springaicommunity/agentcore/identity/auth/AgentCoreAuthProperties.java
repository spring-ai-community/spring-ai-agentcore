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

import java.util.Map;

import org.jspecify.annotations.Nullable;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Credentials the agent adds to its own HTTP calls, per target:
 *
 * <pre>
 * agentcore.auth.targets.weather-gateway.url=https://abc.gateway.bedrock-agentcore.us-east-1.amazonaws.com/mcp
 * agentcore.auth.targets.weather-gateway.type=sigv4
 * </pre>
 *
 * A request gets credentials only when its URL matches a target: same scheme, host and
 * port, and a path at or below the target path. Other requests are not changed.
 *
 * @param targets the targets by name
 * @author Andrei Shakirin
 */
@ConfigurationProperties(prefix = AgentCoreAuthProperties.CONFIG_PREFIX)
public record AgentCoreAuthProperties(@Nullable Map<String, Target> targets) {

	/**
	 * Prefix of the properties.
	 */
	public static final String CONFIG_PREFIX = "agentcore.auth";

	public AgentCoreAuthProperties {
		targets = (targets != null) ? Map.copyOf(targets) : Map.of();
	}

	/**
	 * A destination of the agent's calls and how to authenticate to it.
	 *
	 * @param url the base URL; requests at or below it are authenticated
	 * @param type how requests are authenticated
	 * @param service the SigV4 signing name; {@code bedrock-agentcore} when not set
	 * @param region the SigV4 signing region; the AWS default region chain when not set
	 */
	public record Target(@Nullable String url, @Nullable Type type, @Nullable String service, @Nullable String region) {

	}

	/**
	 * How the requests to a target are authenticated.
	 */
	public enum Type {

		/**
		 * Sign the request with AWS SigV4, using the AWS default credentials chain.
		 */
		SIGV4,

		/**
		 * Forward the {@code Authorization} header of the current AgentCore invocation.
		 */
		BEARER_PASSTHROUGH

	}

}
