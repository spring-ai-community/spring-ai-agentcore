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

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/**
 * Servlet filter that applies per-client rate limits. Clients are identified by the
 * remote address of the connection ({@link ClientKeys}), not by request headers.
 * <p>
 * The {@link #buckets} field is package-private for tests in this package only; it is not
 * part of the public API. Tests that assert on cache size should call
 * {@code buckets.cleanUp()} first so eviction work is applied before reading
 * {@code estimatedSize()}.
 *
 * @author Maximilian Schellhorn
 */
public class RateLimitingFilter implements Filter {

	private static final String ERROR_RESPONSE = """
			{"error":"Rate limit exceeded"}""";

	private static final String UTF_8 = "UTF-8";

	private static final long DEFAULT_MAX_BUCKETS = 10_000;

	private static final Duration DEFAULT_BUCKET_EXPIRY = Duration.ofMinutes(5);

	final Cache<String, Bucket> buckets;

	private final Map<String, Integer> pathLimits;

	public RateLimitingFilter(int invocationsLimit, int pingLimit) {
		this(invocationsLimit, pingLimit, DEFAULT_MAX_BUCKETS, DEFAULT_BUCKET_EXPIRY);
	}

	public RateLimitingFilter(int invocationsLimit, int pingLimit, long maxBuckets, Duration bucketExpiry) {
		this.pathLimits = Map.of(ThrottleConfiguration.INVOCATIONS_PATH, invocationsLimit,
				ThrottleConfiguration.PING_PATH, pingLimit);
		this.buckets = Caffeine.newBuilder().maximumSize(maxBuckets).expireAfterAccess(bucketExpiry).build();
	}

	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		var httpRequest = (HttpServletRequest) request;
		var httpResponse = (HttpServletResponse) response;

		var path = pathWithinApplication(httpRequest);
		if (!this.shouldApplyRateLimit(path)) {
			chain.doFilter(request, response);
			return;
		}

		var bucket = this.getBucket(ClientKeys.of(httpRequest.getRemoteAddr()), path);
		if (bucket.tryConsume(1)) {
			chain.doFilter(request, response);
		}

		else {
			httpResponse.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
			httpResponse.setContentType(MediaType.APPLICATION_JSON_VALUE);
			httpResponse.setCharacterEncoding(UTF_8);
			httpResponse.getWriter().write(ERROR_RESPONSE);
		}
	}

	// The request URI is raw: "/invocations;x=1" and "/%69nvocations" reach the endpoint
	// but would not match. The servlet path and path info are decoded and normalized,
	// have
	// no path parameters and exclude the context path.
	private static String pathWithinApplication(HttpServletRequest request) {
		var servletPath = request.getServletPath();
		var pathInfo = request.getPathInfo();
		return ((servletPath != null) ? servletPath : "") + ((pathInfo != null) ? pathInfo : "");
	}

	private boolean shouldApplyRateLimit(String path) {
		var limit = this.pathLimits.get(path);
		return limit != null && limit > 0;
	}

	private Bucket getBucket(String clientId, String path) {
		var key = clientId + ':' + path;
		return this.buckets.get(key, (k) -> this.createBucket(path));
	}

	private Bucket createBucket(String path) {
		var limit = this.pathLimits.get(path);
		var bandwidth = Bandwidth.builder().capacity(limit).refillIntervally(limit, Duration.ofMinutes(1)).build();
		return Bucket.builder().addLimit(bandwidth).build();
	}

}
