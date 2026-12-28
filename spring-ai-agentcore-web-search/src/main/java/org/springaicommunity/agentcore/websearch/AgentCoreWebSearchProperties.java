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

import org.jspecify.annotations.Nullable;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration of the AgentCore Web Search tool.
 *
 * @param webSearchId the identifier of the web search tool, by default the AWS-managed
 * {@code web-search.v1}
 * @param maxResults the number of results when the model asks for none, and the most it
 * can ask for, 1 to 25
 * @param maxTextLength the maximum length of the page text of a result
 * @param country the ISO 3166-1 alpha-2 country code to refine the results for, or
 * {@code null}
 * @param includeDomains the only domains to return results from; the model can narrow
 * them but not widen them
 * @param excludeDomains the domains never to return results from, added to the ones the
 * model excludes
 * @param toolDescription the tool description for the model, or {@code null} for
 * {@link AgentCoreWebSearchClient#DEFAULT_TOOL_DESCRIPTION}
 * @author Andrei Shakirin
 */
@ConfigurationProperties(prefix = "agentcore.web-search")
public record AgentCoreWebSearchProperties(String webSearchId, int maxResults, int maxTextLength,
		@Nullable String country, List<String> includeDomains, List<String> excludeDomains,
		@Nullable String toolDescription) {

	/** The AWS-managed web search tool. */
	public static final String DEFAULT_WEB_SEARCH_ID = "web-search.v1";

	/** The largest number of results the service returns. */
	public static final int SERVICE_MAX_RESULTS = 25;

	public AgentCoreWebSearchProperties {
		if (webSearchId == null || webSearchId.isBlank()) {
			webSearchId = DEFAULT_WEB_SEARCH_ID;
		}
		if (maxResults == 0) {
			maxResults = 5;
		}
		if (maxResults < 1 || maxResults > SERVICE_MAX_RESULTS) {
			throw new IllegalArgumentException(
					"agentcore.web-search.max-results must be between 1 and 25, but is " + maxResults);
		}
		if (maxTextLength == 0) {
			maxTextLength = 2000;
		}
		if (maxTextLength < 1) {
			throw new IllegalArgumentException(
					"agentcore.web-search.max-text-length must be positive, but is " + maxTextLength);
		}
		if (country != null && country.isBlank()) {
			country = null;
		}
		includeDomains = (includeDomains != null) ? List.copyOf(includeDomains) : List.of();
		excludeDomains = (excludeDomains != null) ? List.copyOf(excludeDomains) : List.of();
	}

}
