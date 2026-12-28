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

package org.springaicommunity.agentcore.websearch;

import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Auto-configuration of the AgentCore Web Search tool: an
 * {@link AgentCoreWebSearchClient} and a {@link ToolCallbackProvider} with the
 * {@code webSearch} tool.
 *
 * @author Andrei Shakirin
 */
@AutoConfiguration
@EnableConfigurationProperties(AgentCoreWebSearchProperties.class)
public class AgentCoreWebSearchAutoConfiguration {

	/** The name of the tool. */
	public static final String TOOL_NAME = "webSearch";

	@Bean(destroyMethod = "close")
	@ConditionalOnMissingBean
	BedrockAgentCoreClient bedrockAgentCoreClient() {
		return BedrockAgentCoreClient.create();
	}

	@Bean
	@ConditionalOnMissingBean
	AgentCoreWebSearchClient agentCoreWebSearchClient(BedrockAgentCoreClient client,
			AgentCoreWebSearchProperties properties) {
		return new AgentCoreWebSearchClient(client, properties);
	}

	@Bean
	@ConditionalOnMissingBean(name = "webSearchToolCallbackProvider")
	ToolCallbackProvider webSearchToolCallbackProvider(AgentCoreWebSearchClient client,
			AgentCoreWebSearchProperties properties) {
		String description = (properties.toolDescription() != null && !properties.toolDescription().isBlank())
				? properties.toolDescription() : AgentCoreWebSearchClient.DEFAULT_TOOL_DESCRIPTION;
		return ToolCallbackProvider.from(FunctionToolCallback.builder(TOOL_NAME, client::search)
			.description(description)
			.inputType(WebSearchRequest.class)
			.build());
	}

}
