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

import io.micrometer.observation.ObservationFilter;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Tracer;

import org.springframework.ai.chat.client.observation.ChatClientObservationContext;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Makes the Spring AI spans of an agent readable by AgentCore online evaluation.
 *
 * <p>
 * Online evaluation reads the agent's spans from CloudWatch and accepts only spans whose
 * instrumentation scope starts with {@code opentelemetry.instrumentation.}. This
 * configuration registers an OpenTelemetry {@link Tracer} with the scope
 * {@value #INSTRUMENTATION_SCOPE} for the Micrometer tracing bridge, and the
 * {@link OnlineEvaluationObservationFilter} that adds the prompt, the answer, and the
 * tool calls to the spans.
 *
 * <p>
 * Enable it with {@code spring.ai.agentcore.evaluations.online.enabled=true}. The
 * application also needs {@code micrometer-tracing-bridge-otel}, and the Spring AI spans
 * must reach the exporter of the OpenTelemetry Java agent (ADOT), for example with an
 * {@code OpenTelemetry} bean that returns {@code GlobalOpenTelemetry.get()}.
 *
 * @author Andrei Shakirin
 */
// Names, not class references: both Boot modules are optional.
@AutoConfiguration(afterName = "org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration",
		beforeName = AgentCoreOnlineEvaluationAutoConfiguration.BOOT_TRACING_AUTO_CONFIGURATION)
@ConditionalOnClass({ ObservationFilter.class, ChatClientObservationContext.class })
@ConditionalOnProperty(prefix = AgentCoreOnlineEvaluationAutoConfiguration.CONFIG_PREFIX, name = "enabled",
		havingValue = "true")
public class AgentCoreOnlineEvaluationAutoConfiguration {

	/**
	 * Prefix of the online evaluation properties.
	 */
	public static final String CONFIG_PREFIX = "spring.ai.agentcore.evaluations.online";

	/**
	 * Instrumentation scope of the Spring AI spans; online evaluation accepts scopes that
	 * start with {@code opentelemetry.instrumentation.}.
	 */
	public static final String INSTRUMENTATION_SCOPE = "opentelemetry.instrumentation.spring_ai";

	// Spring Boot's tracing auto-configuration creates its own tracer when none exists.
	static final String BOOT_TRACING_AUTO_CONFIGURATION = "org.springframework.boot.micrometer.tracing."
			+ "opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration";

	@Bean
	@ConditionalOnMissingBean
	OnlineEvaluationObservationFilter onlineEvaluationObservationFilter() {
		return new OnlineEvaluationObservationFilter();
	}

	// Tracer and OpenTelemetry come from an optional dependency; a nested configuration
	// keeps them out of this class.
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(Tracer.class)
	static class TracerConfiguration {

		@Bean
		@ConditionalOnMissingBean
		@ConditionalOnBean(OpenTelemetry.class)
		Tracer otelTracer(OpenTelemetry openTelemetry) {
			return openTelemetry.getTracer(INSTRUMENTATION_SCOPE);
		}

	}

}
