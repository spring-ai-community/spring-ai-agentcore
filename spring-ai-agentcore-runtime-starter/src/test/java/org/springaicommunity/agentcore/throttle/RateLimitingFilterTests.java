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

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = { "agentcore.throttle.invocations-limit=2", "agentcore.throttle.ping-limit=3" })
class RateLimitingFilterTests {

	@LocalServerPort
	private int port;

	private final RestTemplate restTemplate = new RestTemplate();

	private final HttpClient httpClient = HttpClient.newHttpClient();

	@Autowired
	private FilterRegistrationBean<RateLimitingFilter> rateLimitingFilter;

	// all requests come from one address, so each test needs fresh buckets
	@BeforeEach
	void resetBuckets() {
		this.rateLimitingFilter.getFilter().buckets.invalidateAll();
	}

	@Test
	void shouldThrottleInvocationsEndpoint() {
		String url = "http://localhost:" + this.port + "/invocations";

		// First two requests should succeed
		ResponseEntity<String> response1 = this.restTemplate.postForEntity(url, "test1", String.class);
		assertThat(response1.getStatusCode()).isEqualTo(HttpStatus.OK);

		ResponseEntity<String> response2 = this.restTemplate.postForEntity(url, "test2", String.class);
		assertThat(response2.getStatusCode()).isEqualTo(HttpStatus.OK);

		// Third request should be throttled
		try {
			ResponseEntity<String> response3 = this.restTemplate.postForEntity(url, "test3", String.class);
			assertThat(response3.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
		}

		catch (HttpClientErrorException ex) {
			assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
		}
	}

	@Test
	void shouldThrottlePingEndpoint() {
		String url = "http://localhost:" + this.port + "/ping";

		// First three requests should succeed
		for (int i = 0; i < 3; i++) {
			ResponseEntity<String> response = this.restTemplate.getForEntity(url, String.class);
			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		}

		// Fourth request should be throttled
		try {
			ResponseEntity<String> response = this.restTemplate.getForEntity(url, String.class);
			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
		}

		catch (HttpClientErrorException ex) {
			assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
		}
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

	@Test
	void shouldNotUseXForwardedForHeaderForClientIdentification() {
		String url = "http://localhost:" + this.port + "/invocations";

		// A new X-Forwarded-For value on each request must not get a new bucket
		for (int i = 1; i <= 2; i++) {
			ResponseEntity<String> response = forwardedFor("203.0.113." + i).postForEntity(url, "test", String.class);
			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		}

		assertThatExceptionOfType(HttpClientErrorException.class)
			.isThrownBy(() -> forwardedFor("203.0.113.3").postForEntity(url, "test", String.class))
			.satisfies((ex) -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
	}

	private static RestTemplate forwardedFor(String address) {
		RestTemplate client = new RestTemplate();
		client.getInterceptors().add((request, body, execution) -> {
			request.getHeaders().add("X-Forwarded-For", address);
			return execution.execute(request, body);
		});
		return client;
	}

	@SpringBootApplication(scanBasePackages = "org.springaicommunity.agentcore.autoconfigure")
	static class ContextTestApp {

		@Service
		public static class TestAgentService {

			@AgentCoreInvocation
			public String handleWithContext(String request) {
				return "Message: " + request;
			}

		}

	}

}
