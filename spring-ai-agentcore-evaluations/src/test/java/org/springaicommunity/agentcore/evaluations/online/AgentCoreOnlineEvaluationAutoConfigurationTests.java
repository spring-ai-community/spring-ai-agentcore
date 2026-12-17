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

package org.springaicommunity.agentcore.evaluations.online;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Tracer;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link AgentCoreOnlineEvaluationAutoConfiguration}.
 */
class AgentCoreOnlineEvaluationAutoConfigurationTests {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(AgentCoreOnlineEvaluationAutoConfiguration.class))
		.withBean(OpenTelemetry.class, OpenTelemetry::noop);

	@Test
	void isOffByDefault() {
		this.contextRunner.run((context) -> assertThat(context).hasNotFailed()
			.doesNotHaveBean(OnlineEvaluationObservationFilter.class)
			.doesNotHaveBean(Tracer.class));
	}

	@Test
	void registersTheFilterAndTheTracerWhenEnabled() {
		this.contextRunner.withPropertyValues("spring.ai.agentcore.evaluations.online.enabled=true")
			.run((context) -> assertThat(context).hasNotFailed()
				.hasSingleBean(OnlineEvaluationObservationFilter.class)
				.hasSingleBean(Tracer.class));
	}

	@Test
	void needsNoOpenTelemetryBeanForTheFilter() {
		new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(AgentCoreOnlineEvaluationAutoConfiguration.class))
			.withPropertyValues("spring.ai.agentcore.evaluations.online.enabled=true")
			.run((context) -> assertThat(context).hasNotFailed()
				.hasSingleBean(OnlineEvaluationObservationFilter.class)
				.doesNotHaveBean(Tracer.class));
	}

}
