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

package org.springaicommunity.agentcore.evaluations.client;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.model.Context;
import software.amazon.awssdk.services.bedrockagentcore.model.EvaluateRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.EvaluateResponse;
import software.amazon.awssdk.services.bedrockagentcore.model.EvaluationContent;
import software.amazon.awssdk.services.bedrockagentcore.model.EvaluationExpectedTrajectory;
import software.amazon.awssdk.services.bedrockagentcore.model.EvaluationInput;
import software.amazon.awssdk.services.bedrockagentcore.model.EvaluationReferenceInput;
import software.amazon.awssdk.services.bedrockagentcore.model.EvaluationResultContent;
import software.amazon.awssdk.services.bedrockagentcore.model.SpanContext;

/**
 * Client for the AgentCore Evaluate API.
 *
 * <p>
 * Wraps the BedrockAgentCoreClient to provide a simplified interface for evaluating agent
 * responses using built-in or custom evaluators.
 *
 * @author Andrei Shakirin
 */
public class AgentCoreEvaluationClient {

	private static final Logger logger = LoggerFactory.getLogger(AgentCoreEvaluationClient.class);

	private final BedrockAgentCoreClient client;

	public AgentCoreEvaluationClient(BedrockAgentCoreClient client) {
		this.client = client;
	}

	/**
	 * Evaluate session spans using the specified evaluator.
	 * @param evaluatorId the evaluator ID (e.g., "Builtin.Helpfulness")
	 * @param sessionSpans the spans in OTel-compatible format (from SpanEventBuilder)
	 * @return list of evaluation results
	 */
	public List<EvaluationResult> evaluate(String evaluatorId, List<Map<String, Object>> sessionSpans) {
		return this.evaluate(evaluatorId, sessionSpans, null);
	}

	/**
	 * Evaluate session spans against ground truth using the specified evaluator. The
	 * session and trace the ground truth applies to are read from the spans: the
	 * {@code session.id} attribute and the {@code traceId}.
	 * @param evaluatorId the evaluator ID (e.g., "Builtin.Correctness")
	 * @param sessionSpans the spans in OTel-compatible format (from SpanEventBuilder)
	 * @param referenceInputs the ground truth, or {@code null} for none
	 * @return list of evaluation results
	 * @throws IllegalArgumentException if ground truth is given but the spans carry no
	 * {@code session.id}, carry more than one distinct {@code session.id}, or an expected
	 * response is given for spans of more than one trace
	 */
	public List<EvaluationResult> evaluate(String evaluatorId, List<Map<String, Object>> sessionSpans,
			ReferenceInputs referenceInputs) {
		logger.debug("Evaluating with evaluator: {}, spans count: {}", evaluatorId, sessionSpans.size());
		if (logger.isTraceEnabled()) {
			logger.trace("Session spans: {}", sessionSpans);
		}

		List<Document> spanDocuments = convertToDocuments(sessionSpans);

		EvaluationInput evaluationInput = EvaluationInput.builder().sessionSpans(spanDocuments).build();

		EvaluateRequest.Builder request = EvaluateRequest.builder()
			.evaluatorId(evaluatorId)
			.evaluationInput(evaluationInput);
		if (referenceInputs != null && !referenceInputs.isEmpty()) {
			request.evaluationReferenceInputs(toReferenceInputs(referenceInputs, sessionSpans));
		}

		EvaluateResponse response = this.client.evaluate(request.build());

		return this.mapResults(response.evaluationResults());
	}

