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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ClientKeysTests {

	@Test
	void shouldUseDefaultKeyForUnknownAddress() {
		assertThat(ClientKeys.of((String) null)).isEqualTo(ClientKeys.UNKNOWN_CLIENT);
		assertThat(ClientKeys.of("")).isEqualTo(ClientKeys.UNKNOWN_CLIENT);
		assertThat(ClientKeys.of((InetSocketAddress) null)).isEqualTo(ClientKeys.UNKNOWN_CLIENT);
	}

	@Test
	void shouldKeepIpv4Address() {
		assertThat(ClientKeys.of("198.51.100.7")).isEqualTo("198.51.100.7");
	}

	@ParameterizedTest
	@ValueSource(strings = { "2001:db8:1:2::a", "2001:0db8:0001:0002:ffff:ffff:ffff:ffff", "[2001:db8:1:2::a]",
			"2001:db8:1:2::a%eth0", "2001:db8:1:2::a%3", "2001:DB8:1:2:0:0:0:A" })
	void shouldReduceIpv6AddressToItsSlash64Prefix(String address) {
		assertThat(ClientKeys.of(address)).isEqualTo("2001:db8:1:2:0:0:0:0/64");
	}

	@Test
	void shouldUseIpv4AddressOfIpv4MappedIpv6Address() {
		assertThat(ClientKeys.of("::ffff:198.51.100.7")).isEqualTo("198.51.100.7");
	}

	@ParameterizedTest
	@ValueSource(strings = { "localhost", "example.com", "g:1", "1::2::3", "2001:db8::zz", "[]", "[%eth0]", ":", "%",
			"[[::ffff:2001]]", "１::1" })
	void shouldKeepValueThatIsNotAnIpv6LiteralWithoutResolvingIt(String value) {
		assertThat(ClientKeys.of(value)).isEqualTo(value);
	}

	@Test
	void shouldKeyResolvedSocketAddressByItsAddress() throws Exception {
		assertThat(ClientKeys.of(new InetSocketAddress(InetAddress.getByName("2001:db8:1:2::a"), 443)))
			.isEqualTo("2001:db8:1:2:0:0:0:0/64");
		assertThat(ClientKeys.of(new InetSocketAddress(InetAddress.getByName("198.51.100.7"), 443)))
			.isEqualTo("198.51.100.7");
	}

	@Test
	void shouldKeyUnresolvedSocketAddressByItsHostString() {
		assertThat(ClientKeys.of(InetSocketAddress.createUnresolved("example.com", 443))).isEqualTo("example.com");
		assertThat(ClientKeys.of(InetSocketAddress.createUnresolved("2001:db8:1:2::a", 443)))
			.isEqualTo("2001:db8:1:2:0:0:0:0/64");
	}

}
