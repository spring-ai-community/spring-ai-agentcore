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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import org.jspecify.annotations.Nullable;

/**
 * Input of the {@code webSearch} tool.
 *
 * @param query the text to search for
 * @param maxResults the number of results, or {@code null} for the configured default
 * @param includeDomains the only domains to return results from, or {@code null}
 * @param excludeDomains the domains not to return results from, or {@code null}
 * @param publishedAfter the earliest publication date, ISO-8601 date or timestamp, or
 * {@code null}
 * @author Andrei Shakirin
 */
public record WebSearchRequest(@JsonProperty(
		required = true) @JsonPropertyDescription("The text to search for, at most 200 characters") String query,

		@JsonPropertyDescription("Number of results to return; leave empty for the default") @Nullable Integer maxResults,

		@JsonPropertyDescription("Only return results from these domains") @Nullable List<String> includeDomains,

		@JsonPropertyDescription("Do not return results from these domains") @Nullable List<String> excludeDomains,

		@JsonPropertyDescription("Earliest publication date, e.g. 2026-12-01") @Nullable String publishedAfter) {

	/**
	 * Creates a request with the query only.
	 * @param query the text to search for
	 * @return the request
	 */
	public static WebSearchRequest of(String query) {
		return new WebSearchRequest(query, null, null, null, null);
	}

}
