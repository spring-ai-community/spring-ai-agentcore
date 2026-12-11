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

package org.springaicommunity.agentcore.memory.shortterm;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.memory.AgentCoreMemoryConversationIdParser;
import org.springaicommunity.agentcore.memory.AgentCoreMemoryException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.model.Content;
import software.amazon.awssdk.services.bedrockagentcore.model.Conversational;
import software.amazon.awssdk.services.bedrockagentcore.model.CreateEventRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.DeleteEventRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.Event;
import software.amazon.awssdk.services.bedrockagentcore.model.ListEventsRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.PayloadType;
import software.amazon.awssdk.services.bedrockagentcore.model.Role;

import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

/**
 * ChatMemoryRepository implementation for Amazon Bedrock AgentCore Memory.
 *
 * <p>
 * This implementation uses eventId-based delta detection to save only new messages,
 * avoiding duplication in AgentCore events. Each message's metadata contains the eventId
 * of the AgentCore event it was saved in, allowing efficient delta calculation.
 * </p>
 *
 * <p>
 * Key behaviors:
 * </p>
 * <ul>
 * <li>findByConversationId: Returns messages with eventId in metadata for tracking</li>
 * <li>saveAll: Only saves messages without eventId (new messages)</li>
 * <li>After save: Marks saved messages with the returned eventId</li>
 * </ul>
 *
 * @author Maximilian Schellhorn
 * @deprecated since 2.2.0, for removal in 3.0.0. Prefer the Spring AI Session API stack
 * backed by
 * {@link org.springaicommunity.agentcore.memory.session.AgentCoreSessionRepository}, the
 * default. Since 2.5.0 this repository is only auto-configured with
 * {@code agentcore.memory.chat-memory.enabled=true}. The old ChatMemory-facing APIs are
 * scheduled to be removed in the next major release (3.0.0), tracking upstream Spring
 * AI's ChatMemory deprecation. See issue #152.
 */
@Deprecated(since = "2.2.0", forRemoval = true)
public class AgentCoreShortTermMemoryRepository implements ChatMemoryRepository {

	private static final Logger logger = LoggerFactory.getLogger(AgentCoreShortTermMemoryRepository.class);

	/**
	 * Metadata key for storing the AgentCore eventId in message metadata. Used for delta
	 * detection - messages with this key have already been saved.
	 */
	public static final String EVENT_ID_METADATA_KEY = "agentcore.eventId";

	private final BedrockAgentCoreClient client;

	private final String memoryId;

	private final Integer totalEventsLimit;

	private final String defaultSession;

	private final int pageSize;

	private final boolean ignoreUnknownRoles;

	public AgentCoreShortTermMemoryRepository(String memoryId, BedrockAgentCoreClient client, Integer totalEventsLimit,
			String defaultSession, int pageSize, boolean ignoreUnknownRoles) {
		this.memoryId = this.validateMemoryId(memoryId);
		this.client = client;
		this.totalEventsLimit = totalEventsLimit;
		this.defaultSession = defaultSession;
		this.pageSize = pageSize;
		this.ignoreUnknownRoles = ignoreUnknownRoles;
	}

	@Override
	public List<String> findConversationIds() {
		throw new UnsupportedOperationException();
	}

	@Override
	public List<Message> findByConversationId(String conversationId) {
		this.validateConversationId(conversationId);
		logger.debug("Finding messages for conversation: {}", conversationId);

		try {
			var actorAndSession = this.actorAndSession(conversationId);
			var allEvents = this.fetchAllEvents(actorAndSession);

			var messages = allEvents.stream().flatMap((event) -> {
				String eventId = event.eventId();
				return event.payload().stream().<Message>map((payload) -> switch (payload.conversational().role()) {
					case ASSISTANT -> this.createAssistantMessage(payload, eventId);
					case USER -> this.createUserMessage(payload, eventId);
					default -> {
						if (this.ignoreUnknownRoles) {
							logger.warn("Ignoring unknown role: {}", payload.conversational().role());
							yield null;
						}
						else {
							Role role = payload.conversational().role();
							throw new IllegalStateException("Unsupported role: " + role);
						}
					}
				});
			}).filter(Objects::nonNull).collect(Collectors.toList());

			logger.debug("Retrieved {} messages for conversation: {}", messages.size(), conversationId);
			return messages;
		}
		catch (SdkException ex) {
			logger.error("Failed to retrieve messages for conversation: {}", conversationId, ex);
			throw new AgentCoreMemoryException.RetrievalException(
					"Failed to retrieve messages for conversation: " + conversationId, ex);
		}
	}

