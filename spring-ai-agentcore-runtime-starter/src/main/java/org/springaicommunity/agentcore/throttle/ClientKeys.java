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

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * Derives the key a client is rate limited under from the remote address of the
 * connection. Request headers such as {@code X-Forwarded-For} are never read: the client
 * sets them, so a new value on each request would get a new bucket each time. The
 * server's forwarded-header support may replace the remote address: Tomcat's
 * {@code RemoteIpValve} skips trusted proxies from the right, while Spring's
 * {@code framework} strategy and Reactor Netty take the leftmost, client-supplied value
 * (see the starter README).
 * <p>
 * IPv4 addresses are used as they are. IPv6 addresses are reduced to their {@code /64}
 * prefix, which is usually assigned to a single host or subscriber, so that a client
 * cannot get a new bucket per request by changing the low 64 bits of its source address.
 * IPv4-mapped IPv6 addresses count as the IPv4 address. Addresses are never resolved
 * through DNS.
 *
 * @author Diego Magalhaes
 */
final class ClientKeys {

	/** Key of requests whose remote address is unknown. */
	static final String UNKNOWN_CLIENT = "default";

	private static final int IPV6_PREFIX_BYTES = 8;

	// Only these characters, starting with a hex digit or ':', make
	// InetAddress.getByName parse the value as a literal instead of looking it up in DNS
	private static final Pattern IPV6_LITERAL = Pattern.compile("[0-9A-Fa-f:][0-9A-Fa-f:.]*");

	private ClientKeys() {
	}

	/**
	 * Returns the key of a servlet request's remote address.
	 * @param remoteAddress {@code ServletRequest.getRemoteAddr()}, may be {@code null}
	 * @return the client key
	 */
	static String of(String remoteAddress) {
		if (remoteAddress == null || remoteAddress.isEmpty()) {
			return UNKNOWN_CLIENT;
		}
		if (remoteAddress.indexOf(':') < 0) {
			return remoteAddress;
		}
		String literal = ipv6Literal(remoteAddress);
		if (literal.indexOf(':') < 0 || !IPV6_LITERAL.matcher(literal).matches()) {
			return remoteAddress;
		}
		try {
			return of(InetAddress.getByName(literal));
		}
		catch (UnknownHostException ex) {
			return remoteAddress;
		}
	}

	/**
	 * Returns the key of a reactive request's remote address.
	 * @param remoteAddress {@code ServerHttpRequest.getRemoteAddress()}, may be
	 * {@code null}
	 * @return the client key
	 */
	static String of(InetSocketAddress remoteAddress) {
		if (remoteAddress == null) {
			return UNKNOWN_CLIENT;
		}
		InetAddress address = remoteAddress.getAddress();
		return (address != null) ? of(address) : of(remoteAddress.getHostString());
	}

	private static String of(InetAddress address) {
		if (!(address instanceof Inet6Address)) {
			return address.getHostAddress();
		}
		byte[] prefix = address.getAddress();
		Arrays.fill(prefix, IPV6_PREFIX_BYTES, prefix.length, (byte) 0);
		try {
			return InetAddress.getByAddress(prefix).getHostAddress() + "/64";
		}
		catch (UnknownHostException ex) {
			// getByAddress only fails for an array that is not 4 or 16 bytes long
			throw new IllegalStateException(ex);
		}
	}

	// Drops the brackets of "[...]" and a "%zone" suffix, which do not identify a client
	private static String ipv6Literal(String address) {
		String literal = address;
		if (literal.length() > 1 && literal.charAt(0) == '[' && literal.charAt(literal.length() - 1) == ']') {
			literal = literal.substring(1, literal.length() - 1);
		}
		int zone = literal.indexOf('%');
		return (zone >= 0) ? literal.substring(0, zone) : literal;
	}

}
