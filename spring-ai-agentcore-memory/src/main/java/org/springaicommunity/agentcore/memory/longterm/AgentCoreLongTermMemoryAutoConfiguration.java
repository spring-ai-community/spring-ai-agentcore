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

package org.springaicommunity.agentcore.memory.longterm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.memory.AgentCoreMemoryException;
import org.springaicommunity.agentcore.memory.AgentCoreMemoryProperties;
import org.springaicommunity.agentcore.memory.longterm.AgentCoreLongTermMemoryNamespaceValidator.ValidatedPatterns;
import org.springaicommunity.agentcore.memory.longterm.AgentCoreLongTermMemoryStrategyDiscovery.DiscoveredStrategy;
import org.springaicommunity.agentcore.memory.longterm.strategy.EpisodicMemoryStrategyHandler;
import org.springaicommunity.agentcore.memory.longterm.strategy.SemanticMemoryStrategyHandler;
import org.springaicommunity.agentcore.memory.longterm.strategy.SummaryMemoryStrategyHandler;
import org.springaicommunity.agentcore.memory.longterm.strategy.UserPreferenceMemoryStrategyHandler;
import org.springaicommunity.agentcore.memory.shortterm.AgentCoreShortTermMemoryRepository;
import org.springaicommunity.agentcore.memory.shortterm.AgentCoreShortTermMemoryRepositoryAutoConfiguration;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;

import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * Auto-configuration for AgentCore Long-Term Memory.
 *
 * @author Yuriy Bezsonov
 */
@AutoConfiguration(after = AgentCoreShortTermMemoryRepositoryAutoConfiguration.class)
@ConditionalOnBean({ BedrockAgentCoreClient.class, AgentCoreMemoryProperties.class })
@EnableConfigurationProperties(AgentCoreLongTermMemoryProperties.class)
public class AgentCoreLongTermMemoryAutoConfiguration {

	private static final Logger logger = LoggerFactory.getLogger(AgentCoreLongTermMemoryAutoConfiguration.class);