	/**
	 * Evaluate session spans using multiple evaluators concurrently.
	 * <p>
	 * Each evaluator runs as an independent task on the supplied {@code executor}.
	 * Per-evaluator exceptions are captured into result objects, so the returned list
	 * always contains one or more entries per evaluator regardless of failures.
	 * End-to-end latency is bounded by the slowest evaluator rather than the sum of all
	 * evaluator latencies.
	 * <p>
	 * <strong>Throughput trade-off:</strong> N evaluators issue N concurrent calls to the
	 * AgentCore service. With aggressive sample rates this can surface throttling sooner
	 * than running them one at a time. AWS SDK retry policies handle the retries, but
	 * callers running at high QPS should size {@code executor} accordingly.
	 * <p>
	 * Result ordering follows {@code evaluatorIds}: the entries from
	 * {@code evaluatorIds.get(0)} appear first, then those from
	 * {@code evaluatorIds.get(1)}, and so on. Concurrent execution does not interleave
	 * results.
	 * @param evaluatorIds list of evaluator IDs to run
	 * @param sessionSpans the spans in OTel-compatible format
	 * @param executor executor used to run evaluator calls; typically the fixed
	 * platform-thread pool wired by the auto-configuration
	 * @return list of evaluation results from all evaluators, in {@code evaluatorIds}
	 * order
	 */
	public List<EvaluationResult> evaluateAll(List<String> evaluatorIds, List<Map<String, Object>> sessionSpans,
			Executor executor) {
		return this.evaluateAll(evaluatorIds, sessionSpans, null, executor);
	}

	/**
	 * Like {@link #evaluateAll(List, List, Executor)}, with ground truth for every
	 * evaluator.
	 * @param evaluatorIds list of evaluator IDs to run
	 * @param sessionSpans the spans in OTel-compatible format
	 * @param referenceInputs the ground truth, or {@code null} for none
	 * @param executor executor used to run evaluator calls
	 * @return list of evaluation results from all evaluators, in {@code evaluatorIds}
	 * order
	 */
	public List<EvaluationResult> evaluateAll(List<String> evaluatorIds, List<Map<String, Object>> sessionSpans,
			ReferenceInputs referenceInputs, Executor executor) {
		return this.evaluateAllAsync(evaluatorIds, sessionSpans, referenceInputs, executor).join();
	}

	/**
	 * Non-blocking variant of {@link #evaluateAll}: submits one task per evaluator to
	 * {@code executor} and returns a future that completes when all of them are done. No
	 * thread waits for the evaluator calls, so this is safe to use from tasks that run on
	 * the same {@code executor}; calling the blocking {@link #evaluateAll} from such a
	 * task can deadlock a bounded pool.
	 * @param evaluatorIds list of evaluator IDs to run
	 * @param sessionSpans the spans in OTel-compatible format
	 * @param executor executor used to run evaluator calls
	 * @return future of the results from all evaluators, in {@code evaluatorIds} order
	 */
	public CompletableFuture<List<EvaluationResult>> evaluateAllAsync(List<String> evaluatorIds,
			List<Map<String, Object>> sessionSpans, Executor executor) {
		return this.evaluateAllAsync(evaluatorIds, sessionSpans, null, executor);
	}

