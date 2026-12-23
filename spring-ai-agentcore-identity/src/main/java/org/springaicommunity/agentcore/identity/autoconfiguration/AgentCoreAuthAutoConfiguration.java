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

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.customizer.McpAsyncHttpClientRequestCustomizer;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.client.http.RedirectHeaderPolicy;
import org.springaicommunity.agentcore.identity.auth.AgentCoreA2AHttpClient;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthClientHttpRequestInterceptor;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties;
import org.springaicommunity.agentcore.identity.auth.AgentCoreMcpRequestCustomizer;
import org.springaicommunity.agentcore.identity.auth.AgentCoreMcpSyncClientCustomizer;
import org.springaicommunity.agentcore.identity.auth.AgentCoreRequestAuthenticator;
import org.springaicommunity.agentcore.identity.auth.CallerAuthorizationCallback;
import org.springaicommunity.agentcore.identity.auth.CallerAuthorizationContextPropagationCallback;
import org.springaicommunity.agentcore.identity.auth.CallerAuthorizationHolder;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;

import org.springframework.ai.mcp.customizer.McpClientCustomizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestInterceptor;

/**
 * Auto-configuration for the credentials an agent adds to its own calls, per target under
 * {@code agentcore.auth.targets}. Requests to URLs that match no target are not changed,
 * so the beans are inert until targets are configured.
 *
 * @author Andrei Shakirin
 */
@AutoConfiguration
@EnableConfigurationProperties(AgentCoreAuthProperties.class)
public class AgentCoreAuthAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	public AgentCoreRequestAuthenticator agentCoreRequestAuthenticator(AgentCoreAuthProperties properties,
			ObjectProvider<AwsCredentialsProvider> credentialsProvider) {
		return new AgentCoreRequestAuthenticator(properties.targets(),
				credentialsProvider.getIfAvailable(() -> DefaultCredentialsProvider.builder().build()));
	}

	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(name = "org.springaicommunity.agentcore.service.AgentCoreInvocationCallback")
	static class CallerAuthorizationConfiguration {

		@Bean
		@ConditionalOnMissingBean
		CallerAuthorizationHolder callerAuthorizationHolder() {
			return new CallerAuthorizationHolder();
		}

		@Bean
		@ConditionalOnMissingBean
		CallerAuthorizationCallback callerAuthorizationCallback(CallerAuthorizationHolder holder) {
			return new CallerAuthorizationCallback(holder);
		}

		@Bean
		@ConditionalOnClass(name = "reactor.core.publisher.Flux")
		@ConditionalOnMissingBean
		CallerAuthorizationContextPropagationCallback callerAuthorizationContextPropagationCallback(
				CallerAuthorizationHolder holder) {
			return new CallerAuthorizationContextPropagationCallback(holder);
		}

	}

	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass({ McpAsyncHttpClientRequestCustomizer.class, McpClientCustomizer.class })
	static class McpConfiguration {

		@Bean
		@ConditionalOnMissingBean
		AgentCoreMcpRequestCustomizer agentCoreMcpRequestCustomizer(AgentCoreRequestAuthenticator authenticator,
				ObjectProvider<CallerAuthorizationHolder> holder) {
			return new AgentCoreMcpRequestCustomizer(authenticator, holder.getIfAvailable());
		}

		/**
		 * Lets synchronous MCP clients pass the caller's {@code Authorization} header to
		 * the request customizer. Only applied when a target forwards it, since it
		 * replaces the clients' transport context provider.
		 * @param authenticator the request authenticator
		 * @param holder the caller authorization holder
		 * @return the MCP client customizer
		 */
		@Bean
		@ConditionalOnClass(name = "org.springaicommunity.agentcore.service.AgentCoreInvocationCallback")
		@ConditionalOnMissingBean
		McpClientCustomizer<McpClient.SyncSpec> agentCoreMcpSyncClientCustomizer(
				AgentCoreRequestAuthenticator authenticator, CallerAuthorizationHolder holder) {
			AgentCoreMcpSyncClientCustomizer customizer = new AgentCoreMcpSyncClientCustomizer(holder);
			return (name, spec) -> {
				if (authenticator.hasBearerPassthroughTargets()) {
					customizer.customize(name, spec);
				}
			};
		}

	}

	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(ClientHttpRequestInterceptor.class)
	static class RestClientConfiguration {

		@Bean
		@ConditionalOnMissingBean
		AgentCoreAuthClientHttpRequestInterceptor agentCoreAuthClientHttpRequestInterceptor(
				AgentCoreRequestAuthenticator authenticator, ObjectProvider<CallerAuthorizationHolder> holder) {
			return new AgentCoreAuthClientHttpRequestInterceptor(authenticator, holder.getIfAvailable());
		}

	}

	@Configuration(proxyBeanMethods = false)
	// RedirectHeaderPolicy marks A2A Java SDK 1.5.0, which added followRedirects
	@ConditionalOnClass({ A2AHttpClient.class, RedirectHeaderPolicy.class })
	static class A2AConfiguration {

		/**
		 * An A2A HTTP client that sends its requests with the A2A SDK's
		 * {@link JdkA2AHttpClient} and adds the credentials of the targets.
		 * <p>
		 * Injected only with {@code @Qualifier(AgentCoreA2AHttpClient.BEAN_NAME)}, not
		 * where any {@link A2AHttpClient} is asked for: code that sends requests to URLs
		 * chosen by others, such as an A2A server's push notifications, must not get
		 * credentials. Backs off for an {@link A2AHttpClient} bean and for a bean of that
		 * name; to authenticate the requests of another client, define
		 * {@code new AgentCoreA2AHttpClient(client, authenticator, holder)} with
		 * {@code @Bean(name = AgentCoreA2AHttpClient.BEAN_NAME, defaultCandidate = false)}.
		 * @param authenticator the request authenticator
		 * @param holder the caller authorization holder
		 * @return the A2A HTTP client
		 */
		@Bean(name = AgentCoreA2AHttpClient.BEAN_NAME, defaultCandidate = false)
		@ConditionalOnMissingBean(value = A2AHttpClient.class, name = AgentCoreA2AHttpClient.BEAN_NAME)
		AgentCoreA2AHttpClient agentCoreA2AHttpClient(AgentCoreRequestAuthenticator authenticator,
				ObjectProvider<CallerAuthorizationHolder> holder) {
			return new AgentCoreA2AHttpClient(new JdkA2AHttpClient(), authenticator, holder.getIfAvailable());
		}

	}

}
