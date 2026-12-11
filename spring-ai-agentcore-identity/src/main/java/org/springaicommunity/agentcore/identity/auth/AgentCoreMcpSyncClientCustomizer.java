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

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.common.McpTransportContext;

import org.springframework.ai.mcp.customizer.McpClientCustomizer;

/**
 * Makes synchronous MCP clients capture the caller's {@code Authorization} header on the
 * thread that calls them ({@link CallerAuthorizationHolder#current()}), so
 * {@link AgentCoreMcpRequestCustomizer} can forward it from the thread that sends the
 * request.
 *
 * <p>
 * It sets the client's transport context provider, which replaces any provider set
 * before, for example by another MCP security library.
 *
 * @author Andrei Shakirin
 */
public class AgentCoreMcpSyncClientCustomizer implements McpClientCustomizer<McpClient.SyncSpec> {

	private final CallerAuthorizationHolder holder;

	public AgentCoreMcpSyncClientCustomizer(CallerAuthorizationHolder holder) {
		this.holder = holder;
	}

	@Override
	public void customize(String name, McpClient.SyncSpec spec) {
		spec.transportContextProvider(() -> {
			String authorization = this.holder.current();
			return (authorization != null)
					? McpTransportContext.create(Map.of(CallerAuthorizationHolder.CONTEXT_KEY, authorization))
					: McpTransportContext.EMPTY;
		});
	}

}
