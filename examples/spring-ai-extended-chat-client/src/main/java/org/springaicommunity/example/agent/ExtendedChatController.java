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
package org.springaicommunity.example.agent;

import org.springaicommunity.agentcore.annotation.AgentCoreInvocation;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springaicommunity.agentcore.memory.AgentCoreMemoryConversationIdParser;
import org.springaicommunity.agentcore.memory.session.AgentCoreSessionRepositoryAutoConfiguration;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class ExtendedChatController {

	private static final String AUTHORIZATION_HEADER = "Authorization";
	private static final String BEARER_PREFIX = "Bearer ";
	private static final String ANONYMOUS_USER = "ANONYMOUS_USER";

	private final ChatClient chatClient;
	private final SessionService sessionService;
	private final JwtUtil jwtUtil;

	public ExtendedChatController(ChatClient.Builder chatClientBuilder, 
								  SessionService sessionService,
								  JwtUtil jwtUtil) {
		this.jwtUtil = jwtUtil;
		this.sessionService = sessionService;

		// Sends the last 10 events of the session to the model, extended to the start
		// of their turn.
		SessionMemoryAdvisor sessionMemoryAdvisor = SessionMemoryAdvisor.builder(sessionService)
				.order(AgentCoreSessionRepositoryAutoConfiguration.SESSION_MEMORY_ADVISOR_ORDER)
				.eventFilter(EventFilter.lastN(10))
				.build();
		
		this.chatClient = chatClientBuilder
				.defaultTools(new DateTimeTools())
				.defaultAdvisors(sessionMemoryAdvisor)
				.build();
	}

	@AgentCoreInvocation
	public Map<String, Object> handleChat(Map<String, Object> request, AgentCoreContext context) {
		try {
			// Extract user identity from JWT token in Authorization header
			String userId = extractUserIdFromContext(context);
			String sessionId = context.getHeader(AgentCoreHeaders.SESSION_ID);
			
			// Create conversation ID from user and session. The session id header is
			// client-chosen: of() rejects a ':' in it, which would otherwise move the
			// split point into the user id and reach another user's memory.
			String conversationId = AgentCoreMemoryConversationIdParser.of(userId, sessionId);
			
			String message = (String) request.get("prompt");
			if (message == null) {
				message = (String) request.get("message");
			}
			
			if (message == null) {
				return Map.of(
					"error", "No message provided",
					"userId", userId,
					"sessionId", sessionId
				);
			}

			String response = chatClient.prompt()
				.user(message)
				.advisors(a -> a.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, conversationId))
				.call()
				.content();

			return Map.of(
				"response", response,
				"userId", userId,
				"sessionId", sessionId,
				"conversationId", conversationId,
				"messageCount", sessionService.getMessages(conversationId).size()
			);
			
		} catch (Exception e) {
			return Map.of(
				"error", "Failed to process chat: " + e.getMessage(),
				"sessionId", context.getHeader(AgentCoreHeaders.SESSION_ID)
			);
		}
	}

	private String extractUserIdFromContext(AgentCoreContext context) {
		// Get Authorization header
		String authHeader = context.getHeader(AUTHORIZATION_HEADER);
		
		if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
			String token = authHeader.substring(BEARER_PREFIX.length());
			String userId = jwtUtil.extractUserId(token);
			if (userId != null) {
				return userId;
			}
		}
		
		// Fallback to anonymous user if no user identity found
		return ANONYMOUS_USER;
	}
}
