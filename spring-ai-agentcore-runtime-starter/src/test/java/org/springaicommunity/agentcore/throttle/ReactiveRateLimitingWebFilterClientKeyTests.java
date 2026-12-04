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

import java.net.InetAddress;
import java.net.InetSocketAddress;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which client a request is counted against.
 */
class ReactiveRateLimitingWebFilterClientKeyTests {

	private static final WebFilterChain CHAIN = (exchange) -> Mono.empty();

	private final ReactiveRateLimitingWebFilter filter = new ReactiveRateLimitingWebFilter(2, 2);

	@Test
	void shouldIgnoreXForwardedForHeader() throws Exception {
		assertThat(this.invoke(address("198.51.100.7"), "203.0.113.1")).isNotEqualTo(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.invoke(address("198.51.100.7"), "203.0.113.2")).isNotEqualTo(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.invoke(address("198.51.100.7"), "203.0.113.3")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void shouldLimitEachRemoteAddressSeparately() throws Exception {
		this.invoke(address("198.51.100.7"), null);
		this.invoke(address("198.51.100.7"), null);
		assertThat(this.invoke(address("198.51.100.7"), null)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

		assertThat(this.invoke(address("198.51.100.8"), null)).isNotEqualTo(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void shouldCountIpv6AddressesOfTheSameSlash64AsOneClient() throws Exception {
		this.invoke(address("2001:db8:1:2::a"), null);
		this.invoke(address("2001:db8:1:2:ffff:ffff:ffff:1"), null);
		assertThat(this.invoke(address("2001:db8:1:2:1234::9"), null)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

		assertThat(this.invoke(address("2001:db8:1:3::a"), null)).isNotEqualTo(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void shouldUseHostStringOfUnresolvedRemoteAddress() throws Exception {
		InetSocketAddress unresolved = InetSocketAddress.createUnresolved("2001:db8:1:2::a", 4321);
		this.invoke(unresolved, null);
		this.invoke(address("2001:db8:1:2::b"), null);
		assertThat(this.invoke(unresolved, null)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
	}

	private HttpStatus invoke(InetSocketAddress remoteAddress, String forwardedFor) {
		MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest
			.post(ThrottleConfiguration.INVOCATIONS_PATH)
			.remoteAddress(remoteAddress);
		if (forwardedFor != null) {
			request.header("X-Forwarded-For", forwardedFor);
		}
		MockServerWebExchange exchange = MockServerWebExchange.from(request);
		this.filter.filter(exchange, CHAIN).block();
		return (exchange.getResponse().getStatusCode() != null)
				? HttpStatus.valueOf(exchange.getResponse().getStatusCode().value()) : HttpStatus.OK;
	}

	private static InetSocketAddress address(String literal) throws Exception {
		return new InetSocketAddress(InetAddress.getByName(literal), 4321);
	}

}