	/**
	 * Create AssistantMessage with eventId in metadata for delta tracking.
	 * @param payload the AgentCore payload
	 * @param eventId the AgentCore event id, or {@code null} for unsaved messages
	 * @return assistant message with eventId in its metadata
	 */
	private AssistantMessage createAssistantMessage(PayloadType payload, String eventId) {
		return AssistantMessage.builder()
			.content(payload.conversational().content().text())
			.properties((eventId != null) ? Map.of(EVENT_ID_METADATA_KEY, eventId) : Map.of())
			.build();
	}

	/**
	 * Create UserMessage with eventId in metadata for delta tracking.
	 * @param payload the AgentCore payload
	 * @param eventId the AgentCore event id, or {@code null} for unsaved messages
	 * @return user message with eventId in its metadata
	 */
	private UserMessage createUserMessage(PayloadType payload, String eventId) {
		return UserMessage.builder()
			.text(payload.conversational().content().text())
			.metadata((eventId != null) ? Map.of(EVENT_ID_METADATA_KEY, eventId) : Map.of())
			.build();
	}

	private List<Event> fetchAllEvents(AgentCoreMemoryConversationIdParser.ActorAndSession actorAndSession) {
		var allEvents = new ArrayList<Event>();
		try {
			this.forEachEventPage(actorAndSession, true, true, allEvents::addAll);
			// AgentCore returns events in descending order (newest first),
			// reverse to chronological order for LLM context
			Collections.reverse(allEvents);
			return allEvents;
		}
		catch (SdkException ex) {
			logger.error("Failed to fetch events for actor: {}, session: {}", actorAndSession.actor(),
					actorAndSession.session(), ex);
			throw new AgentCoreMemoryException.RetrievalException("Failed to fetch events", ex);
		}
	}

	/**
	 * Save only new messages (delta) to AgentCore.
	 *
	 * <p>
	 * Messages that already have an eventId in their metadata have been saved before and
	 * are skipped. Only messages without eventId are saved as a new event.
	 * </p>
	 *
	 * <p>
	 * After successful save, the returned eventId is added to each saved message's
	 * metadata for future delta detection.
	 * </p>
	 */
	@Override
	public void saveAll(String conversationId, List<Message> messages) {
		this.validateConversationId(conversationId);
		if (messages == null || messages.isEmpty()) {
			logger.debug("No messages to save for conversation: {}", conversationId);
			return;
		}

		// Delta detection: filter to only new messages (no eventId in metadata)
		List<Message> delta = messages.stream()// .toList();
			.filter((m) -> m.getMetadata().get(EVENT_ID_METADATA_KEY) == null)
			.toList();

		if (delta.isEmpty()) {
			logger.debug("No new messages to save for conversation: {} (all {} messages already saved)", conversationId,
					messages.size());
			return;
		}

		logger.debug("Saving {} new messages (delta) for conversation: {} (total: {})", delta.size(), conversationId,
				messages.size());

		try {
			var actorAndSession = this.actorAndSession(conversationId);

			var payloads = delta.stream().map(this::buildPayloadType).filter(Objects::nonNull).toList();

			if (payloads.isEmpty()) {
				logger.debug("No valid payloads to save after filtering");
				return;
			}

			var createEventRequest = CreateEventRequest.builder()
				.memoryId(this.memoryId)
				.actorId(actorAndSession.actor())
				.sessionId(actorAndSession.session())
				.payload(payloads)
				.eventTimestamp(Instant.now())
				.build();

			var response = this.client.createEvent(createEventRequest);
			String eventId = response.event().eventId();

			// Mark saved messages with eventId for future delta detection
			delta.forEach((m) -> m.getMetadata().put(EVENT_ID_METADATA_KEY, eventId));

			logger.debug("Successfully saved {} messages as event {} for conversation: {}", delta.size(), eventId,
					conversationId);
		}
		catch (SdkException ex) {
			logger.error("Failed to save messages for conversation: {}", conversationId, ex);
			throw new AgentCoreMemoryException.StorageException(
					"Failed to save messages for conversation: " + conversationId, ex);
		}
	}

