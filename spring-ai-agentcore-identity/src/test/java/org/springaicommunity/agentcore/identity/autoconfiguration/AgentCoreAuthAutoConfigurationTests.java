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

package org.springaicommunity.agentcore.identity.autoconfiguration;

import java.net.URI;

import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.client.http.RedirectHeaderPolicy;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springaicommunity.agentcore.identity.auth.AgentCoreA2AHttpClient;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthClientHttpRequestInterceptor;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Type;
import org.springaicommunity.agentcore.identity.auth.AgentCoreMcpRequestCustomizer;
import org.springaicommunity.agentcore.identity.auth.AgentCoreRequestAuthenticator;
import org.springaicommunity.agentcore.identity.auth.CallerAuthorizationCallback;
import org.springaicommunity.agentcore.identity.auth.CallerAuthorizationContextPropagationCallback;

import org.springframework.ai.mcp.customizer.McpClientCustomizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class AgentCoreAuthAutoConfigurationTests {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(AgentCoreAuthAutoConfiguration.class));

	@Test
	void bindsTargetsFromProperties() {
		this.contextRunner.withPropertyValues("agentcore.auth.targets.iam-gateway.url=https://a.example.com/mcp",
				"agentcore.auth.targets.iam-gateway.type=sigv4", "agentcore.auth.targets.iam-gateway.region=us-east-1",
				"agentcore.auth.targets.jwt-gateway.url=https://b.example.com/mcp",
				"agentcore.auth.targets.jwt-gateway.type=bearer-passthrough")
			.run((context) -> {
				AgentCoreRequestAuthenticator authenticator = context.getBean(AgentCoreRequestAuthenticator.class);
				assertThat(authenticator.typeOf(URI.create("https://a.example.com/mcp"))).isEqualTo(Type.SIGV4);
				assertThat(authenticator.typeOf(URI.create("https://b.example.com/mcp")))
					.isEqualTo(Type.BEARER_PASSTHROUGH);
				assertThat(context).hasSingleBean(AgentCoreMcpRequestCustomizer.class)
					.hasSingleBean(AgentCoreAuthClientHttpRequestInterceptor.class)
					.hasSingleBean(AgentCoreA2AHttpClient.class)
					.hasSingleBean(CallerAuthorizationCallback.class)
					.hasSingleBean(CallerAuthorizationContextPropagationCallback.class)
					.hasBean("agentCoreMcpSyncClientCustomizer");
			});
	}

	@Test
	void failsFastOnAnIncompleteTarget() {
		this.contextRunner.withPropertyValues("agentcore.auth.targets.gateway.url=https://a.example.com/mcp")
			.run((context) -> assertThat(context).hasFailed()
				.getFailure()
				.rootCause()
				.hasMessageContaining("agentcore.auth.targets.gateway"));
	}

	@Test
	void backsOffWithoutTheMcpClient() {
		this.contextRunner.withClassLoader(new FilteredClassLoader(McpClientCustomizer.class))
			.run((context) -> assertThat(context).hasSingleBean(AgentCoreRequestAuthenticator.class)
				.doesNotHaveBean(AgentCoreMcpRequestCustomizer.class)
				.doesNotHaveBean("agentCoreMcpSyncClientCustomizer"));
	}

	@Test
	void backsOffWithoutTheA2AClient() {
		this.contextRunner.withClassLoader(new FilteredClassLoader(A2AHttpClient.class))
			.run((context) -> assertThat(context).hasSingleBean(AgentCoreRequestAuthenticator.class)
				.doesNotHaveBean(AgentCoreA2AHttpClient.class));
	}

	@Test
	void injectsTheA2AClientOnlyWithItsQualifier() {
		this.contextRunner.withUserConfiguration(A2AClientUsers.class).run((context) -> {
			A2AClientUsers users = context.getBean(A2AClientUsers.class);
			assertThat(users.authenticating.getIfAvailable()).isNotNull();
			assertThat(users.any.getIfAvailable()).isNull();
		});
	}

	@Test
	void backsOffForAWrappingClientOfTheApplication() {
		this.contextRunner.withUserConfiguration(WrappingClient.class)
			.run((context) -> assertThat(context.getBeanNamesForType(AgentCoreA2AHttpClient.class))
				.containsExactly(AgentCoreA2AHttpClient.BEAN_NAME)
				.satisfies((names) -> assertThat(context.getBean(AgentCoreA2AHttpClient.BEAN_NAME))
					.isSameAs(context.getBean(WrappingClient.class).client)));
	}

	@Test
	void backsOffWithAnA2ASdkOlderThan150() {
		this.contextRunner.withClassLoader(new FilteredClassLoader(RedirectHeaderPolicy.class))
			.run((context) -> assertThat(context).doesNotHaveBean(AgentCoreA2AHttpClient.class));
	}

	@Test
	void backsOffForAnA2AClientOfTheApplication() {
		this.contextRunner.withBean(A2AHttpClient.class, JdkA2AHttpClient::new)
			.run((context) -> assertThat(context).hasSingleBean(A2AHttpClient.class)
				.doesNotHaveBean(AgentCoreA2AHttpClient.class));
	}

	@Test
	void backsOffWithoutTheRuntimeStarter() {
		this.contextRunner.withClassLoader(new FilteredClassLoader("org.springaicommunity.agentcore.service"))
			.run((context) -> assertThat(context).hasSingleBean(AgentCoreMcpRequestCustomizer.class)
				.doesNotHaveBean(CallerAuthorizationCallback.class)
				.doesNotHaveBean("agentCoreMcpSyncClientCustomizer"));
	}

	static class A2AClientUsers {

		final ObjectProvider<AgentCoreA2AHttpClient> authenticating;

		final ObjectProvider<A2AHttpClient> any;

		A2AClientUsers(
				@Qualifier(AgentCoreA2AHttpClient.BEAN_NAME) ObjectProvider<AgentCoreA2AHttpClient> authenticating,
				ObjectProvider<A2AHttpClient> any) {
			this.authenticating = authenticating;
			this.any = any;
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class WrappingClient {

		@Nullable AgentCoreA2AHttpClient client;

		@Bean(name = AgentCoreA2AHttpClient.BEAN_NAME, defaultCandidate = false)
		AgentCoreA2AHttpClient wrappingClient(AgentCoreRequestAuthenticator authenticator) {
			this.client = new AgentCoreA2AHttpClient(new JdkA2AHttpClient(), authenticator, null);
			return this.client;
		}

	}

}