	/**
	 * Like {@link #evaluateAllAsync(List, List, Executor)}, with ground truth for every
	 * evaluator.
	 * @param evaluatorIds list of evaluator IDs to run
	 * @param sessionSpans the spans in OTel-compatible format
	 * @param referenceInputs the ground truth, or {@code null} for none
	 * @param executor executor used to run evaluator calls
	 * @return future of the results from all evaluators, in {@code evaluatorIds} order
	 */
	public CompletableFuture<List<EvaluationResult>> evaluateAllAsync(List<String> evaluatorIds,
			List<Map<String, Object>> sessionSpans, ReferenceInputs referenceInputs, Executor executor) {
		if (evaluatorIds.isEmpty()) {
			return CompletableFuture.completedFuture(List.of());
		}
		List<CompletableFuture<List<EvaluationResult>>> futures = new ArrayList<>(evaluatorIds.size());
		for (String evaluatorId : evaluatorIds) {
			futures.add(CompletableFuture.supplyAsync(
					() -> this.evaluateWithErrorCapture(evaluatorId, sessionSpans, referenceInputs), executor));
		}
		// Per-task exceptions are captured inside evaluateWithErrorCapture, so the
		// futures fail only if the executor rejects a task. Results follow submission
		// order, not completion order.
		return CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0])).thenApply((ignored) -> {
			List<EvaluationResult> allResults = new ArrayList<>();
			for (CompletableFuture<List<EvaluationResult>> future : futures) {
				allResults.addAll(future.join());
			}
			return allResults;
		});
	}

	/**
	 * Run a single evaluator and convert any thrown exception into an error result. The
	 * resulting {@link EvaluationResult} carries an
	 * {@code errorCode}/{@code errorMessage} instead of a score so {@link #evaluateAll}
	 * never aborts because of a single evaluator failure.
	 * @param evaluatorId the evaluator to invoke
	 * @param sessionSpans the session spans payload
	 * @param referenceInputs the ground truth, or {@code null} for none
	 * @return per-evaluator results, with an error entry on failure
	 */
	private List<EvaluationResult> evaluateWithErrorCapture(String evaluatorId, List<Map<String, Object>> sessionSpans,
			ReferenceInputs referenceInputs) {
		try {
			return this.evaluate(evaluatorId, sessionSpans, referenceInputs);
		}
		catch (Exception ex) {
			logger.error("Evaluation failed for evaluator {}: {}", evaluatorId, ex.getMessage());
			return List.of(new EvaluationResult(evaluatorId, null, null, null, null, null,
					"ClientException:" + ex.getClass().getSimpleName(), ex.getMessage()));
		}
	}

	// Session-level ground truth (assertions, trajectory) and trace-level ground truth
	// (expected response) need different contexts, so they go into separate entries.
	private static List<EvaluationReferenceInput> toReferenceInputs(ReferenceInputs reference,
			List<Map<String, Object>> sessionSpans) {
		if (sessionSpans.stream().anyMatch(Objects::isNull)) {
			throw new IllegalArgumentException("Ground truth needs non-null spans");
		}
		List<String> sessionIds = sessionIds(sessionSpans);
		if (sessionIds.isEmpty()) {
			throw new IllegalArgumentException("Ground truth needs spans with a session.id attribute");
		}
		if (sessionIds.size() > 1) {
			throw new IllegalArgumentException(
					"Ground truth needs spans of one session, but got sessions " + sessionIds);
		}
		String sessionId = sessionIds.get(0);
		List<EvaluationReferenceInput> inputs = new ArrayList<>(2);
		if (!reference.assertions().isEmpty() || !reference.expectedToolNames().isEmpty()) {
			EvaluationReferenceInput.Builder session = EvaluationReferenceInput.builder()
				.context(context(sessionId, null));
			if (!reference.assertions().isEmpty()) {
				session.assertions(reference.assertions().stream().map(AgentCoreEvaluationClient::text).toList());
			}
			if (!reference.expectedToolNames().isEmpty()) {
				session.expectedTrajectory(
						EvaluationExpectedTrajectory.builder().toolNames(reference.expectedToolNames()).build());
			}
			inputs.add(session.build());
		}
		if (reference.expectedResponse() != null) {
			List<String> traceIds = traceIds(sessionSpans);
			if (traceIds.size() != 1) {
				throw new IllegalArgumentException(
						"An expected response needs spans of exactly one trace, found " + traceIds.size());
			}
			inputs.add(EvaluationReferenceInput.builder()
				.context(context(sessionId, traceIds.get(0)))
				.expectedResponse(text(reference.expectedResponse()))
				.build());
		}
		return inputs;
	}

	private static Context context(String sessionId, String traceId) {
		return Context.fromSpanContext(SpanContext.builder().sessionId(sessionId).traceId(traceId).build());
	}

	private static EvaluationContent text(String text) {
		return EvaluationContent.fromText(text);
	}

	private static List<String> sessionIds(List<Map<String, Object>> sessionSpans) {
		return sessionSpans.stream()
			.map((span) -> span.get("attributes"))
			.filter(Map.class::isInstance)
			.map(Map.class::cast)
			.map((attributes) -> attributes.get("session.id"))
			.filter(Objects::nonNull)
			.map(Object::toString)
			.distinct()
			.sorted()
			.toList();
	}

	private static List<String> traceIds(List<Map<String, Object>> sessionSpans) {
		return sessionSpans.stream()
			.map((span) -> span.get("traceId"))
			.filter(Objects::nonNull)
			.map(Object::toString)
			.distinct()
			.toList();
	}

	private static List<Document> convertToDocuments(List<Map<String, Object>> spans) {
		List<Document> documents = new ArrayList<>(spans.size());
		for (Map<String, Object> span : spans) {
			documents.add(mapToDocument(span));
		}
		return documents;
	}

	private static Document mapToDocument(Object value) {
		if (value == null) {
			return Document.fromNull();
		}
		if (value instanceof String s) {
			return Document.fromString(s);
		}
		if (value instanceof Boolean b) {
			return Document.fromBoolean(b);
		}
		if (value instanceof Integer i) {
			return Document.fromNumber(i);
		}
		if (value instanceof Long l) {
			return Document.fromNumber(l);
		}
		if (value instanceof Double d) {
			return Document.fromNumber(d);
		}
		if (value instanceof Float f) {
			return Document.fromNumber(f);
		}
		if (value instanceof BigDecimal bd) {
			return Document.fromNumber(bd);
		}
		if (value instanceof BigInteger bi) {
			return Document.fromNumber(bi);
		}
		if (value instanceof Number n) {
			return Document.fromNumber(n.toString());
		}
		if (value instanceof List<?> list) {
			List<Document> docs = new ArrayList<>(list.size());
			for (Object item : list) {
				docs.add(mapToDocument(item));
			}
			return Document.fromList(docs);
		}
		if (value instanceof Map<?, ?> map) {
			Map<String, Document> docMap = new HashMap<>(map.size());
			map.forEach((k, v) -> docMap.put(k.toString(), mapToDocument(v)));
			return Document.fromMap(docMap);
		}
		return Document.fromString(value.toString());
	}

	private List<EvaluationResult> mapResults(List<EvaluationResultContent> results) {
		List<EvaluationResult> mapped = new ArrayList<>();
		for (EvaluationResultContent result : results) {
			if (result == null) {
				logger.warn("Skipping null evaluation result entry");
				continue;
			}
			logger.debug(
					"API result - evaluatorId: {}, value: {}, label: {}, explanation: {}, "
							+ "errorCode: {}, errorMessage: {}",
					result.evaluatorId(), result.value(), result.label(), result.explanation(), result.errorCode(),
					result.errorMessage());

			Integer inputTokens = null;
			Integer outputTokens = null;
			if (result.tokenUsage() != null) {
				inputTokens = result.tokenUsage().inputTokens();
				outputTokens = result.tokenUsage().outputTokens();
			}

			EvaluationResult.Builder mappedResult = EvaluationResult.builder()
				.evaluatorId(result.evaluatorId())
				.score(result.value())
				.label(result.label())
				.explanation(result.explanation())
				.inputTokens(inputTokens)
				.outputTokens(outputTokens)
				.errorCode(result.errorCode())
				.errorMessage(result.errorMessage())
				.evaluatorArn(result.evaluatorArn())
				.evaluatorName(result.evaluatorName())
				.evaluationDimensionName(result.evaluationDimensionName());
			if (result.hasIgnoredReferenceInputFields()) {
				List<String> ignoredFields = result.ignoredReferenceInputFields();
				if (ignoredFields != null && ignoredFields.stream().anyMatch(Objects::isNull)) {
					logger.warn("Dropping null entries from ignoredReferenceInputFields for evaluator {}",
							result.evaluatorId());
				}
				mappedResult.ignoredReferenceInputFields(ignoredFields);
			}
			SpanContext context = (result.context() != null) ? result.context().spanContext() : null;
			if (context != null) {
				mappedResult.sessionId(context.sessionId()).traceId(context.traceId()).spanId(context.spanId());
			}
			mapped.add(mappedResult.build());
		}
		return mapped;
	}

}
