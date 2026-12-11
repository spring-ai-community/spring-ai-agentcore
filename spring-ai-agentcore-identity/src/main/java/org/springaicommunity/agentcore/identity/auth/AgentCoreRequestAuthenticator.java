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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Target;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Type;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4HttpSigner;
import software.amazon.awssdk.http.auth.spi.signer.SignedRequest;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.regions.providers.DefaultAwsRegionProviderChain;

import org.springframework.util.StringUtils;

/**
 * Computes the authentication headers for a request to one of the configured targets.
 * Requests that match no target get no headers.
 *
 * <p>
 * {@link Type#SIGV4} signs the method, URL and body with {@link AwsV4HttpSigner}; the
 * signed body must be the body that is sent, because AgentCore Gateway rejects an
 * unsigned payload. {@link Type#BEARER_PASSTHROUGH} returns the caller's
 * {@code Authorization} header, which is never logged.
 *
 * @author Andrei Shakirin
 */
public class AgentCoreRequestAuthenticator {

	/**
	 * Default SigV4 signing name: AgentCore Gateway and Runtime.
	 */
	public static final String DEFAULT_SERVICE = "bedrock-agentcore";

	// spring-web is optional, so no HttpHeaders constants here
	private static final String AUTHORIZATION = "Authorization";

	private static final Logger logger = LoggerFactory.getLogger(AgentCoreRequestAuthenticator.class);

	private final List<ResolvedTarget> targets;

	private final AwsCredentialsProvider credentialsProvider;

	private final AwsV4HttpSigner signer = AwsV4HttpSigner.create();

	public AgentCoreRequestAuthenticator(Map<String, Target> targets, AwsCredentialsProvider credentialsProvider) {
		this.credentialsProvider = credentialsProvider;
		List<ResolvedTarget> resolved = new ArrayList<>();
		targets.forEach((name, target) -> resolved.add(ResolvedTarget.of(name, target)));
		// the most specific path wins when targets overlap
		resolved.sort(Comparator.comparingInt((ResolvedTarget target) -> target.path().length()).reversed());
		this.targets = List.copyOf(resolved);
	}

	/**
	 * Returns how a request to the given URL is authenticated.
	 * @param uri the request URL
	 * @return the type of the matching target, or {@code null} when no target matches
	 */
	public @Nullable Type typeOf(URI uri) {
		ResolvedTarget target = this.find(uri);
		return (target != null) ? target.type() : null;
	}

	/**
	 * Whether a target forwards the caller's {@code Authorization} header.
	 * @return {@code true} when at least one target is {@link Type#BEARER_PASSTHROUGH}
	 */
	public boolean hasBearerPassthroughTargets() {
		return this.targets.stream().anyMatch((target) -> target.type() == Type.BEARER_PASSTHROUGH);
	}

	/**
	 * Computes the headers that authenticate the request. SigV4 signing may block while
	 * credentials are resolved.
	 * @param method the HTTP method
	 * @param uri the request URL
	 * @param body the request body, {@code null} for none
	 * @param callerAuthorization supplies the {@code Authorization} header of the current
	 * invocation, used by {@link Type#BEARER_PASSTHROUGH} targets
	 * @return the headers to set; empty when no target matches
	 */
	public Map<String, String> headers(String method, URI uri, byte @Nullable [] body,
			Supplier<@Nullable String> callerAuthorization) {
		ResolvedTarget target = this.find(uri);
		if (target == null) {
			return Map.of();
		}
		if (target.type() == Type.SIGV4) {
			return this.sign(target, method, uri, body);
		}
		String authorization = callerAuthorization.get();
		if (!StringUtils.hasText(authorization)) {
			logger.warn("No Authorization header in the current invocation to forward to target '{}'", target.name());
			return Map.of();
		}
		return Map.of(AUTHORIZATION, authorization);
	}

	private Map<String, String> sign(ResolvedTarget target, String method, URI uri, byte @Nullable [] body) {
		SdkHttpRequest request = SdkHttpRequest.builder().uri(uri).method(SdkHttpMethod.fromValue(method)).build();
		SignedRequest signed = this.signer.sign((r) -> r.identity(this.credentialsProvider.resolveIdentity().join())
			.request(request)
			.payload((body != null) ? ContentStreamProvider.fromByteArrayUnsafe(body) : null)
			.putProperty(AwsV4HttpSigner.SERVICE_SIGNING_NAME, target.service())
			.putProperty(AwsV4HttpSigner.REGION_NAME, target.region().id()));
		Map<String, String> headers = new LinkedHashMap<>();
		signed.request().headers().forEach((name, values) -> {
			// the HTTP client sets Host itself and rejects it as a request header
			if (!"Host".equalsIgnoreCase(name) && !values.isEmpty()) {
				headers.put(name, values.get(0));
			}
		});
		return headers;
	}

	private @Nullable ResolvedTarget find(URI uri) {
		for (ResolvedTarget target : this.targets) {
			if (target.matches(uri)) {
				return target;
			}
		}
		return null;
	}

	private record ResolvedTarget(String name, String scheme, String host, int port, String path, Type type,
			String service, Region region) {

		static ResolvedTarget of(String name, Target target) {
			if (!StringUtils.hasText(target.url()) || target.type() == null) {
				throw new IllegalArgumentException("agentcore.auth.targets." + name + " needs both 'url' and 'type'");
			}
			URI uri = URI.create(target.url());
			if (uri.getScheme() == null || uri.getHost() == null) {
				throw new IllegalArgumentException(
						"agentcore.auth.targets." + name + ".url must be an absolute URL: " + target.url());
			}
			String service = (StringUtils.hasText(target.service())) ? target.service() : DEFAULT_SERVICE;
			Region region = (target.type() != Type.SIGV4) ? Region.AWS_GLOBAL : (StringUtils.hasText(target.region()))
					? Region.of(target.region()) : new DefaultAwsRegionProviderChain().getRegion();
			return new ResolvedTarget(name, uri.getScheme().toLowerCase(Locale.ROOT),
					uri.getHost().toLowerCase(Locale.ROOT), port(uri), trimTrailingSlash(uri.getRawPath()),
					target.type(), service, region);
		}

		boolean matches(URI uri) {
			if (uri.getScheme() == null || uri.getHost() == null || !this.scheme.equalsIgnoreCase(uri.getScheme())
					|| !this.host.equalsIgnoreCase(uri.getHost()) || this.port != port(uri)) {
				return false;
			}
			String requestPath = (uri.getRawPath() != null) ? uri.getRawPath() : "";
			// a prefix only matches on a segment boundary: /mcp matches /mcp/x, not /mcpx
			return this.path.isEmpty() || requestPath.equals(this.path) || requestPath.startsWith(this.path + "/");
		}

		private static int port(URI uri) {
			if (uri.getPort() != -1) {
				return uri.getPort();
			}
			return ("http".equalsIgnoreCase(uri.getScheme())) ? 80 : 443;
		}

		private static String trimTrailingSlash(@Nullable String path) {
			if (path == null) {
				return "";
			}
			return (path.endsWith("/")) ? path.substring(0, path.length() - 1) : path;
		}

	}

}
