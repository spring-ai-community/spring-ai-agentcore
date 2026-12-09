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

package org.springaicommunity.agentcore.evaluations;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.evaluations.client.AgentCoreEvaluationClient;
import org.springaicommunity.agentcore.evaluations.client.EvaluationEvent;
import org.springaicommunity.agentcore.evaluations.client.EvaluationResult;
import org.springaicommunity.agentcore.evaluations.client.ReferenceInputs;
import org.springaicommunity.agentcore.evaluations.client.SpanEventBuilder;
import reactor.core.publisher.Flux;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

/**
 * Advisor that evaluates agent responses using the AgentCore Evaluate API.
 *
 * <p>
 * Captures prompt/response pairs, builds OTel-compatible spans, and calls the Evaluate
 * API. Results are stored in the response context and optionally published via callbacks
 * and metrics.
 *
 * @author Andrei Shakirin
 */
public final class AgentCoreEvaluationAdvisor implements CallAdvisor, StreamAdvisor {

	private static final Logger logger = LoggerFactory.getLogger(AgentCoreEvaluationAdvisor.class);

	/**
	 * Context key under which evaluation results are stored on the response.
	 * <p>
	 * Reliable only when {@code async=false}. In async mode, the handler returns before
	 * the evaluation completes, so the key may not be populated by the time the caller
	 * reads {@code response.context()}. Prefer the callback or metrics channels in async
	 * mode.
	 * <p>
	 * Prefer {@link #resultsFrom(ChatClientResponse)} over reading this key directly: the
	 * accessor performs the type check that callers would otherwise have to express as an
	 * unchecked cast.
	 */
	public static final String EVALUATION_RESULTS_KEY = "agentcore.evaluation.results";

	/**
	 * Request context key for ground truth ({@link ReferenceInputs}) to evaluate the turn
	 * against, for example
	 * {@code .advisors((a) -> a.param(AgentCoreEvaluationAdvisor.REFERENCE_INPUTS_KEY, reference))}.
	 * Sent to every configured evaluator.
	 */
	public static final String REFERENCE_INPUTS_KEY = "agentcore.evaluation.reference-inputs";

	/**
	 * Extract the evaluation results stored on a chat response by this advisor.
	 * <p>
	 * Returns an empty list when the key is absent or the value is not a list of
	 * {@link EvaluationResult}. This is the type-safe replacement for an unchecked cast
	 * on {@link ChatClientResponse#context()}: any non-{@code EvaluationResult} entries
	 * are filtered out rather than triggering a {@code ClassCastException} at use site.
	 * <p>
	 * Reliable only when the advisor is configured with {@code async=false}; in async
	 * mode the handler may return before evaluation completes and this method may return
	 * an empty list even though evaluation will eventually populate the context.
	 * @param response the chat response to read from
	 * @return immutable list of evaluation results, never {@code null}
	 */
	public static List<EvaluationResult> resultsFrom(ChatClientResponse response) {
		Object value = response.context().get(EVALUATION_RESULTS_KEY);
		if (value instanceof List<?> list) {
			return list.stream().filter(EvaluationResult.class::isInstance).map(EvaluationResult.class::cast).toList();
		}
		return List.of();
	}

	private final AgentCoreEvaluationClient client;

	private final List<String> evaluatorIds;

	private final boolean async;

	private final double sampleRate;

	private final AgentCoreEvaluationMetrics metrics;

	private final Consumer<EvaluationEvent> callback;

	private final int order;

	private final Executor executor;

	private final boolean includeHistory;

	private final double passThreshold;

	/**
	 * Shared default executor used when the caller does not supply one. A single fixed
	 * pool of daemon platform threads is kept for the JVM lifetime so that manually
	 * constructed advisors do not each leak their own executor. Sized for blocking
	 * Bedrock I/O; a platform-thread pool (instead of virtual threads) keeps the Java 17
	 * baseline. Production setups should inject a managed executor via the builder.
	 */
	private static final AtomicInteger DEFAULT_THREAD_COUNTER = new AtomicInteger();

