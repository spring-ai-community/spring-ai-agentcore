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

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Tests for {@link AgentCoreWebSearchAutoConfiguration}.
 */
class AgentCoreWebSearchAutoConfigurationTests {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(AgentCoreWebSearchAutoConfiguration.class))
		.withBean(BedrockAgentCoreClient.class, () -> mock(BedrockAgentCoreClient.class));

	@Test
	void providesTheWebSearchTool() {
		this.contextRunner.run((context) -> {
			assertThat(context).hasSingleBean(AgentCoreWebSearchClient.class);
			ToolCallback[] tools = context.getBean("webSearchToolCallbackProvider", ToolCallbackProvider.class)
				.getToolCallbacks();
			assertThat(tools).singleElement().satisfies((tool) -> {
				assertThat(tool.getToolDefinition().name()).isEqualTo("webSearch");
				assertThat(tool.getToolDefinition().description())
					.isEqualTo(AgentCoreWebSearchClient.DEFAULT_TOOL_DESCRIPTION);
				assertThat(tool.getToolDefinition().inputSchema()).contains("query", "includeDomains",
						"publishedAfter");
			});
		});
	}

	@Test
	void bindsTheProperties() {
		this.contextRunner
			.withPropertyValues("agentcore.web-search.max-results=10", "agentcore.web-search.max-text-length=500",
					"agentcore.web-search.country=DE",
					"agentcore.web-search.exclude-domains=a.example.com,b.example.com",
					"agentcore.web-search.tool-description=Search the docs")
			.run((context) -> {
				AgentCoreWebSearchProperties properties = context.getBean(AgentCoreWebSearchProperties.class);
				assertThat(properties.webSearchId()).isEqualTo("web-search.v1");
				assertThat(properties.maxResults()).isEqualTo(10);
				assertThat(properties.maxTextLength()).isEqualTo(500);
				assertThat(properties.country()).isEqualTo("DE");
				assertThat(properties.includeDomains()).isEmpty();
				assertThat(properties.excludeDomains()).containsExactly("a.example.com", "b.example.com");
				assertThat(context.getBean("webSearchToolCallbackProvider", ToolCallbackProvider.class)
					.getToolCallbacks()[0].getToolDefinition()
					.description()).isEqualTo("Search the docs");
			});
	}

	@Test
	void failsFastOnTooManyResults() {
		this.contextRunner.withPropertyValues("agentcore.web-search.max-results=26")
			.run((context) -> assertThat(context).hasFailed()
				.getFailure()
				.rootCause()
				.hasMessageContaining("max-results must be between 1 and 25"));
	}

	@Test
	void backsOffForAToolProviderOfTheApplication() {
		ToolCallbackProvider own = ToolCallbackProvider.from();
		this.contextRunner.withBean("webSearchToolCallbackProvider", ToolCallbackProvider.class, () -> own)
			.run((context) -> assertThat(context.getBean("webSearchToolCallbackProvider")).isSameAs(own));
	}

}
