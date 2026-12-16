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

package org.springaicommunity.agentcore.evaluations;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import io.micrometer.core.instrument.MeterRegistry;
import org.springaicommunity.agentcore.evaluations.client.AgentCoreEvaluationClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;

import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Auto-configuration for AgentCore Evaluations.
 *
 * <p>
 * Configures the evaluation client, metrics, and advisor when enabled via properties.
 *
 * @author Andrei Shakirin
 */
// A name, not a class reference: Spring also reads this annotation by reflection, and a
// class reference fails that when spring-boot-micrometer-metrics is not on the classpath
@AutoConfiguration(
		afterName = "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration")
@ConditionalOnClass(BedrockAgentCoreClient.class)
@ConditionalOnProperty(prefix = AgentCoreEvaluationProperties.CONFIG_PREFIX, name = "enabled", havingValue = "true")
@EnableConfigurationProperties(AgentCoreEvaluationProperties.class)
public class AgentCoreEvaluationAutoConfiguration {

	/**
	 * bean name for the evaluation executor service.
	 */
	public static final String EXECUTOR_BEAN_NAME = "agentCoreEvaluationExecutor";

	@Bean(destroyMethod = "close")
	@ConditionalOnMissingBean
	public BedrockAgentCoreClient bedrockAgentCoreClient(AgentCoreEvaluationProperties properties) {
		var builder = BedrockAgentCoreClient.builder();
		if (properties.region() != null && !properties.region().isEmpty()) {
			builder.region(Region.of(properties.region()));
		}
		return builder.build();
	}

	/**
	 * Default executor for asynchronous evaluations. Uses a fixed pool of daemon platform
	 * threads: evaluation work blocks on remote Bedrock calls, so the pool is sized for
	 * I/O concurrency rather than CPU cores. A platform-thread pool (instead of virtual
	 * threads) keeps the Java 17 baseline.
	 * <p>
	 * The destroy method is {@code shutdown} rather than {@code close}:
	 * {@code ExecutorService.close()} exists only from Java 19, and a named destroy
	 * method that does not exist fails startup with a
	 * {@code BeanDefinitionValidationException} on Java 17. Closing the context therefore
	 * does not wait for in-flight evaluations, which matches the destroy method Spring
	 * infers for an {@code ExecutorService}.
	 * @param properties the evaluation properties supplying the pool size
	 * @return the evaluation executor service
	 */
	@Bean(name = EXECUTOR_BEAN_NAME, destroyMethod = "shutdown")
	@ConditionalOnMissingBean(name = EXECUTOR_BEAN_NAME)
	public ExecutorService agentCoreEvaluationExecutor(AgentCoreEvaluationProperties properties) {
		return Executors.newFixedThreadPool(properties.executorPoolSize(), daemonThreadFactory());
	}

	private static ThreadFactory daemonThreadFactory() {
		AtomicInteger counter = new AtomicInteger();
		return (runnable) -> {
			Thread thread = new Thread(runnable, "agentcore-evaluation-" + counter.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		};
	}

	@Bean
	@ConditionalOnMissingBean
	public AgentCoreEvaluationClient agentCoreEvaluationClient(BedrockAgentCoreClient client) {
		return new AgentCoreEvaluationClient(client);
	}

	// The beans below have types from optional dependencies in their signatures. Nested
	// configurations keep those types out of this class, which Spring introspects
	// whenever evaluations are enabled.
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(MeterRegistry.class)
	static class MetricsConfiguration {

		@Bean
		@ConditionalOnMissingBean
		@ConditionalOnBean(MeterRegistry.class)
		@ConditionalOnProperty(prefix = AgentCoreEvaluationProperties.CONFIG_PREFIX, name = "metrics-enabled",
				havingValue = "true", matchIfMissing = true)
		AgentCoreEvaluationMetrics agentCoreEvaluationMetrics(MeterRegistry registry) {
			return new AgentCoreEvaluationMetrics(registry);
		}

	}

	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(CallAdvisor.class)
	static class AdvisorConfiguration {

		@Bean
		@ConditionalOnMissingBean
		AgentCoreEvaluationAdvisor agentCoreEvaluationAdvisor(AgentCoreEvaluationClient client,
				AgentCoreEvaluationProperties properties, Optional<AgentCoreEvaluationMetrics> metrics,
				@Qualifier(EXECUTOR_BEAN_NAME) ExecutorService executor) {
			var builder = AgentCoreEvaluationAdvisor.builder(client)
				.evaluatorIds(properties.evaluatorIds())
				.async(properties.async())
				.sampleRate(properties.sampleRate())
				.includeHistory(properties.includeHistory())
				.passThreshold(properties.passThreshold())
				.executor(executor);

			metrics.ifPresent(builder::metrics);

			return builder.build();
		}

	}

}
