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

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeWebSearchRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeWebSearchResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

/**
 * Tests for {@link AgentCoreWebSearchClient}.
 */
class AgentCoreWebSearchClientTests {

	private final BedrockAgentCoreClient sdk = mock(BedrockAgentCoreClient.class);

	@BeforeEach
	void noResults() {
		given(this.sdk.invokeWebSearch(any(InvokeWebSearchRequest.class)))
			.willReturn(InvokeWebSearchResponse.builder().results(List.of()).build());
	}

	@Test
	void searchesWithTheDefaultsAndMapsTheResults() {
		Instant published = Instant.parse("2026-12-01T10:00:00Z");
		given(this.sdk.invokeWebSearch(any(InvokeWebSearchRequest.class))).willReturn(InvokeWebSearchResponse.builder()
			.results((
					result) -> result.title("Spring AI").url("https://spring.io").publishedAt(published).text("abcdef"))
			.build());

		List<WebSearchResult> results = this.client(properties(3, 4, null, List.of(), List.of()))
			.search(WebSearchRequest.of("  spring ai  "));

		InvokeWebSearchRequest sent = this.sent();
		assertThat(sent.webSearchId()).isEqualTo("web-search.v1");
		assertThat(sent.searchQuery()).isEqualTo("spring ai");
		assertThat(sent.maxResults()).isEqualTo(3);
		assertThat(sent.filters()).isNull();
		assertThat(sent.userLocation()).isNull();
		assertThat(results).containsExactly(new WebSearchResult("Spring AI", "https://spring.io", published, "abcd"));
	}

	@Test
	void capsTheNumberOfResultsTheModelAsksFor() {
		AgentCoreWebSearchClient client = this.client(properties(5, 100, null, List.of(), List.of()));

		client.search(new WebSearchRequest("q", 20, null, null, null));

		assertThat(this.sent().maxResults()).isEqualTo(5);
	}

	@Test
	void keepsTheConfiguredDomainLimits() {
		AgentCoreWebSearchClient client = this
			.client(properties(5, 100, "DE", List.of("spring.io", "aws.amazon.com"), List.of("spam.example.com")));

		client.search(new WebSearchRequest("q", null, List.of("spring.io", "other.example.com"),
				List.of("ads.example.com"), "2026-12-01"));

		InvokeWebSearchRequest sent = this.sent();
		assertThat(sent.filters().domainFilter().include()).containsExactly("spring.io");
		assertThat(sent.filters().domainFilter().exclude()).containsExactly("spam.example.com", "ads.example.com");
		assertThat(sent.filters().publishedDateFilter().publishedAfter())
			.isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
		assertThat(sent.userLocation().country()).isEqualTo("DE");
	}

	@Test
	void usesTheConfiguredDomainsWhenTheModelIncludesOthersOnly() {
		AgentCoreWebSearchClient client = this.client(properties(5, 100, null, List.of("spring.io"), List.of()));

		client.search(new WebSearchRequest("q", null, List.of("other.example.com"), null, null));

		assertThat(this.sent().filters().domainFilter().include()).containsExactly("spring.io");
	}

	@Test
	void rejectsAnInvalidQueryOrDateWithoutCallingTheService() {
		AgentCoreWebSearchClient client = this.client(properties(5, 100, null, List.of(), List.of()));

		assertThatIllegalArgumentException().isThrownBy(() -> client.search(WebSearchRequest.of(" ")))
			.withMessageContaining("1 to 200 characters");
		assertThatIllegalArgumentException().isThrownBy(() -> client.search(WebSearchRequest.of("x".repeat(201))));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> client.search(new WebSearchRequest("q", null, null, null, "last week")))
			.withMessageContaining("ISO-8601");
		then(this.sdk).should(never()).invokeWebSearch(any(InvokeWebSearchRequest.class));
	}

	private AgentCoreWebSearchClient client(AgentCoreWebSearchProperties properties) {
		return new AgentCoreWebSearchClient(this.sdk, properties);
	}

	private InvokeWebSearchRequest sent() {
		ArgumentCaptor<InvokeWebSearchRequest> captor = ArgumentCaptor.forClass(InvokeWebSearchRequest.class);
		then(this.sdk).should().invokeWebSearch(captor.capture());
		return captor.getValue();
	}

	private static AgentCoreWebSearchProperties properties(int maxResults, int maxTextLength, String country,
			List<String> include, List<String> exclude) {
		return new AgentCoreWebSearchProperties(null, maxResults, maxTextLength, country, include, exclude, null);
	}

}
