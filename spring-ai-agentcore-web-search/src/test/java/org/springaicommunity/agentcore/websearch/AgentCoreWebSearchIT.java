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

import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for the AgentCore Web Search tool against the AWS-managed
 * {@code web-search.v1}.
 */
@Tag("integration")
@EnabledIfEnvironmentVariable(named = "AGENTCORE_IT", matches = "true")
@SpringBootTest(classes = AgentCoreWebSearchIT.TestApp.class, properties = "agentcore.web-search.max-results=3")
class AgentCoreWebSearchIT {

	@Autowired
	private AgentCoreWebSearchClient client;

	@Autowired
	@Qualifier("webSearchToolCallbackProvider")
	private ToolCallbackProvider tools;

	@Test
	void searchesTheWeb() {
		List<WebSearchResult> results = this.client
			.search(new WebSearchRequest("Spring AI framework", null, List.of("spring.io"), null, null));

		assertThat(results).isNotEmpty().hasSizeLessThanOrEqualTo(3).allSatisfy((result) -> {
			assertThat(result.url()).startsWith("https://").contains("spring.io");
			assertThat(result.text()).hasSizeLessThanOrEqualTo(2000);
		});
	}

	@Test
	void answersAToolCallWithJson() {
		String output = this.tools.getToolCallbacks()[0].call("{\"query\":\"Amazon Bedrock AgentCore\"}");

		assertThat(output).startsWith("[").contains("\"url\"", "\"title\"");
	}

	@SpringBootApplication
	static class TestApp {

	}

}
