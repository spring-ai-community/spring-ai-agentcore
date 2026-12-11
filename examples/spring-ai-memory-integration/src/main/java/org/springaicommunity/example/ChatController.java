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
package org.springaicommunity.example;

import java.util.Comparator;
import java.util.List;

import org.springaicommunity.agentcore.memory.longterm.AgentCoreLongTermMemoryAdvisor;
import org.springaicommunity.agentcore.memory.session.AgentCoreSessionMemory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChatController {

	/**
	 * Session id passed via {@link SessionMemoryAdvisor#SESSION_ID_CONTEXT_KEY}, in the
	 * {@code "userId:sessionSuffix"} format: {@code "testActor"} is the user id (the
	 * AgentCore actor) and {@code "testSession"} the session.
	 *
	 * <p>
	 * <strong>Security.</strong> This example hardcodes the id for brevity. In a real
	 * application, build the user id from the authenticated principal, never from
	 * unvalidated request input: a caller who controls the session id chooses whose
	 * memory they read.
	 */
	private static final String SESSION_ID = "testActor:testSession";

	private final ChatClient chatClient;

	private final AgentCoreSessionMemory sessionMemory;

	private final SessionService sessionService;

	public ChatController(ChatClient.Builder chatClientBuilder, AgentCoreSessionMemory sessionMemory,
			SessionService sessionService) {
		this.sessionMemory = sessionMemory;
		this.sessionService = sessionService;
		this.chatClient = chatClientBuilder.build();

		// NOTE: the short-term memory events are cleared on startup so the example
		// always runs from a clean initial state.
		sessionService.delete(SESSION_ID);
	}

	@PostMapping("/api/short")
	public ChatResponse shortChat(@RequestBody ChatRequest request) {
		String response = this.chatClient.prompt()
			.user(request.message())
			.advisors(this.sessionMemory.shortTermMemoryAdvisor)
			.advisors(a -> a.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, SESSION_ID))
			.call()
			.content();

		return new ChatResponse(response);
	}

	@PostMapping("/api/long")
	public ChatResponse longChat(@RequestBody ChatRequest request) {
		String response = this.chatClient.prompt()
			.user(request.message())
			.advisors(this.sessionMemory.advisors)
			.advisors(a -> a.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, SESSION_ID))
			.call()
			.content();

		return new ChatResponse(response);
	}

	@GetMapping("/api/history")
	public List<Message> getHistory() {
		return this.sessionService.getMessages(SESSION_ID);
	}

	@DeleteMapping("/api/history")
	public void clearHistory() {
		this.sessionService.delete(SESSION_ID);
	}

	/**
	 * Lists the long-term memory advisors wired up by the module, in retrieval order.
	 * Useful to verify that auto-discovery (or explicit config) picked up the strategies
	 * you expect. Does not fetch records — the LTM advisors themselves fetch per request
	 * and log a line like {@code "Enriched prompt with N records for strategy X"} at
	 * INFO when they find data.
	 */
	@GetMapping("/api/ltm/strategies")
	public List<StrategyInfo> getLtmStrategies() {
		return this.sessionMemory.longTermMemoryAdvisors.stream()
			.sorted(Comparator.comparingInt(AgentCoreLongTermMemoryAdvisor::getOrder))
			.map(a -> new StrategyInfo(a.getName(), a.getOrder()))
			.toList();
	}

	public record ChatRequest(String message) {
	}

	public record ChatResponse(String response) {
	}

	public record StrategyInfo(String name, int order) {
	}

}
