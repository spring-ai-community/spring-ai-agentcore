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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Tests for {@link AgentCoreEvaluationAutoConfiguration}.
 */
class AgentCoreEvaluationAutoConfigurationTests {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(AgentCoreEvaluationAutoConfiguration.class))
		.withBean(BedrockAgentCoreClient.class, () -> mock(BedrockAgentCoreClient.class))
		.withPropertyValues("spring.ai.agentcore.evaluations.enabled=true");

	@Test
	void executorStartsAndIsShutDownWithTheContext() {
		// The destroy method must exist on the Java 17 baseline: ExecutorService.close()
		// only arrived in Java 19, and naming a missing destroy method fails startup.
		AtomicReference<ExecutorService> executor = new AtomicReference<>();

		this.contextRunner.run((context) -> {
			assertThat(context).hasNotFailed().hasSingleBean(AgentCoreEvaluationAdvisor.class);
			executor
				.set(context.getBean(AgentCoreEvaluationAutoConfiguration.EXECUTOR_BEAN_NAME, ExecutorService.class));
			assertThat(executor.get().isShutdown()).isFalse();
		});

		assertThat(executor.get().isShutdown()).isTrue();
	}

	@Test
	void metricsAreCreatedWithTheMeterRegistryOfSpringBoot() {
		this.contextRunner
			.withConfiguration(AutoConfigurations.of(MetricsAutoConfiguration.class,
					CompositeMeterRegistryAutoConfiguration.class, SimpleMetricsExportAutoConfiguration.class))
			.run((context) -> assertThat(context).hasNotFailed()
				.hasSingleBean(MeterRegistry.class)
				.hasSingleBean(AgentCoreEvaluationMetrics.class));
	}

}
