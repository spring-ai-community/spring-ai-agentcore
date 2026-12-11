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

package org.springaicommunity.agentcore.memory.shortterm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.memory.AgentCoreMemoryConversationIdParser;
import org.springaicommunity.agentcore.memory.AgentCoreMemoryProperties;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Auto-configuration for the AgentCore client and, on request, the deprecated
 * {@code ChatMemory} stack.
 *
 * <p>
 * The {@link BedrockAgentCoreClient} is created whenever
 * {@code agentcore.memory.memory-id} is set. The
 * {@link AgentCoreShortTermMemoryRepository} is only created with
 * {@code agentcore.memory.chat-memory.enabled=true}: Spring AI 2.1 deprecates the
 * {@code ChatMemory} API for removal in 3.0, and the Session API stack is the default.
 *
 * @author Andrei Shakirin
 */
@AutoConfiguration
@EnableConfigurationProperties({ AgentCoreMemoryProperties.class, AgentCoreShortTermMemoryProperties.class })
public class AgentCoreShortTermMemoryRepositoryAutoConfiguration {

	/**
	 * Prefix of the opt-in switch for the deprecated {@code ChatMemory} stack:
	 * {@code agentcore.memory.chat-memory.enabled=true}.
	 */
	public static final String CHAT_MEMORY_PREFIX = "agentcore.memory.chat-memory";

	private static final Logger logger = LoggerFactory
		.getLogger(AgentCoreShortTermMemoryRepositoryAutoConfiguration.class);

	@Bean(destroyMethod = "close")
	@ConditionalOnMissingBean
	@ConditionalOnProperty(prefix = AgentCoreMemoryProperties.CONFIG_PREFIX, name = "memory-id")
	BedrockAgentCoreClient bedrockAgentCoreClient() {
		logger.info("Creating BedrockAgentCoreClient bean");
		return BedrockAgentCoreClient.create();
	}

	@Bean
	@ConditionalOnMissingBean
	@ConditionalOnProperty(prefix = AgentCoreMemoryProperties.CONFIG_PREFIX, name = "memory-id")
	@ConditionalOnProperty(prefix = CHAT_MEMORY_PREFIX, name = "enabled", havingValue = "true")
	AgentCoreShortTermMemoryRepository memoryRepository(AgentCoreMemoryProperties memory,
			AgentCoreShortTermMemoryProperties shortTerm, BedrockAgentCoreClient client) {
		logger.info("Creating AgentCoreShortTermMemoryRepository bean with memoryId: {}", memory.memoryId());

		Integer totalEventsLimit = ShortTermPropertyResolver.resolve("total-events-limit", shortTerm.totalEventsLimit(),
				memory.totalEventsLimit(), null);
		String defaultSession = ShortTermPropertyResolver.resolve("default-session", shortTerm.defaultSession(),
				memory.defaultSession(), AgentCoreMemoryConversationIdParser.DEFAULT_SESSION);
		int pageSize = ShortTermPropertyResolver.resolve("page-size", shortTerm.pageSize(), memory.pageSize(),
				ShortTermPropertyResolver.DEFAULT_PAGE_SIZE);
		boolean ignoreUnknownRoles = ShortTermPropertyResolver.resolve("ignore-unknown-roles",
				shortTerm.ignoreUnknownRoles(), memory.ignoreUnknownRoles(), Boolean.TRUE);
		ShortTermPropertyResolver.warnIfIgnoreUnknownRolesExplicitlySet(shortTerm, memory);

		return new AgentCoreShortTermMemoryRepository(memory.memoryId(), client, totalEventsLimit, defaultSession,
				pageSize, ignoreUnknownRoles);
	}

}
