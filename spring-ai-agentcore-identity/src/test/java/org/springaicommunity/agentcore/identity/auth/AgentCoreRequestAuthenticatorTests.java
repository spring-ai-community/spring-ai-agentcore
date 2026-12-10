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

package org.springaicommunity.agentcore.identity.auth;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Target;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Type;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class AgentCoreRequestAuthenticatorTests {

	private static final String GATEWAY = "https://gw.gateway.bedrock-agentcore.us-east-1.amazonaws.com/mcp";

	private static final byte[] BODY = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"
		.getBytes(StandardCharsets.UTF_8);

	private final StaticCredentialsProvider credentials = StaticCredentialsProvider
		.create(AwsBasicCredentials.create("AKIDEXAMPLE", "secret"));

	@Test
	void signsRequestsToASigV4Target() {
		AgentCoreRequestAuthenticator authenticator = this
			.authenticator(Map.of("gateway", new Target(GATEWAY, Type.SIGV4, null, "us-east-1")));

		Map<String, String> headers = authenticator.headers("POST", URI.create(GATEWAY), BODY, () -> null);

		assertThat(headers.get("Authorization")).startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/")
			.contains("/us-east-1/bedrock-agentcore/aws4_request");
		assertThat(headers).containsKey("X-Amz-Date").doesNotContainKey("Host");
	}

	@Test
	void signatureCoversTheBody() {
		AgentCoreRequestAuthenticator authenticator = this
			.authenticator(Map.of("gateway", new Target(GATEWAY, Type.SIGV4, null, "us-east-1")));
		URI uri = URI.create(GATEWAY);

		String first = authenticator.headers("POST", uri, BODY, () -> null).get("Authorization");
		String other = authenticator.headers("POST", uri, "{}".getBytes(StandardCharsets.UTF_8), () -> null)
			.get("Authorization");

		assertThat(first).isNotEqualTo(other);
	}

	@Test
	void forwardsTheCallerAuthorizationToABearerPassthroughTarget() {
		AgentCoreRequestAuthenticator authenticator = this
			.authenticator(Map.of("gateway", new Target(GATEWAY, Type.BEARER_PASSTHROUGH, null, null)));

		assertThat(authenticator.headers("POST", URI.create(GATEWAY), BODY, () -> "Bearer abc"))
			.containsExactly(Map.entry("Authorization", "Bearer abc"));
		assertThat(authenticator.headers("POST", URI.create(GATEWAY), BODY, () -> null)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "https://other.example.com/mcp",
			"http://gw.gateway.bedrock-agentcore.us-east-1.amazonaws.com/mcp",
			"https://gw.gateway.bedrock-agentcore.us-east-1.amazonaws.com:8443/mcp",
			"https://gw.gateway.bedrock-agentcore.us-east-1.amazonaws.com/mcpx",
			"https://gw.gateway.bedrock-agentcore.us-east-1.amazonaws.com/" })
	void leavesRequestsThatMatchNoTargetUnchanged(String url) {
		AgentCoreRequestAuthenticator authenticator = this
			.authenticator(Map.of("gateway", new Target(GATEWAY, Type.BEARER_PASSTHROUGH, null, null)));

		assertThat(authenticator.typeOf(URI.create(url))).isNull();
		assertThat(authenticator.headers("POST", URI.create(url), BODY, () -> "Bearer abc")).isEmpty();
	}

	@Test
	void matchesPathsBelowTheTargetAndTheMostSpecificTargetWins() {
		AgentCoreRequestAuthenticator authenticator = this
			.authenticator(Map.of("host", new Target("https://api.example.com/", Type.BEARER_PASSTHROUGH, null, null),
					"mcp", new Target("https://API.example.com/mcp/", Type.SIGV4, null, "eu-west-1")));

		assertThat(authenticator.typeOf(URI.create("https://api.example.com/mcp"))).isEqualTo(Type.SIGV4);
		assertThat(authenticator.typeOf(URI.create("https://api.example.com:443/mcp/sub?x=1"))).isEqualTo(Type.SIGV4);
		assertThat(authenticator.typeOf(URI.create("https://api.example.com/other")))
			.isEqualTo(Type.BEARER_PASSTHROUGH);
	}

	@Test
	void rejectsIncompleteTargets() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> this.authenticator(Map.of("gateway", new Target(GATEWAY, null, null, null))))
			.withMessageContaining("agentcore.auth.targets.gateway");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> this.authenticator(Map.of("gateway", new Target("/mcp", Type.SIGV4, null, "us-east-1"))))
			.withMessageContaining("absolute URL");
	}

	private AgentCoreRequestAuthenticator authenticator(Map<String, Target> targets) {
		return new AgentCoreRequestAuthenticator(targets, this.credentials);
	}

}
