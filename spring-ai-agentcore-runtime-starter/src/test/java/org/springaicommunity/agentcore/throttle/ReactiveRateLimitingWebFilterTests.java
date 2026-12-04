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

package org.springaicommunity.agentcore.throttle;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springaicommunity.agentcore.annotation.AgentCoreInvocation;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = ReactiveRateLimitingWebFilterTests.ReactiveTestApp.class,
		webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = { "spring.main.web-application-type=reactive", "agentcore.throttle.invocations-limit=2",
				"agentcore.throttle.ping-limit=3" })
// all requests come from one address, so each test needs fresh buckets
@DirtiesContext(classMode = ClassMode.AFTER_EACH_TEST_METHOD)
class ReactiveRateLimitingWebFilterTests {

	private static final String X_FORWARDED_FOR = "X-Forwarded-For";

	@LocalServerPort
	private int port;

	private WebTestClient webTestClient;

	private final HttpClient httpClient = HttpClient.newHttpClient();

	@BeforeEach
	void setUp() {
		this.webTestClient = WebTestClient.bindToServer().baseUrl("http://localhost:" + this.port).build();
	}

	@Test
	void shouldThrottleInvocationsEndpoint() {
		for (int i = 0; i < 2; i++) {
			this.postInvocation("192.0.2.1").expectStatus().isOk();
		}

		this.postInvocation("192.0.2.1")
			.expectStatus()
			.isEqualTo(429)
			.expectHeader()
			.contentType(MediaType.APPLICATION_JSON)
			.expectBody()
			.json("""
					{"error":"Rate limit exceeded"}""");
	}

	@Test
	void shouldThrottlePingEndpoint() {
		for (int i = 0; i < 3; i++) {
			this.getPing("192.0.2.2").expectStatus().isOk();
		}

		this.getPing("192.0.2.2").expectStatus().isEqualTo(429);
	}

	@Test
	void shouldNotUseXForwardedForHeaderForClientIdentification() {
		// A new X-Forwarded-For value on each request must not get a new bucket
		this.postInvocation("203.0.113.1").expectStatus().isOk();
		this.postInvocation("203.0.113.2").expectStatus().isOk();
		this.postInvocation("203.0.113.3").expectStatus().isEqualTo(429);
	}

	@ParameterizedTest
	@CsvSource({ "POST, /invocations;x=1, /%69nvocations, /invocations;jsessionid=abc",
			"GET, /ping;x=1, /%70ing, /ping;jsessionid=abc" })
	void shouldThrottlePathVariantsAsTheEndpoint(String method, String first, String second, String third)
			throws Exception {
		int limit = (method.equals("POST")) ? 2 : 3;
		String[] paths = { first, second, third };
		for (int i = 0; i < limit; i++) {
			assertThat(this.send(method, paths[i % paths.length])).isEqualTo(HttpStatus.OK.value());
		}
		for (String path : paths) {
			assertThat(this.send(method, path)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
		}
	}

	// java.net.http sends the path as written, without decoding or normalizing it
	private int send(String method, String rawPath) throws Exception {
		HttpRequest.BodyPublisher body = (method.equals("POST")) ? HttpRequest.BodyPublishers.ofString("test")
				: HttpRequest.BodyPublishers.noBody();
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + rawPath))
			.header("Content-Type", "text/plain")
			.method(method, body)
			.build();
		return this.httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	private WebTestClient.ResponseSpec postInvocation(String forwardedFor) {
		return this.webTestClient.post()
			.uri("/invocations")
			.header(X_FORWARDED_FOR, forwardedFor)
			.contentType(MediaType.TEXT_PLAIN)
			.bodyValue("test")
			.exchange();
	}

	private WebTestClient.ResponseSpec getPing(String forwardedFor) {
		return this.webTestClient.get().uri("/ping").header(X_FORWARDED_FOR, forwardedFor).exchange();
	}

	@SpringBootApplication(scanBasePackages = "org.springaicommunity.agentcore.autoconfigure")
	static class ReactiveTestApp {

		@Service
		public static class TestAgentService {

			@AgentCoreInvocation
			public String handle(String request) {
				return "Message: " + request;
			}

		}

	}

}