	private PayloadType buildPayloadType(Message message) {
		Role role;

		if (message instanceof AssistantMessage) {
			role = Role.ASSISTANT;
		}
		else if (message instanceof UserMessage) {
			role = Role.USER;
		}
		else {
			if (this.ignoreUnknownRoles) {
				logger.warn("Ignoring unknown message type: {}", message.getClass().getSimpleName());
				return null;
			}
			else {
				throw new IllegalStateException("Unsupported message type: " + message.getClass().getSimpleName());
			}
		}

		if (message.getText() == null || message.getText().isBlank()) {
			logger.debug("Skipping empty-text message for role {}: {}", role, message.getClass().getSimpleName());
			return null;
		}

		var content = Content.builder().text(message.getText()).build();
		var conversational = Conversational.builder().content(content).role(role).build();
		return PayloadType.builder().conversational(conversational).build();
	}

	@Override
	public void deleteByConversationId(String conversationId) {
		this.validateConversationId(conversationId);
		logger.debug("Deleting conversation: {}", conversationId);

		try {
			var actorAndSession = this.actorAndSession(conversationId);
			var deleted = new AtomicInteger();
			this.forEachEventPage(actorAndSession, false, false, (page) -> page.forEach((event) -> {
				this.client.deleteEvent(DeleteEventRequest.builder()
					.memoryId(this.memoryId)
					.actorId(actorAndSession.actor())
					.sessionId(actorAndSession.session())
					.eventId(event.eventId())
					.build());
				deleted.incrementAndGet();
			}));
			logger.debug("Successfully deleted {} events for conversation: {}", deleted.get(), conversationId);
		}
		catch (SdkException ex) {
			logger.error("Failed to delete conversation: {}", conversationId, ex);
			throw new AgentCoreMemoryException.StorageException("Failed to delete conversation: " + conversationId, ex);
		}
	}

	/**
	 * Iterate all events for a conversation page by page. Centralizes pagination so
	 * callers decide whether to include payloads and whether to honor
	 * {@link #totalEventsLimit} (retrieval respects the limit; delete must not).
	 * @param actorAndSession the parsed actor/session pair
	 * @param includePayloads whether to fetch event payloads
	 * @param respectLimit whether to honor {@link #totalEventsLimit}
	 * @param handler callback invoked once per fetched page
	 */
	private void forEachEventPage(AgentCoreMemoryConversationIdParser.ActorAndSession actorAndSession,
			boolean includePayloads, boolean respectLimit, Consumer<List<Event>> handler) {
		var nextToken = (String) null;
		int requestPageSize = (respectLimit && this.totalEventsLimit != null)
				? Math.min(this.pageSize, this.totalEventsLimit) : this.pageSize;
		int seen = 0;

		do {
			var requestBuilder = ListEventsRequest.builder()
				.actorId(actorAndSession.actor())
				.sessionId(actorAndSession.session())
				.memoryId(this.memoryId)
				.includePayloads(includePayloads)
				.maxResults(requestPageSize);
			if (nextToken != null) {
				requestBuilder.nextToken(nextToken);
			}

			var response = this.client.listEvents(requestBuilder.build());
			var page = response.events();

			if (respectLimit && this.totalEventsLimit != null && seen + page.size() > this.totalEventsLimit) {
				page = page.subList(0, this.totalEventsLimit - seen);
			}
			handler.accept(page);
			seen += page.size();
			nextToken = response.nextToken();

			if (respectLimit && this.totalEventsLimit != null && seen >= this.totalEventsLimit) {
				break;
			}
		}
		while (nextToken != null);
	}

	AgentCoreMemoryConversationIdParser.ActorAndSession actorAndSession(String conversationId) {
		AgentCoreMemoryConversationIdParser.ActorAndSession parsed = AgentCoreMemoryConversationIdParser
			.parse(conversationId, this.defaultSession);
		// Fail before calling AgentCore, which never accepts such an actor id, as the
		// session repository does
		if (parsed.actor().isEmpty()) {
			throw new IllegalArgumentException("conversationId '" + conversationId
					+ "' has an empty actor segment; expected 'actorId' or 'actorId:sessionId'");
		}
		if (AgentCoreMemoryConversationIdParser.hasBlankPart(parsed.actor())) {
			throw new IllegalArgumentException("conversationId '" + conversationId + "': "
					+ AgentCoreMemoryConversationIdParser.BLANK_ACTOR_PART_MESSAGE);
		}
		return parsed;
	}

	private String validateMemoryId(String memoryId) {
		if (memoryId == null || memoryId.trim().isEmpty()) {
			throw new IllegalArgumentException("MemoryId cannot be null or empty");
		}
		return memoryId;
	}

	private void validateConversationId(String conversationId) {
		if (conversationId == null || conversationId.trim().isEmpty()) {
			throw new IllegalArgumentException("ConversationId cannot be null or empty");
		}
	}

}