	private static final Executor DEFAULT_EXECUTOR = Executors
		.newFixedThreadPool(AgentCoreEvaluationProperties.DEFAULT_EXECUTOR_POOL_SIZE, (runnable) -> {
			Thread thread = new Thread(runnable,
					"agentcore-evaluation-default-" + DEFAULT_THREAD_COUNTER.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		});

	private AgentCoreEvaluationAdvisor(Builder builder) {
		this.client = builder.client;
		this.evaluatorIds = builder.evaluatorIds;
		this.async = builder.async;
		this.sampleRate = builder.sampleRate;
		this.metrics = builder.metrics;
		this.callback = builder.callback;
		this.order = builder.order;
		this.executor = (builder.executor != null) ? builder.executor : DEFAULT_EXECUTOR;
		this.includeHistory = builder.includeHistory;
		this.passThreshold = builder.passThreshold;
	}

	public static Builder builder(AgentCoreEvaluationClient client) {
		return new Builder(client);
	}

	@Override
	public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
		ChatClientResponse response = chain.nextCall(request);

		// Inside the tool loop, a response that asks for tool calls is an intermediate
		// round: the turn is evaluated once, on its final answer.
		if (!hasToolCalls(response) && this.shouldSample()) {
			this.runEvaluation(request, response);
		}

		return response;
	}

	@Override
	public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
		// Decide once, up-front, whether this turn is sampled. Chunks pass through
		// untouched so streaming to the caller is preserved; text is accumulated on the
		// side and the evaluation is triggered on completion.
		boolean sampled = this.shouldSample();
		StringBuilder text = (sampled) ? new StringBuilder() : null;
		AtomicReference<ChatClientResponse> last = new AtomicReference<>();
		AtomicBoolean toolRound = new AtomicBoolean();

