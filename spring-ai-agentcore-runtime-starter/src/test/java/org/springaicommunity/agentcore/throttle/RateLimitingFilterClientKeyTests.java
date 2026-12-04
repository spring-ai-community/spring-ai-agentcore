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

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which client a request is counted against.
 */
class RateLimitingFilterClientKeyTests {

	private static final FilterChain CHAIN = (request, response) -> {
	};

	private final RateLimitingFilter filter = new RateLimitingFilter(2, 2);

	@Test
	void shouldIgnoreXForwardedForHeader() throws Exception {
		assertThat(this.invoke("198.51.100.7", "203.0.113.1")).isEqualTo(HttpStatus.OK.value());
		assertThat(this.invoke("198.51.100.7", "203.0.113.2")).isEqualTo(HttpStatus.OK.value());
		assertThat(this.invoke("198.51.100.7", "203.0.113.3")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
	}

	@Test
	void shouldIgnoreAppendedXForwardedForHeader() throws Exception {
		assertThat(this.invoke("10.0.0.5", "203.0.113.1, 198.51.100.7")).isEqualTo(HttpStatus.OK.value());
		assertThat(this.invoke("10.0.0.5", "203.0.113.2, 198.51.100.7")).isEqualTo(HttpStatus.OK.value());
		assertThat(this.invoke("10.0.0.5", "203.0.113.3, 198.51.100.7"))
			.isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
	}

	@Test
	void shouldLimitEachRemoteAddressSeparately() throws Exception {
		this.invoke("198.51.100.7", null);
		this.invoke("198.51.100.7", null);
		assertThat(this.invoke("198.51.100.7", null)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());

		assertThat(this.invoke("198.51.100.8", null)).isEqualTo(HttpStatus.OK.value());
	}

	@Test
	void shouldCountIpv6AddressesOfTheSameSlash64AsOneClient() throws Exception {
		assertThat(this.invoke("2001:db8:1:2:0:0:0:a", null)).isEqualTo(HttpStatus.OK.value());
		assertThat(this.invoke("2001:db8:1:2:ffff:ffff:ffff:1", null)).isEqualTo(HttpStatus.OK.value());
		assertThat(this.invoke("2001:db8:1:2:1234:0:0:9", null)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());

		assertThat(this.invoke("2001:db8:1:3:0:0:0:a", null)).isEqualTo(HttpStatus.OK.value());
	}

	@Test
	void shouldCountIpv4MappedIpv6AddressAsTheIpv4Address() throws Exception {
		this.invoke("198.51.100.7", null);
		this.invoke("::ffff:198.51.100.7", null);
		assertThat(this.invoke("198.51.100.7", null)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
	}

	private int invoke(String remoteAddress, String forwardedFor) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ThrottleConfiguration.INVOCATIONS_PATH);
		request.setServletPath(ThrottleConfiguration.INVOCATIONS_PATH);
		request.setRemoteAddr(remoteAddress);
		if (forwardedFor != null) {
			request.addHeader("X-Forwarded-For", forwardedFor);
		}
		MockHttpServletResponse response = new MockHttpServletResponse();
		this.filter.doFilter(request, response, CHAIN);
		return response.getStatus();
	}

}
