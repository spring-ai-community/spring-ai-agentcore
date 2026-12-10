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

package org.springaicommunity.example.gatewayauth;

import org.springaicommunity.agentcore.annotation.AgentCoreInvocation;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.stereotype.Service;

/**
 * Agent whose tools come from an AgentCore Gateway over MCP. The Gateway credentials are
 * not in this class: {@code agentcore.auth.targets} adds them to the MCP requests, SigV4
 * in the {@code iam} profile and the caller's token in the {@code jwt} profile.
 */
@Service
public class GatewayAgent {

	private final ChatClient chatClient;

	private final ToolCallbackProvider gatewayTools;

	public GatewayAgent(ChatClient.Builder chatClient, ToolCallbackProvider gatewayTools) {
		this.chatClient = chatClient.build();
		this.gatewayTools = gatewayTools;
	}

	/**
	 * Answers the prompt, as one response or, with {@code "stream": true}, as a stream of
	 * server-sent events. A stream calls the Gateway tools after this method has returned.
	 * @param request the prompt and whether to stream the answer
	 * @return the answer, a {@code String} or a {@code Flux<String>}
	 */
	@AgentCoreInvocation
	public Object invoke(PromptRequest request) {
		// tools are listed on the first invocation: with JWT pass-through the Gateway
		// accepts only a caller's token
		ChatClient.ChatClientRequestSpec prompt = this.chatClient.prompt()
			.user(request.prompt())
			.toolCallbacks(this.gatewayTools);
		return request.stream() ? prompt.stream().content() : prompt.call().content();
	}

	public record PromptRequest(String prompt, boolean stream) {
	}

}
