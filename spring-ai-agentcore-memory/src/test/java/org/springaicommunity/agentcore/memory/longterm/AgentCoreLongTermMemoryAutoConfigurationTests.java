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

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springaicommunity.agentcore.memory.AgentCoreMemoryException;
import org.springaicommunity.agentcore.memory.session.AgentCoreSessionMemory;
import org.springaicommunity.agentcore.memory.session.AgentCoreSessionMissingDepDiagnostics;
import org.springaicommunity.agentcore.memory.session.AgentCoreSessionRepository;
import org.springaicommunity.agentcore.memory.session.AgentCoreSessionRepositoryAutoConfiguration;
import org.springaicommunity.agentcore.memory.shortterm.AgentCoreShortTermMemoryRepositoryAutoConfiguration;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.model.RetrieveMemoryRecordsRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.RetrieveMemoryRecordsResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetMemoryRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetMemoryResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.Memory;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.MemoryStrategy;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.MemoryStrategyType;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.OverrideType;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.StrategyConfiguration;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

/**
 * Unit tests for {@link AgentCoreLongTermMemoryAutoConfiguration}.
 *
 * @author Yuriy Bezsonov
 */
@DisplayName("AgentCore Long-Term Memory Auto-Configuration Tests")
class AgentCoreLongTermMemoryAutoConfigurationTests {

	private static final String MEMORY_ID_PROP = "agentcore.memory.memory-id=test-memory";

	private static final String CHAT_MEMORY_PROP = "agentcore.memory.chat-memory.enabled=true";

	private static final String SEMANTIC_STRATEGY_PROP = "agentcore.memory.long-term.semantic.strategy-id=semantic-123";

	private static final String ADVISOR_PREFIX = "AgentCoreLongTermMemoryAdvisor-";

	private static final String ADVISOR_SEMANTIC = ADVISOR_PREFIX + "SEMANTIC";

	private static final String ADVISOR_USER_PREFERENCE = ADVISOR_PREFIX + "USER_PREFERENCE";

	private static final String ADVISOR_SUMMARY = ADVISOR_PREFIX + "SUMMARY";

	private static final String ADVISOR_EPISODIC = ADVISOR_PREFIX + "EPISODIC";

