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

import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(classes = ReactiveRateLimitingWebFilterTests.ReactiveTestApp.class,
		webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "spring.main.web-application-type=reactive",
				"spring.webflux.base-path=/agent", "agentcore.throttle.invocations-limit=2" })
class ReactiveRateLimitingWebFilterBasePathTests {

	@LocalServerPort
	private int port;

	@Test
	void shouldThrottleInvocationsEndpointUnderBasePath() {
		WebTestClient client = WebTestClient.bindToServer().baseUrl("http://localhost:" + this.port).build();

		for (int i = 0; i < 2; i++) {
			this.post(client).expectStatus().isOk();
		}

		this.post(client).expectStatus().isEqualTo(429);
	}

	private WebTestClient.ResponseSpec post(WebTestClient client) {
		return client.post().uri("/agent/invocations").contentType(MediaType.TEXT_PLAIN).bodyValue("test").exchange();
	}

}
