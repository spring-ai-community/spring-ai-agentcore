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

package com.unicorn.websearch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * Asks the model a question about current events; the model answers with the
 * {@code webSearch} tool and cites the URLs.
 */
@SpringBootApplication
public class WebSearchExampleApplication {

	private static final Logger logger = LoggerFactory.getLogger(WebSearchExampleApplication.class);

	public static void main(String[] args) {
		SpringApplication.run(WebSearchExampleApplication.class, args);
	}

	@Bean
	CommandLineRunner run(ChatClient.Builder chatClientBuilder,
			@Qualifier("webSearchToolCallbackProvider") ToolCallbackProvider webSearch,
			@Value("${app.question}") String question) {
		ChatClient chatClient = chatClientBuilder.defaultToolCallbacks(webSearch).build();
		return (args) -> {
			logger.info("Question: {}", question);
			logger.info("Answer: {}", chatClient.prompt().user(question).call().content());
		};
	}

}