	private static final String SESSION_NAMESPACE = "/strategies/{memoryStrategyId}/actors/{actorId}/sessions/{sessionId}";

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(AgentCoreShortTermMemoryRepositoryAutoConfiguration.class,
				AgentCoreLongTermMemoryAutoConfiguration.class));

	@Test
	@DisabledIfEnvironmentVariable(named = "AGENTCORE_MEMORY_LONG_TERM_SEMANTIC_STRATEGY_ID", matches = ".+",
			disabledReason = "Env var AGENTCORE_MEMORY_LONG_TERM_SEMANTIC_STRATEGY_ID is set")
	@DisplayName("Should not create LTM beans when no strategy IDs configured")
	void shouldNotCreateLtmBeansWhenNoStrategyIds() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP)
			.run((context) -> {
				assertThat(context).doesNotHaveBean(AgentCoreLongTermMemoryRetriever.class);
				assertThat(context).doesNotHaveBean(AgentCoreLongTermMemoryAdvisor.class);
			});
	}

	@Test
	@DisplayName("Should create semantic advisor when strategy ID configured")
	void shouldCreateSemanticAdvisor() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP)
			.run((context) -> {
				assertThat(context).hasSingleBean(AgentCoreLongTermMemoryRetriever.class);
				assertThat(context).hasBean("semanticAdvisor");
				AgentCoreLongTermMemoryAdvisor advisor = context.getBean("semanticAdvisor",
						AgentCoreLongTermMemoryAdvisor.class);
				assertThat(advisor).isNotNull();
				assertThat(advisor.getName()).isEqualTo(ADVISOR_SEMANTIC);
			});
	}

	@Test
	@DisplayName("Should create user preference advisor when strategy ID configured")
	void shouldCreateUserPreferenceAdvisor() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP,
					"agentcore.memory.long-term.user-preference.strategy-id=prefs-456")
			.run((context) -> {
				assertThat(context).hasBean("userPreferenceAdvisor");
				AgentCoreLongTermMemoryAdvisor advisor = context.getBean("userPreferenceAdvisor",
						AgentCoreLongTermMemoryAdvisor.class);
				assertThat(advisor).isNotNull();
				assertThat(advisor.getName()).isEqualTo(ADVISOR_USER_PREFERENCE);
			});
	}

	@Test
	@DisplayName("Should create summary advisor when strategy ID configured")
	void shouldCreateSummaryAdvisor() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP,
					"agentcore.memory.long-term.summary.strategy-id=summary-789")
			.run((context) -> {
				assertThat(context).hasBean("summaryAdvisor");
				AgentCoreLongTermMemoryAdvisor advisor = context.getBean("summaryAdvisor",
						AgentCoreLongTermMemoryAdvisor.class);
				assertThat(advisor).isNotNull();
				assertThat(advisor.getName()).isEqualTo(ADVISOR_SUMMARY);
			});
	}

	@Test
	@DisplayName("Should create episodic advisor when strategy ID configured")
	void shouldCreateEpisodicAdvisor() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP,
					"agentcore.memory.long-term.episodic.strategy-id=episodic-abc")
			.run((context) -> {
				assertThat(context).hasBean("episodicAdvisor");
				AgentCoreLongTermMemoryAdvisor advisor = context.getBean("episodicAdvisor",
						AgentCoreLongTermMemoryAdvisor.class);
				assertThat(advisor).isNotNull();
				assertThat(advisor.getName()).isEqualTo(ADVISOR_EPISODIC);
			});
	}

	@Test
	@DisplayName("Should create all 4 advisors when all strategy IDs configured")
	void shouldCreateAllAdvisorsWhenAllConfigured() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP,
					"agentcore.memory.long-term.user-preference.strategy-id=prefs-456",
					"agentcore.memory.long-term.summary.strategy-id=summary-789",
					"agentcore.memory.long-term.episodic.strategy-id=episodic-abc")
			.run((context) -> {
				assertThat(context).hasSingleBean(AgentCoreLongTermMemoryRetriever.class);
				assertThat(context).hasBean("semanticAdvisor");
				assertThat(context).hasBean("userPreferenceAdvisor");
				assertThat(context).hasBean("summaryAdvisor");
				assertThat(context).hasBean("episodicAdvisor");

				// Verify all are AgentCoreLongTermMemoryAdvisor instances
				Map<String, AgentCoreLongTermMemoryAdvisor> advisors = context
					.getBeansOfType(AgentCoreLongTermMemoryAdvisor.class);
				assertThat(advisors).hasSize(4);
			});
	}

	@Test
	@DisplayName("Should use custom topK values")
	void shouldUseCustomTopKValues() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP, "agentcore.memory.long-term.semantic.top-k=10",
					"agentcore.memory.long-term.episodic.strategy-id=episodic-abc",
					"agentcore.memory.long-term.episodic.episodes-top-k=5",
					"agentcore.memory.long-term.episodic.reflections-top-k=3")
			.run((context) -> {
				var config = context.getBean(AgentCoreLongTermMemoryProperties.class);
				assertThat(config.semantic().topK()).isEqualTo(10);
				assertThat(config.episodic().episodesTopK()).isEqualTo(5);
				assertThat(config.episodic().reflectionsTopK()).isEqualTo(3);
			});
	}

	@Test
	@DisplayName("Should bind the strategy namespace property")
	void shouldBindStrategyNamespaceProperty() {
		// The memory's semantic strategy is session-scoped
		// (SessionScopedSemanticConfiguration)
		this.contextRunner.withUserConfiguration(SessionScopedSemanticConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP,
					"agentcore.memory.long-term.semantic.namespace=SESSION")
			.run((context) -> {
				var config = context.getBean(AgentCoreLongTermMemoryProperties.class);
				assertThat(config.semantic().namespace()).isEqualTo(AgentCoreLongTermMemoryNamespace.SESSION);
				assertThat(config.semantic().resolveNamespacePattern()).isEqualTo(SESSION_NAMESPACE);
			});
	}

	@Test
	@DisplayName("Should send retrieval requests in the matched memory namespace's form")
	void shouldSendRequestsInTheMemoryNamespaceForm() {
		// The memory's template ends with '/'; the configured ACTOR pattern does not
		this.contextRunner.withUserConfiguration(TrailingSlashSemanticConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP)
			.run((context) -> {
				BedrockAgentCoreClient client = context.getBean(BedrockAgentCoreClient.class);
				given(client.retrieveMemoryRecords(any(RetrieveMemoryRecordsRequest.class)))
					.willReturn(RetrieveMemoryRecordsResponse.builder().build());

				context.getBean("semanticAdvisor", AgentCoreLongTermMemoryAdvisor.class)
					.adviseCall(userRequest("alice"), mock(CallAdvisorChain.class));

				ArgumentCaptor<RetrieveMemoryRecordsRequest> captor = ArgumentCaptor
					.forClass(RetrieveMemoryRecordsRequest.class);
				then(client).should().retrieveMemoryRecords(captor.capture());
				assertThat(captor.getValue().namespace()).isEqualTo("/strategies/semantic-123/actors/alice/");
			});
	}

	@Test
	@DisplayName("Should drop the trailing slash of an episodes pattern the legacy reflections strategy lacks")
	void shouldDropTrailingSlashThatTheLegacyReflectionsStrategyLacks() {
		// The episodes pattern also reads the legacy reflections strategy, whose
		// namespace has no trailing slash
		this.contextRunner.withUserConfiguration(LegacyReflectionsConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.episodic.strategy-id=episodic-abc",
					"agentcore.memory.long-term.episodic.reflections-strategy-id=legacy-refl")
			.run((context) -> {
				BedrockAgentCoreClient client = context.getBean(BedrockAgentCoreClient.class);
				given(client.retrieveMemoryRecords(any(RetrieveMemoryRecordsRequest.class)))
					.willReturn(RetrieveMemoryRecordsResponse.builder().build());

				context.getBean("episodicAdvisor", AgentCoreLongTermMemoryAdvisor.class)
					.adviseCall(userRequest("alice"), mock(CallAdvisorChain.class));

				ArgumentCaptor<RetrieveMemoryRecordsRequest> captor = ArgumentCaptor
					.forClass(RetrieveMemoryRecordsRequest.class);
				then(client).should(times(2)).retrieveMemoryRecords(captor.capture());
				assertThat(captor.getAllValues()).extracting(RetrieveMemoryRecordsRequest::namespace)
					.containsExactlyInAnyOrder("/strategies/episodic-abc/actors/alice",
							"/strategies/legacy-refl/actors/alice");
			});
	}

	@Test
	@DisplayName("Should use custom namespace pattern when configured")
	void shouldUseCustomNamespacePattern() {
		String customPattern = "/custom/{memoryStrategyId}/users/{actorId}";
		this.contextRunner.withUserConfiguration(CustomNamespaceConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP,
					"agentcore.memory.long-term.semantic.namespace-pattern=" + customPattern)
			.run((context) -> {
				// Verify property binding
				var config = context.getBean(AgentCoreLongTermMemoryProperties.class);
				assertThat(config.semantic().namespacePattern()).isEqualTo(customPattern);
				assertThat(config.semantic().resolveNamespacePattern()).isEqualTo(customPattern);
				// Verify validation passed and beans created
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(AgentCoreLongTermMemoryRetriever.class);
				assertThat(context).hasBean("semanticAdvisor");
			});
	}

	@Test
	@DisplayName("Should use default namespace pattern when not configured")
	void shouldUseDefaultNamespacePatternWhenNotConfigured() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP)
			.run((context) -> {
				var config = context.getBean(AgentCoreLongTermMemoryProperties.class);
				assertThat(config.semantic().namespacePattern()).isNull();
				assertThat(config.semantic().resolveNamespacePattern())
					.isEqualTo(AgentCoreLongTermMemoryNamespace.ACTOR.getPattern());
			});
	}

	@Test
	@DisplayName("Should fail startup when one strategy ID is configured under two groups")
	void shouldFailWhenOneStrategyIdIsConfiguredUnderTwoGroups() {
		// Both groups map to one ID, so one of the two patterns was never validated
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.semantic.strategy-id=summary-789",
					"agentcore.memory.long-term.summary.strategy-id=summary-789")
			.run((context) -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure())
					.hasRootCauseInstanceOf(AgentCoreMemoryException.ConfigurationException.class);
				assertThat(context.getStartupFailure().getMessage())
					.contains("configured as both agentcore.memory.long-term.semantic.strategy-id and "
							+ "agentcore.memory.long-term.summary.strategy-id");
			});
	}

	@Test
	@DisplayName("Should fail startup when a strategy ID is configured under the wrong group")
	void shouldFailWhenStrategyIdIsConfiguredUnderTheWrongGroup() {
		this.contextRunner.withUserConfiguration(TypedSummaryConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.semantic.strategy-id=summary-456")
			.run((context) -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure().getMessage()).contains(
						"Strategy 'summary-456' is a SUMMARIZATION strategy",
						"configured as agentcore.memory.long-term.semantic.strategy-id",
						"Configure it as agentcore.memory.long-term.summary.strategy-id instead");
			});
	}

	@Test
	@DisplayName("Should fail startup when custom namespace in config but default in AWS")
	void shouldFailStartupWhenNamespaceMismatch() {
		String customPattern = "custom-namespace/strategies/{memoryStrategyId}/actors/{actorId}";
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP,
					"agentcore.memory.long-term.semantic.namespace-pattern=" + customPattern)
			.run((context) -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure())
					.hasRootCauseInstanceOf(AgentCoreMemoryException.ConfigurationException.class);
				assertThat(context.getStartupFailure().getMessage()).contains("Namespace mismatch");
			});
	}

	@Test
	@DisplayName("Should collect all advisors via List injection")
	void shouldCollectAllAdvisorsViaListInjection() {
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP,
					"agentcore.memory.long-term.user-preference.strategy-id=prefs-456",
					"agentcore.memory.long-term.summary.strategy-id=summary-789",
					"agentcore.memory.long-term.episodic.strategy-id=episodic-abc")
			.run((context) -> {
				// This is how the real app injects advisors
				Collection<AgentCoreLongTermMemoryAdvisor> advisors = context
					.getBeansOfType(AgentCoreLongTermMemoryAdvisor.class)
					.values();
				assertThat(advisors).hasSize(4);
				assertThat(advisors).extracting(AgentCoreLongTermMemoryAdvisor::getName)
					.containsExactlyInAnyOrder(ADVISOR_SEMANTIC, ADVISOR_USER_PREFERENCE, ADVISOR_SUMMARY,
							ADVISOR_EPISODIC);
			});
	}

	// ==================== Autodiscovery Tests ====================

	@Test
	@DisplayName("Autodiscovery: Should create advisors from discovered strategies")
	void autodiscoveryShouldCreateAdvisorsFromDiscoveredStrategies() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true")
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(AgentCoreLongTermMemoryRetriever.class);

				// Autodiscovery returns a List bean, not individual beans
				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);
				assertThat(advisors).hasSize(3); // SEMANTIC, SUMMARY, USER_PREFERENCE (no
													// CUSTOM)

				assertThat(advisors).extracting(AgentCoreLongTermMemoryAdvisor::getName)
					.containsExactlyInAnyOrder(ADVISOR_SEMANTIC, ADVISOR_SUMMARY, ADVISOR_USER_PREFERENCE);
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should use explicit config to override discovered values")
	void autodiscoveryShouldUseExplicitConfigOverrides() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true",
					"agentcore.memory.long-term.semantic.top-k=10", // Override topK
					"agentcore.memory.long-term.summary.top-k=5")
			.run((context) -> {
				assertThat(context).hasNotFailed();

				var config = context.getBean(AgentCoreLongTermMemoryProperties.class);
				assertThat(config.semantic().topK()).isEqualTo(10);
				assertThat(config.summary().topK()).isEqualTo(5);
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should NOT create duplicate advisors when explicit config also present")
	void autodiscoveryShouldNotCreateDuplicateAdvisors() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true",
					// Explicit config
					"agentcore.memory.long-term.semantic.strategy-id=semantic-override",
					"agentcore.memory.long-term.semantic.top-k=15")
			.run((context) -> {
				assertThat(context).hasNotFailed();

				// Autodiscovery list should have 3 advisors
				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> autodiscovered = context.getBean("autoDiscoveredAdvisors",
						List.class);
				assertThat(autodiscovered).hasSize(3);

				// Individual beans should NOT be created (auto-discovery=true disables
				// them)
				assertThat(context).doesNotHaveBean("semanticAdvisor");
				assertThat(context).doesNotHaveBean("summaryAdvisor");
				assertThat(context).doesNotHaveBean("userPreferenceAdvisor");
				assertThat(context).doesNotHaveBean("episodicAdvisor");
			});
	}

	@Test
	@DisplayName("Autodiscovery + Explicit: Should use explicit strategy-id over discovered one")
	void autodiscoveryWithExplicitStrategyShouldUseExplicitStrategyId() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true",
					"agentcore.memory.long-term.semantic.strategy-id=my-explicit-semantic-id",
					"agentcore.memory.long-term.semantic.top-k=20")
			.run((context) -> {
				assertThat(context).hasNotFailed();

				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);

				// Find the semantic advisor
				AgentCoreLongTermMemoryAdvisor semanticAdvisor = advisors.stream()
					.filter((a) -> a.getName().contains("SEMANTIC"))
					.findFirst()
					.orElseThrow();

				// Verify explicit strategy-id is used (not discovered one)
				// The advisor name doesn't contain strategy-id, but we can verify config
				// was applied
				var config = context.getBean(AgentCoreLongTermMemoryProperties.class);
				assertThat(config.semantic().strategyId()).isEqualTo("my-explicit-semantic-id");
				assertThat(config.semantic().topK()).isEqualTo(20);
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should return empty list when no strategies found")
	void autodiscoveryShouldReturnEmptyWhenNoStrategies() {
		this.contextRunner.withUserConfiguration(EmptyDiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true")
			.run((context) -> {
				assertThat(context).hasNotFailed();

				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);
				assertThat(advisors).isEmpty();
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should skip CUSTOM strategy without an override type")
	void autodiscoveryShouldSkipCustomStrategyType() {
		this.contextRunner.withUserConfiguration(AutodiscoveryWithCustomMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true")
			.run((context) -> {
				assertThat(context).hasNotFailed();

				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);
				// Only SEMANTIC should be created, CUSTOM should be skipped
				assertThat(advisors).hasSize(1);
				assertThat(advisors.get(0).getName()).isEqualTo(ADVISOR_SEMANTIC);
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should create advisors for CUSTOM strategies by their override type")
	void autodiscoveryShouldCreateAdvisorsForCustomOverrides() {
		this.contextRunner.withUserConfiguration(AutodiscoveryWithCustomOverridesMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true")
			.run((context) -> {
				assertThat(context).hasNotFailed();

				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);
				// The self-managed strategy has no built-in retrieval and is skipped
				assertThat(advisors).extracting(AgentCoreLongTermMemoryAdvisor::getName)
					.containsExactly(ADVISOR_SUMMARY, ADVISOR_EPISODIC);
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should use first namespace when multiple exist")
	void autodiscoveryShouldUseFirstNamespace() {
		this.contextRunner.withUserConfiguration(MultipleNamespacesMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true")
			.run((context) -> {
				assertThat(context).hasNotFailed();

				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);
				assertThat(advisors).hasSize(1);
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should throw error when explicit namespace doesn't match discovered namespaces")
	void autodiscoveryShouldThrowErrorForMismatchedNamespace() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true",
					// Matches discovered semantic
					"agentcore.memory.long-term.semantic.strategy-id=discovered-semantic",
					// Doesn't match
					"agentcore.memory.long-term.semantic.namespace-pattern=/wrong/namespace/pattern")
			.run((context) -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure())
					.hasRootCauseInstanceOf(AgentCoreMemoryException.ConfigurationException.class);
				assertThat(context.getStartupFailure().getMessage())
					.contains("does not match any discovered namespace");
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should ignore explicit config when strategy-id doesn't match")
	void autodiscoveryShouldIgnoreExplicitConfigWhenStrategyIdDoesNotMatch() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true",
					// Doesn't match
					"agentcore.memory.long-term.semantic.strategy-id=non-matching-id",
					"agentcore.memory.long-term.semantic.top-k=99")
			.run((context) -> {
				assertThat(context).hasNotFailed();

				// Config should be ignored, default topK=3 should be used
				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);
				assertThat(advisors).hasSize(3);
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should auto-register namespace when auto-register enabled")
	void autodiscoveryShouldAutoRegisterNamespaceWhenEnabled() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true",
					"agentcore.memory.long-term.namespace.auto-register=true",
					"agentcore.memory.long-term.semantic.strategy-id=discovered-semantic",
					"agentcore.memory.long-term.semantic.namespace-pattern=/new/namespace/{actorId}")
			.run((context) -> {
				// Should not fail - namespace should be auto-registered
				assertThat(context).hasNotFailed();

				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);
				assertThat(advisors).hasSize(3);
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should bind namespace.allow-shared")
	void autodiscoveryShouldBindAllowShared() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true",
					"agentcore.memory.long-term.namespace.allow-shared=true")
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context.getBean(AgentCoreLongTermMemoryProperties.class).namespace().allowShared()).isTrue();
			});
	}

	@Test
	@DisplayName("Autodiscovery: Should use explicit namespace when it matches discovered namespace")
	void autodiscoveryShouldUseExplicitNamespaceWhenMatching() {
		this.contextRunner.withUserConfiguration(AutodiscoveryMockConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, "agentcore.memory.long-term.auto-discovery=true",
					"agentcore.memory.long-term.semantic.strategy-id=discovered-semantic",
					"agentcore.memory.long-term.semantic.namespace-pattern="
							+ "/strategies/{memoryStrategyId}/actors/{actorId}")
			.run((context) -> {
				// Should succeed - namespace matches discovered namespace
				assertThat(context).hasNotFailed();

				@SuppressWarnings("unchecked")
				List<AgentCoreLongTermMemoryAdvisor> advisors = context.getBean("autoDiscoveredAdvisors", List.class);
				assertThat(advisors).hasSize(3);
			});
	}

	@Test
	@DisplayName("Short-term memory advisor is ordered outside the tool loop")
	void shortTermMemoryAdvisorIsOrderedOutsideTheToolLoop() {
		// The ChatClient registers its ToolCallingAdvisor at HIGHEST_PRECEDENCE + 300;
		// MessageChatMemoryAdvisorToolLoopTests shows why the STM advisor must run first.
		this.contextRunner.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP, CHAT_MEMORY_PROP)
			.run((context) -> assertThat(context.getBean(AgentCoreMemory.class).shortTermMemoryAdvisor.getOrder())
				.isLessThan(Ordered.HIGHEST_PRECEDENCE + 300));
	}

	// ==================== Coexistence with Session API auto-config ====================

	@Test
	@DisplayName("Legacy ChatMemory beans and Session API beans coexist when ChatMemory is enabled")
	void legacyBeansCoexistWithSessionEnabled() {
		new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(AgentCoreShortTermMemoryRepositoryAutoConfiguration.class,
					AgentCoreLongTermMemoryAutoConfiguration.class, AgentCoreSessionRepositoryAutoConfiguration.class,
					AgentCoreSessionMissingDepDiagnostics.class))
			.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP, CHAT_MEMORY_PROP)
			.run((context) -> {
				assertThat(context).hasSingleBean(AgentCoreSessionMemory.class);
				assertThat(context).hasSingleBean(ChatMemoryRepository.class);
				assertThat(context).hasSingleBean(ChatMemory.class);
				assertThat(context).hasSingleBean(AgentCoreMemory.class);
				assertThat(context.getBean(AgentCoreMemory.class).shortTermMemoryAdvisor)
					.isInstanceOf(MessageChatMemoryAdvisor.class);
			});
	}

	@Test
	@DisplayName("Only the Session API stack is created by default")
	void onlySessionStackByDefault() {
		new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(AgentCoreShortTermMemoryRepositoryAutoConfiguration.class,
					AgentCoreLongTermMemoryAutoConfiguration.class, AgentCoreSessionRepositoryAutoConfiguration.class,
					AgentCoreSessionMissingDepDiagnostics.class))
			.withUserConfiguration(MockClientConfiguration.class)
			.withPropertyValues(MEMORY_ID_PROP, SEMANTIC_STRATEGY_PROP)
			.run((context) -> {
				assertThat(context).hasSingleBean(AgentCoreSessionRepository.class);
				assertThat(context).hasSingleBean(DefaultSessionService.class);
				assertThat(context).hasSingleBean(SessionMemoryAdvisor.class);
				assertThat(context.getBean(AgentCoreSessionMemory.class).longTermMemoryAdvisors).hasSize(1);
				assertThat(context).doesNotHaveBean(ChatMemoryRepository.class);
				assertThat(context).doesNotHaveBean(ChatMemory.class);
				assertThat(context).doesNotHaveBean(AgentCoreMemory.class);
			});
	}

	private static ChatClientRequest userRequest(String conversationId) {
		return ChatClientRequest.builder()
			.prompt(new Prompt(List.of(new UserMessage("q"))))
			.context(Map.of(ChatMemory.CONVERSATION_ID, conversationId))
			.build();
	}

	@Configuration
	static class MockClientConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			// Mock GetMemory response with all strategies having correct namespace format
			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(
							MemoryStrategy.builder()
								.strategyId("semantic-123")
								.namespaces(List.of(AgentCoreLongTermMemoryNamespace.ACTOR.getPattern()))
								.build(),
							MemoryStrategy.builder()
								.strategyId("prefs-456")
								.namespaces(List.of(AgentCoreLongTermMemoryNamespace.ACTOR.getPattern()))
								.build(),
							MemoryStrategy.builder()
								.strategyId("summary-789")
								.namespaces(List.of(AgentCoreLongTermMemoryNamespace.SESSION.getPattern()))
								.build(),
							MemoryStrategy.builder()
								.strategyId("episodic-abc")
								.namespaces(List.of(AgentCoreLongTermMemoryNamespace.ACTOR.getPattern()))
								.build()))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class CustomNamespaceConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			// Mock GetMemory response with custom namespace pattern
			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(MemoryStrategy.builder()
						.strategyId("semantic-123")
						.namespaces(List.of("/custom/{memoryStrategyId}/users/{actorId}"))
						.build()))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class SessionScopedSemanticConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(MemoryStrategy.builder()
						.strategyId("semantic-123")
						.namespaces(List.of(SESSION_NAMESPACE))
						.build()))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class AutodiscoveryMockConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(
							MemoryStrategy.builder()
								.strategyId("discovered-semantic")
								.type(MemoryStrategyType.SEMANTIC)
								.namespaces(List.of("/strategies/{memoryStrategyId}/actors/{actorId}"))
								.build(),
							MemoryStrategy.builder()
								.strategyId("discovered-summary")
								.type(MemoryStrategyType.SUMMARIZATION)
								.namespaces(List.of(SESSION_NAMESPACE))
								.build(),
							MemoryStrategy.builder()
								.strategyId("discovered-prefs")
								.type(MemoryStrategyType.USER_PREFERENCE)
								.namespaces(List.of("/strategies/{memoryStrategyId}/actors/{actorId}"))
								.build()))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class EmptyDiscoveryMockConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder().strategies(List.of()).build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class AutodiscoveryWithCustomMockConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(
							MemoryStrategy.builder()
								.strategyId("semantic-strategy")
								.type(MemoryStrategyType.SEMANTIC)
								.namespaces(List.of("/strategies/{memoryStrategyId}/actors/{actorId}"))
								.build(),
							MemoryStrategy.builder()
								.strategyId("custom-strategy")
								.type(MemoryStrategyType.CUSTOM) // Should be skipped
								.namespaces(List.of("/custom/namespace"))
								.build()))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class AutodiscoveryWithCustomOverridesMockConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(customStrategy("custom-summary", OverrideType.SUMMARY_OVERRIDE),
							customStrategy("custom-episodic", OverrideType.EPISODIC_OVERRIDE),
							customStrategy("self-managed", OverrideType.SELF_MANAGED)))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

		private static MemoryStrategy customStrategy(String strategyId, OverrideType override) {
			return MemoryStrategy.builder()
				.strategyId(strategyId)
				.type(MemoryStrategyType.CUSTOM)
				.namespaces(List.of("/strategies/{memoryStrategyId}/actors/{actorId}/sessions/{sessionId}"))
				.configuration(StrategyConfiguration.builder().type(override).build())
				.build();
		}

	}

	@Configuration
	static class MultipleNamespacesMockConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(MemoryStrategy.builder()
						.strategyId("multi-ns-strategy")
						.type(MemoryStrategyType.SEMANTIC)
						// First one used
						.namespaces(List.of("/strategies/{memoryStrategyId}/actors/{actorId}", SESSION_NAMESPACE))
						.build()))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class TypedSummaryConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(MemoryStrategy.builder()
						.strategyId("summary-456")
						.type(MemoryStrategyType.SUMMARIZATION)
						.namespaces(List.of(SESSION_NAMESPACE))
						.build()))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class LegacyReflectionsConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			String actor = AgentCoreLongTermMemoryNamespace.ACTOR.getPattern();
			MemoryStrategy episodic = MemoryStrategy.builder()
				.strategyId("episodic-abc")
				.namespaces(List.of(actor + "/"))
				.build();
			MemoryStrategy legacyReflections = MemoryStrategy.builder()
				.strategyId("legacy-refl")
				.namespaces(List.of(actor))
				.build();
			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder().strategies(List.of(episodic, legacyReflections)).build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

	@Configuration
	static class TrailingSlashSemanticConfiguration {

		@Bean
		BedrockAgentCoreClient bedrockAgentCoreClient() {
			return mock(BedrockAgentCoreClient.class);
		}

		@Bean
		Supplier<BedrockAgentCoreControlClient> controlClientFactory() {
			BedrockAgentCoreControlClient controlClient = mock(BedrockAgentCoreControlClient.class);

			GetMemoryResponse response = GetMemoryResponse.builder()
				.memory(Memory.builder()
					.strategies(List.of(MemoryStrategy.builder()
						.strategyId("semantic-123")
						.namespaces(List.of(AgentCoreLongTermMemoryNamespace.ACTOR.getPattern() + "/"))
						.build()))
					.build())
				.build();

			given(controlClient.getMemory(any(GetMemoryRequest.class))).willReturn(response);
			return () -> controlClient;
		}

	}

}