		return chain.nextStream(request).doOnNext((chunk) -> {
			last.set(chunk);
			if (hasToolCalls(chunk)) {
				toolRound.set(true);
			}
			if (sampled) {
				String t = this.extractAssistantResponse(chunk);
				if (t != null) {
					text.append(t);
				}
			}
		}).doOnComplete(() -> {
			if (sampled && !toolRound.get() && last.get() != null) {
				this.runEvaluation(request, this.aggregated(last.get(), text.toString()));
			}
		});
	}

	private static boolean hasToolCalls(ChatClientResponse response) {
		return response.chatResponse() != null && response.chatResponse().hasToolCalls();
	}

	private ChatClientResponse aggregated(ChatClientResponse last, String text) {
		ChatResponse chat = new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
		return ChatClientResponse.builder().chatResponse(chat).context(last.context()).build();
	}

	private boolean shouldSample() {
		return this.sampleRate >= 1.0 || ThreadLocalRandom.current().nextDouble() < this.sampleRate;
	}

	private void runEvaluation(ChatClientRequest request, ChatClientResponse response) {
		String sessionId = this.extractSessionId(request);
		String traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 32);

		if (this.async) {
			// The pool thread builds the spans, submits one task per
			// evaluator and returns without waiting for them. A pool thread
			// that waits for tasks queued to its own pool deadlocks the pool
			// once every thread does it.
			CompletableFuture.supplyAsync(() -> this.buildSpans(request, response, traceId, sessionId), this.executor)
				.thenCompose((spans) -> (spans != null)
						? this.evaluateAsync(response, sessionId, traceId, spans, referenceInputs(request))
						: CompletableFuture.completedFuture(null))
				.exceptionally((ex) -> {
					this.recordFailure(sessionId, unwrap(ex));
					return null;
				});
			return;
		}
		try {
			List<Map<String, Object>> spans = this.buildSpans(request, response, traceId, sessionId);
			if (spans == null) {
				return;
			}
			Instant start = Instant.now();
			// Run all configured evaluators in parallel on the advisor's executor
			List<EvaluationResult> results = this.client.evaluateAll(this.evaluatorIds, spans, referenceInputs(request),
					this.executor);
			this.publish(response, sessionId, traceId, results, Duration.between(start, Instant.now()));
		}
		catch (Exception ex) {
			this.recordFailure(sessionId, ex);
		}
	}

	private CompletableFuture<Void> evaluateAsync(ChatClientResponse response, String sessionId, String traceId,
			List<Map<String, Object>> spans, ReferenceInputs referenceInputs) {
		Instant start = Instant.now();
		return this.client.evaluateAllAsync(this.evaluatorIds, spans, referenceInputs, this.executor)
			.thenAccept((results) -> this.publish(response, sessionId, traceId, results,
					Duration.between(start, Instant.now())));
	}

	private static ReferenceInputs referenceInputs(ChatClientRequest request) {
		return (request.context().get(REFERENCE_INPUTS_KEY) instanceof ReferenceInputs reference) ? reference : null;
	}

	private List<Map<String, Object>> buildSpans(ChatClientRequest request, ChatClientResponse response, String traceId,
			String sessionId) {
		String userPrompt = this.extractUserPrompt(request);
		String assistantResponse = this.extractAssistantResponse(response);

		if (userPrompt == null || assistantResponse == null) {
			logger.debug("Skipping evaluation: missing prompt or response");
			return null;
		}

		// Build OTel-compatible spans and events
		SpanEventBuilder spans = SpanEventBuilder.agentInvocation(traceId, sessionId)
			.promptEvent(userPrompt)
			.completionEvent(assistantResponse)
			.modelId(this.extractModelId(response))
			.finishReason(this.extractFinishReason(response))
			.tokenUsage(this.extractInputTokens(response), this.extractOutputTokens(response))
			.history((this.includeHistory) ? this.extractHistory(request) : List.of());
		addToolCalls(request, spans);
		return spans.buildSessionSpans();
	}

	// Adds the tool calls of the current turn: the tool calls requested after the last
	// user message, with the results from the tool response messages. They are visible
	// because the advisor runs inside ToolCallingAdvisor's loop, which sends the turn's
	// tool calls and responses with the final model call. Results are matched to calls by
	// id, in order: some providers return the same empty id for every call, and a
	// response may carry the call id without the tool name.
	private static void addToolCalls(ChatClientRequest request, SpanEventBuilder spans) {
		List<Message> all = request.prompt().getInstructions();
		int start = lastUserMessageIndex(all) + 1;
		// HashMap allows a null id, and LinkedList, unlike ArrayDeque, a null result.
		Map<String, Queue<String>> results = new HashMap<>();
		for (int i = start; i < all.size(); i++) {
			if (all.get(i) instanceof ToolResponseMessage toolResponses) {
				for (ToolResponseMessage.ToolResponse toolResponse : toolResponses.getResponses()) {
					results.computeIfAbsent(toolResponse.id(), (id) -> new LinkedList<>())
						.add(toolResponse.responseData());
				}
			}
		}
		for (int i = start; i < all.size(); i++) {
			if (all.get(i) instanceof AssistantMessage assistant && assistant.hasToolCalls()) {
				for (AssistantMessage.ToolCall toolCall : assistant.getToolCalls()) {
					Queue<String> callResults = results.get(toolCall.id());
					spans.toolCall(toolCall.id(), toolCall.name(), toolCall.arguments(),
							(callResults != null) ? callResults.poll() : null);
				}
			}
		}
	}

	private static int lastUserMessageIndex(List<Message> messages) {
		for (int i = messages.size() - 1; i >= 0; i--) {
			if (messages.get(i) instanceof UserMessage) {
				return i;
			}
		}
		return -1;
	}

	private void publish(ChatClientResponse response, String sessionId, String traceId, List<EvaluationResult> results,
			Duration latency) {
		// Record metrics
		if (this.metrics != null) {
			for (EvaluationResult r : results) {
				String evaluatorId = (r.evaluatorId() != null) ? r.evaluatorId() : "unknown";
				if (r.isError()) {
					this.metrics.recordError(evaluatorId, r.errorCode());
				}
				else {
					this.metrics.record(evaluatorId, r, latency);
				}
			}
		}

		// Store results in response context
		response.context().put(EVALUATION_RESULTS_KEY, results);

		// Invoke callback
		if (this.callback != null) {
			EvaluationEvent event = new EvaluationEvent(sessionId, traceId, results, Instant.now(), latency,
					this.passThreshold);
			this.callback.accept(event);
		}

		logger.debug("Evaluation completed: {} results for session {}", results.size(), sessionId);
	}

	private static Throwable unwrap(Throwable ex) {
		return (ex instanceof CompletionException && ex.getCause() != null) ? ex.getCause() : ex;
	}

	private void recordFailure(String sessionId, Throwable ex) {
		logger.error("Evaluation failed for session {}: {}", sessionId, ex.getMessage());
		if (this.metrics != null) {
			for (String evaluatorId : this.evaluatorIds) {
				this.metrics.recordError(evaluatorId, ex.getClass().getSimpleName());
			}
		}
	}

	private String extractSessionId(ChatClientRequest request) {
		Object sessionId = request.context().get("sessionId");
		if (sessionId != null) {
			return sessionId.toString();
		}
		Object conversationId = request.context().get("conversationId");
		if (conversationId != null) {
			return conversationId.toString();
		}
		Object chatMemoryConversationId = request.context().get(ChatMemory.CONVERSATION_ID);
		if (chatMemoryConversationId != null) {
			return chatMemoryConversationId.toString();
		}
		return UUID.randomUUID().toString();
	}

	private String extractUserPrompt(ChatClientRequest request) {
		List<Message> all = request.prompt().getInstructions();
		// Use the last UserMessage — in multi-turn chats with ChatMemory, earlier
		// UserMessages are prior turns. Consistent with extractHistory's exclusion.
		for (int i = all.size() - 1; i >= 0; i--) {
			if (all.get(i) instanceof UserMessage) {
				return all.get(i).getText();
			}
		}
		return null;
	}

	/**
	 * Convert the messages in {@code request.prompt().getInstructions()} before the final
	 * {@code UserMessage}, which is emitted separately as the current user prompt, into
	 * the ADOT body-message shape so they can be attached to {@code input.messages}.
	 * System messages and prior user/assistant/tool messages (spliced in by a
	 * {@code ChatMemory} advisor) are included. The current turn's tool calls and
	 * responses come after the final {@code UserMessage} and are emitted as tool spans
	 * instead.
	 * @param request the chat client request whose prompt history is being extracted
	 * @return body-message entries for prior history (excluding the trailing user prompt)
	 */
	private List<Map<String, Object>> extractHistory(ChatClientRequest request) {
		List<Message> all = request.prompt().getInstructions();
		int lastUserIdx = lastUserMessageIndex(all);
		// Messages after the last user message are the current turn's tool calls and
		// responses; they are emitted as tool spans, not as history.
		int end = (lastUserIdx >= 0) ? lastUserIdx : all.size();
		List<Map<String, Object>> out = new ArrayList<>();
		for (int i = 0; i < end; i++) {
			Message msg = all.get(i);
			if (msg instanceof SystemMessage sm) {
				out.add(Map.of("role", "system", "content", sm.getText()));
			}
			else if (msg instanceof UserMessage um) {
				out.add(Map.of("role", "user", "content", um.getText()));
			}
			else if (msg instanceof AssistantMessage am) {
				String text = am.getText();
				out.add(Map.of("role", "assistant", "content", (text != null) ? text : ""));
			}
			else if (msg instanceof ToolResponseMessage trm) {
				for (ToolResponseMessage.ToolResponse tr : trm.getResponses()) {
					out.add(Map.of("role", "tool", "content", Map.of("name", tr.name(), "result", tr.responseData())));
				}
			}
		}
		return out;
	}

	// ChatResponse.getResult() is declared non-null by Spring AI's @NonNullApi package
	// annotation but returns null when the generations list is empty. The guard below
	// is deliberate runtime defence against that contract-vs-source mismatch; the
	// suppression silences the false "always true" analyser warning.
	@SuppressWarnings("ConstantConditions")
	private String extractAssistantResponse(ChatClientResponse response) {
		if (response.chatResponse() == null || response.chatResponse().getResult() == null) {
			return null;
		}
		Message output = response.chatResponse().getResult().getOutput();
		return (output instanceof AssistantMessage) ? output.getText() : null;
	}

	private String extractModelId(ChatClientResponse response) {
		if (response.chatResponse() == null) {
			return null;
		}
		String model = response.chatResponse().getMetadata().getModel();
		return (model != null && !model.isBlank()) ? model : null;
	}

	// ChatResponse.getResult() is declared non-null but returns null when generations
	// is empty (same contract-vs-source mismatch as extractAssistantResponse above).
	@SuppressWarnings("ConstantConditions")
	private String extractFinishReason(ChatClientResponse response) {
		if (response.chatResponse() == null || response.chatResponse().getResult() == null) {
			return null;
		}
		String reason = response.chatResponse().getResult().getMetadata().getFinishReason();
		return (reason != null && !reason.isBlank()) ? reason : null;
	}

	private Integer extractInputTokens(ChatClientResponse response) {
		if (response.chatResponse() == null) {
			return null;
		}
		return response.chatResponse().getMetadata().getUsage().getPromptTokens();
	}

	private Integer extractOutputTokens(ChatClientResponse response) {
		if (response.chatResponse() == null) {
			return null;
		}
		return response.chatResponse().getMetadata().getUsage().getCompletionTokens();
	}

	@Override
	public String getName() {
		return "AgentCoreEvaluationAdvisor";
	}

	@Override
	public int getOrder() {
		return this.order;
	}

	public static final class Builder {

		private final AgentCoreEvaluationClient client;

		private List<String> evaluatorIds = List.of("Builtin.Helpfulness");

		private boolean async = true;

		private double sampleRate = 1.0;

		private AgentCoreEvaluationMetrics metrics;

		private Consumer<EvaluationEvent> callback;

		private int order = 1000; // Run after most advisors

		private Executor executor;

		private boolean includeHistory = false;

		private double passThreshold = EvaluationResult.DEFAULT_PASS_THRESHOLD;

		private Builder(AgentCoreEvaluationClient client) {
			Objects.requireNonNull(client, "AgentCoreEvaluationClient is required");
			this.client = client;
		}

		public Builder evaluatorIds(List<String> evaluatorIds) {
			this.evaluatorIds = evaluatorIds;
			return this;
		}

		public Builder async(boolean async) {
			this.async = async;
			return this;
		}

		public Builder sampleRate(double sampleRate) {
			// NaN would disable sampling silently; treat it like an unset rate
			this.sampleRate = (Double.isNaN(sampleRate)) ? 1.0 : Math.max(0.0, Math.min(1.0, sampleRate));
			return this;
		}

		public Builder metrics(AgentCoreEvaluationMetrics metrics) {
			this.metrics = metrics;
			return this;
		}

		public Builder callback(Consumer<EvaluationEvent> callback) {
			this.callback = callback;
			return this;
		}

		public Builder order(int order) {
			this.order = order;
			return this;
		}

		public Builder executor(Executor executor) {
			this.executor = executor;
			return this;
		}

		public Builder includeHistory(boolean includeHistory) {
			this.includeHistory = includeHistory;
			return this;
		}

		/**
		 * Score at or above which a result counts as passing in
		 * {@link EvaluationEvent#allPassing()}.
		 * @param passThreshold the minimum passing score, between 0.0 and 1.0
		 * @return this builder
		 * @throws IllegalArgumentException if the threshold is outside 0.0-1.0 or NaN
		 */
		public Builder passThreshold(double passThreshold) {
			if (!(passThreshold >= 0.0 && passThreshold <= 1.0)) {
				throw new IllegalArgumentException("passThreshold must be between 0.0 and 1.0, was " + passThreshold);
			}
			this.passThreshold = passThreshold;
			return this;
		}

		public AgentCoreEvaluationAdvisor build() {
			return new AgentCoreEvaluationAdvisor(this);
		}

	}

}