	@Bean
	@ConditionalOnMissingBean
	@Conditional(AnyStrategyConfiguredCondition.class)
	Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
		return BedrockAgentCoreControlClient::create;
	}

	/**
	 * Bridge bean exposing the AgentCore short-term repository as the generic Spring AI
	 * {@link ChatMemoryRepository}.
	 * @param shortTermMemoryRepository the AgentCore-backed short-term repository
	 * @return the same repository typed as {@link ChatMemoryRepository}
	 * @deprecated since 2.2.0, for removal in 3.0.0. Use the Session API stack, the
	 * default. Created only with {@code agentcore.memory.chat-memory.enabled=true}.
	 */
	@Bean
	@ConditionalOnMissingBean
	@Conditional(AnyStrategyConfiguredCondition.class)
	@ConditionalOnProperty(prefix = AgentCoreShortTermMemoryRepositoryAutoConfiguration.CHAT_MEMORY_PREFIX,
			name = "enabled", havingValue = "true")
	@Deprecated(since = "2.2.0", forRemoval = true)
	ChatMemoryRepository chatMemoryRepository(AgentCoreShortTermMemoryRepository shortTermMemoryRepository) {
		return shortTermMemoryRepository;
	}

	/**
	 * Bridge bean exposing a {@link ChatMemory} built from the AgentCore short-term
	 * repository.
	 * @param shortTermMemoryRepository the AgentCore-backed short-term repository
	 * @return a {@link MessageWindowChatMemory} instance
	 * @deprecated since 2.2.0, for removal in 3.0.0. Use the Session API stack, the
	 * default. Created only with {@code agentcore.memory.chat-memory.enabled=true}.
	 */
	@Bean
	@ConditionalOnMissingBean
	@Conditional(AnyStrategyConfiguredCondition.class)
	@ConditionalOnProperty(prefix = AgentCoreShortTermMemoryRepositoryAutoConfiguration.CHAT_MEMORY_PREFIX,
			name = "enabled", havingValue = "true")
	@Deprecated(since = "2.2.0", forRemoval = true)
	ChatMemory chatMemory(AgentCoreShortTermMemoryRepository shortTermMemoryRepository) {
		return MessageWindowChatMemory.builder().chatMemoryRepository(shortTermMemoryRepository).build();
	}

	/**
	 * Combines the {@code ChatMemory} advisor with the long-term memory advisors.
	 * @param ltmAdvisors the long-term memory advisors
	 * @param chatMemory the chat memory
	 * @return the combined advisors
	 * @deprecated since 2.5.0, for removal in 3.0.0. Use {@code AgentCoreSessionMemory}
	 * of the Session API stack, the default. Created only with
	 * {@code agentcore.memory.chat-memory.enabled=true}.
	 */
	@Bean
	@ConditionalOnMissingBean
	@Conditional(AnyStrategyConfiguredCondition.class)
	@ConditionalOnProperty(prefix = AgentCoreShortTermMemoryRepositoryAutoConfiguration.CHAT_MEMORY_PREFIX,
			name = "enabled", havingValue = "true")
	@Deprecated(since = "2.5.0", forRemoval = true)
	AgentCoreMemory agentCoreLongTermMemory(List<AgentCoreLongTermMemoryAdvisor> ltmAdvisors, ChatMemory chatMemory) {
		var stmAdvisor = MessageChatMemoryAdvisor.builder(chatMemory).build();
		return new AgentCoreMemory(stmAdvisor, ltmAdvisors);
	}

	@Bean
	@ConditionalOnMissingBean
	@Conditional(AnyStrategyConfiguredCondition.class)
	AgentCoreLongTermMemoryRetriever agentCoreLongTermMemoryRetriever(BedrockAgentCoreClient client,
			AgentCoreMemoryProperties memoryConfig) {
		return new AgentCoreLongTermMemoryRetriever(client, memoryConfig.memoryId());
	}

	// ==================== Autodiscovery Mode ====================

	@Bean
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.CONFIG_PREFIX, name = "auto-discovery",
			havingValue = "true")
	List<AgentCoreLongTermMemoryAdvisor> autoDiscoveredAdvisors(AgentCoreLongTermMemoryRetriever retriever,
			AgentCoreMemoryProperties memoryConfig, AgentCoreLongTermMemoryProperties config,
			Supplier<BedrockAgentCoreControlClient> controlClientFactory) {

		String memoryId = memoryConfig.memoryId();

		List<DiscoveredStrategy> discovered;
		try (BedrockAgentCoreControlClient controlClient = controlClientFactory.get()) {
			var discovery = new AgentCoreLongTermMemoryStrategyDiscovery(controlClient);
			discovered = discovery.discoverStrategies(memoryId);
		}

		if (discovered.isEmpty()) {
			logger.warn("Autodiscovery enabled but no strategies found in memory: {}", memoryId);
			return List.of();
		}

		try (BedrockAgentCoreControlClient controlClient = controlClientFactory.get()) {
			AgentCoreLongTermMemoryNamespaceRegistrar registrar = (config.namespace().autoRegister())
					? new AgentCoreLongTermMemoryNamespaceRegistrar(controlClient) : null;

			var factory = new AgentCoreLongTermMemoryAutoDiscoveryAdvisorFactory(retriever, config, memoryId,
					registrar);
			return factory.createAdvisors(discovered);
		}
	}

	// ==================== Explicit Configuration Mode ====================

	/**
	 * Validates the explicitly configured namespace patterns against the memory at
	 * startup. The advisors below are built with the validated patterns, which follow the
	 * trailing slash of the memory's namespaces.
	 * @param memoryConfig the memory configuration
	 * @param longTermMemoryProperties the long-term memory configuration
	 * @param controlClientFactory creates the control-plane client for validation
	 * @return the validated patterns
	 */
	@Bean
	@Conditional(AnyStrategyConfiguredCondition.class)
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.CONFIG_PREFIX, name = "auto-discovery",
			havingValue = "false", matchIfMissing = true)
	ValidatedPatterns agentCoreLongTermMemoryValidatedPatterns(AgentCoreMemoryProperties memoryConfig,
			AgentCoreLongTermMemoryProperties longTermMemoryProperties,
			Supplier<BedrockAgentCoreControlClient> controlClientFactory) {
		Map<String, AgentCoreLongTermMemoryStrategyType> typesByStrategy = collectTypesByStrategy(
				longTermMemoryProperties);
		Map<String, List<String>> namespacesByStrategy = this.collectNamespacesByStrategy(longTermMemoryProperties);
		Map<String, String> reflectionNamespacesByStrategy = this
			.collectReflectionNamespacesByStrategy(longTermMemoryProperties);
		if (namespacesByStrategy.isEmpty() && reflectionNamespacesByStrategy.isEmpty()) {
			return ValidatedPatterns.NONE;
		}
		try (BedrockAgentCoreControlClient controlClient = controlClientFactory.get()) {
			AgentCoreLongTermMemoryNamespaceRegistrar registrar = new AgentCoreLongTermMemoryNamespaceRegistrar(
					controlClient);
			AgentCoreLongTermMemoryNamespaceValidator validator = new AgentCoreLongTermMemoryNamespaceValidator(
					controlClient, registrar, longTermMemoryProperties.namespace().autoRegister(), typesByStrategy);
			return validator.validate(memoryConfig.memoryId(), namespacesByStrategy, reflectionNamespacesByStrategy);
		}
	}

	@Bean
	@ConditionalOnMissingBean(name = "semanticAdvisor")
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.Semantic.CONFIG_PREFIX, name = "strategy-id")
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.CONFIG_PREFIX, name = "auto-discovery",
			havingValue = "false", matchIfMissing = true)
	AgentCoreLongTermMemoryAdvisor semanticAdvisor(AgentCoreLongTermMemoryRetriever retriever,
			AgentCoreLongTermMemoryProperties config, ValidatedPatterns patterns) {
		var c = config.semantic();
		var handler = SemanticMemoryStrategyHandler.builder()
			.strategyId(c.strategyId())
			.namespacePattern(patterns.namespacePattern(c.strategyId(), c.resolveNamespacePattern()))
			.topK(c.topK())
			.contextLabel(AgentCoreLongTermMemoryStrategyType.SEMANTIC.contextLabel())
			.build();
		return AgentCoreLongTermMemoryAdvisor.builder(retriever)
			.memoryStrategy(AgentCoreLongTermMemoryStrategyType.SEMANTIC)
			.handler(handler)
			.build();
	}

	@Bean
	@ConditionalOnMissingBean(name = "userPreferenceAdvisor")
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.UserPreference.CONFIG_PREFIX,
			name = "strategy-id")
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.CONFIG_PREFIX, name = "auto-discovery",
			havingValue = "false", matchIfMissing = true)
	AgentCoreLongTermMemoryAdvisor userPreferenceAdvisor(AgentCoreLongTermMemoryRetriever retriever,
			AgentCoreLongTermMemoryProperties config, ValidatedPatterns patterns) {
		var c = config.userPreference();
		var handler = UserPreferenceMemoryStrategyHandler.builder()
			.strategyId(c.strategyId())
			.namespacePattern(patterns.namespacePattern(c.strategyId(), c.resolveNamespacePattern()))
			.contextLabel(AgentCoreLongTermMemoryStrategyType.USER_PREFERENCE.contextLabel())
			.build();
		return AgentCoreLongTermMemoryAdvisor.builder(retriever)
			.memoryStrategy(AgentCoreLongTermMemoryStrategyType.USER_PREFERENCE)
			.handler(handler)
			.build();
	}

	@Bean
	@ConditionalOnMissingBean(name = "summaryAdvisor")
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.Summary.CONFIG_PREFIX, name = "strategy-id")
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.CONFIG_PREFIX, name = "auto-discovery",
			havingValue = "false", matchIfMissing = true)
	AgentCoreLongTermMemoryAdvisor summaryAdvisor(AgentCoreLongTermMemoryRetriever retriever,
			AgentCoreLongTermMemoryProperties config, ValidatedPatterns patterns) {
		var c = config.summary();
		var handler = SummaryMemoryStrategyHandler.builder()
			.strategyId(c.strategyId())
			.namespacePattern(patterns.namespacePattern(c.strategyId(), c.resolveNamespacePattern()))
			.topK(c.topK())
			.contextLabel(AgentCoreLongTermMemoryStrategyType.SUMMARY.contextLabel())
			.build();
		return AgentCoreLongTermMemoryAdvisor.builder(retriever)
			.memoryStrategy(AgentCoreLongTermMemoryStrategyType.SUMMARY)
			.handler(handler)
			.build();
	}

	@Bean
	@ConditionalOnMissingBean(name = "episodicAdvisor")
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.Episodic.CONFIG_PREFIX, name = "strategy-id")
	@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.CONFIG_PREFIX, name = "auto-discovery",
			havingValue = "false", matchIfMissing = true)
	AgentCoreLongTermMemoryAdvisor episodicAdvisor(AgentCoreLongTermMemoryRetriever retriever,
			AgentCoreLongTermMemoryProperties config, ValidatedPatterns patterns) {
		var c = config.episodic();
		String episodesPattern = patterns.namespacePattern(c.strategyId(), c.resolveNamespacePattern());
		var handlerBuilder = EpisodicMemoryStrategyHandler.builder()
			.strategyId(c.strategyId())
			.episodesTopK(c.episodesTopK())
			.reflectionsTopK(c.reflectionsTopK());

		// Prefer the modern namespace-based path. Fall back to the deprecated
		// separate-strategy path only when no namespace override is set.
		String reflectionsPattern = c.resolveReflectionsNamespacePattern();
		if (reflectionsPattern != null) {
			handlerBuilder
				.reflectionsNamespacePattern(patterns.reflectionNamespacePattern(c.strategyId(), reflectionsPattern));
		}
		else if (c.reflectionsStrategyId() != null && !c.reflectionsStrategyId().isEmpty()) {
			handlerBuilder.reflectionsStrategyId(c.reflectionsStrategyId());
			// The legacy strategy is read with the episodes pattern too. If its namespace
			// differs in the trailing slash, only the form without one matches both.
			if (!episodesPattern.equals(patterns.namespacePattern(c.reflectionsStrategyId(), episodesPattern))) {
				episodesPattern = AgentCoreLongTermMemoryNamespaceValidator.stripTrailingSlashes(episodesPattern);
			}
		}

		return AgentCoreLongTermMemoryAdvisor.builder(retriever)
			.memoryStrategy(AgentCoreLongTermMemoryStrategyType.EPISODIC)
			.handler(handlerBuilder.namespacePattern(episodesPattern).build())
			.build();
	}

	// ==================== Helper Methods ====================

	/**
	 * Collects the expected namespace patterns for each explicitly configured strategy,
	 * keyed by strategy id. Multiple namespaces per strategy are possible — e.g. episodic
	 * strategies with reflections live under the same id but two namespaces. Used by the
	 * startup namespace validator/registrar.
	 * @param config the long-term memory configuration
	 * @return map of strategy id to expected namespace patterns
	 */
	private Map<String, List<String>> collectNamespacesByStrategy(AgentCoreLongTermMemoryProperties config) {
		Map<String, List<String>> namespacesByStrategy = new HashMap<>();
		if (config.semantic() != null && config.semantic().strategyId() != null) {
			namespacesByStrategy.put(config.semantic().strategyId(),
					List.of(config.semantic().resolveNamespacePattern()));
		}
		if (config.userPreference() != null && config.userPreference().strategyId() != null) {
			namespacesByStrategy.put(config.userPreference().strategyId(),
					List.of(config.userPreference().resolveNamespacePattern()));
		}
		if (config.summary() != null && config.summary().strategyId() != null) {
			namespacesByStrategy.put(config.summary().strategyId(),
					List.of(config.summary().resolveNamespacePattern()));
		}
		if (config.episodic() != null && config.episodic().strategyId() != null) {
			var episodic = config.episodic();
			namespacesByStrategy.put(episodic.strategyId(), List.of(episodic.resolveNamespacePattern()));

			// Modern path: reflections live under the same strategy, in its reflection
			// configuration; validated separately
			// (collectReflectionNamespacesByStrategy).
			String reflectionsPattern = episodic.resolveReflectionsNamespacePattern();

			// Legacy path: reflections in a separate strategy, same namespace. Kept
			// working for one release to ease migration. Will be removed.
			if (reflectionsPattern == null && episodic.reflectionsStrategyId() != null
					&& !episodic.reflectionsStrategyId().isEmpty()) {
				namespacesByStrategy.put(episodic.reflectionsStrategyId(), List.of(episodic.resolveNamespacePattern()));
			}
		}
		return namespacesByStrategy;
	}

	// The type each explicitly configured strategy ID is configured as. The namespace
	// maps are keyed by ID, so one ID under two groups would leave one group's pattern
	// unvalidated; it fails here instead.
	private static Map<String, AgentCoreLongTermMemoryStrategyType> collectTypesByStrategy(
			AgentCoreLongTermMemoryProperties config) {
		Map<String, AgentCoreLongTermMemoryStrategyType> typesByStrategy = new HashMap<>();
		for (AgentCoreLongTermMemoryStrategyType type : List.of(AgentCoreLongTermMemoryStrategyType.SEMANTIC,
				AgentCoreLongTermMemoryStrategyType.USER_PREFERENCE, AgentCoreLongTermMemoryStrategyType.SUMMARY,
				AgentCoreLongTermMemoryStrategyType.EPISODIC)) {
			AgentCoreLongTermMemoryStrategy strategy = config.byKind(type);
			String strategyId = (strategy != null) ? strategy.strategyId() : null;
			if (strategyId == null) {
				continue;
			}
			AgentCoreLongTermMemoryStrategyType previous = typesByStrategy.putIfAbsent(strategyId, type);
			if (previous != null) {
				throw new AgentCoreMemoryException.ConfigurationException(String.format(
						"Strategy '%s' is configured as both %s.strategy-id and %s.strategy-id. A strategy has one "
								+ "type, so configure its ID under one of them only.",
						strategyId, AgentCoreLongTermMemoryNamespaceValidator.configPrefix(previous),
						AgentCoreLongTermMemoryNamespaceValidator.configPrefix(type)));
			}
		}
		return typesByStrategy;
	}

	private Map<String, String> collectReflectionNamespacesByStrategy(AgentCoreLongTermMemoryProperties config) {
		if (config.episodic() == null || config.episodic().strategyId() == null) {
			return Map.of();
		}
		String reflectionsPattern = config.episodic().resolveReflectionsNamespacePattern();
		return (reflectionsPattern != null) ? Map.of(config.episodic().strategyId(), reflectionsPattern) : Map.of();
	}

	/**
	 * Fires when either auto-discovery is on, or at least one explicit strategy id is
	 * set. Inner classes look unused but are discovered reflectively by
	 * {@link AnyNestedCondition} through their {@code @ConditionalOnProperty}
	 * annotations.
	 */
	@SuppressWarnings("unused")
	static class AnyStrategyConfiguredCondition extends AnyNestedCondition {

		AnyStrategyConfiguredCondition() {
			super(ConfigurationPhase.REGISTER_BEAN);
		}

		@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.CONFIG_PREFIX, name = "auto-discovery",
				havingValue = "true")
		static class AutoDiscoveryCondition {

		}

		@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.Semantic.CONFIG_PREFIX, name = "strategy-id")
		static class SemanticCondition {

		}

		@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.UserPreference.CONFIG_PREFIX,
				name = "strategy-id")
		static class UserPreferenceCondition {

		}

		@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.Summary.CONFIG_PREFIX, name = "strategy-id")
		static class SummaryCondition {

		}

		@ConditionalOnProperty(prefix = AgentCoreLongTermMemoryProperties.Episodic.CONFIG_PREFIX, name = "strategy-id")
		static class EpisodicCondition {

		}

	}

}
