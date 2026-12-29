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

import java.util.List;
import java.util.Objects;

/**
 * Result from an AgentCore evaluation.
 *
 * @param evaluatorId the evaluator that produced this result (e.g.,
 * "Builtin.Helpfulness")
 * @param score the evaluation score (typically 0.0 to 1.0)
 * @param label human-readable label (e.g., "Good", "Excellent", "Poor")
 * @param explanation detailed explanation of the score
 * @param inputTokens tokens used for input
 * @param outputTokens tokens used for output
 * @param errorCode error code when the API could not produce a score (null on success)
 * @param errorMessage human-readable error detail when {@code errorCode} is set (null on
 * success)
 * @param evaluatorArn ARN of the evaluator, may be {@code null}
 * @param evaluatorName name of the evaluator, may be {@code null}
 * @param evaluationDimensionName the dimension this result scores, for evaluators that
 * score several dimensions; may be {@code null}
 * @param sessionId session the result applies to, may be {@code null}
 * @param traceId trace the result applies to, {@code null} for session-level results
 * @param spanId span the result applies to, {@code null} unless a single span was scored
 * @param ignoredReferenceInputFields ground-truth fields the evaluator did not use (for
 * example {@code expectedResponse}); empty if none were sent or all were used
 * @author Maximilian Schellhorn
 */
public record EvaluationResult(String evaluatorId, Double score, String label, String explanation, Integer inputTokens,
		Integer outputTokens, String errorCode, String errorMessage, String evaluatorArn, String evaluatorName,
		String evaluationDimensionName, String sessionId, String traceId, String spanId,
		List<String> ignoredReferenceInputFields) {

	public EvaluationResult {
		ignoredReferenceInputFields = (ignoredReferenceInputFields != null)
				? ignoredReferenceInputFields.stream().filter(Objects::nonNull).toList() : List.of();
	}

	/**
	 * Backwards-compatible constructor for callers that do not supply the evaluator,
	 * context and reference-input details.
	 */
	public EvaluationResult(String evaluatorId, Double score, String label, String explanation, Integer inputTokens,
			Integer outputTokens, String errorCode, String errorMessage) {
		this(evaluatorId, score, label, explanation, inputTokens, outputTokens, errorCode, errorMessage, null, null,
				null, null, null, null, List.of());
	}

	/**
	 * Backwards-compatible constructor for callers that do not supply an
	 * {@code errorMessage}.
	 */
	public EvaluationResult(String evaluatorId, Double score, String label, String explanation, Integer inputTokens,
			Integer outputTokens, String errorCode) {
		this(evaluatorId, score, label, explanation, inputTokens, outputTokens, errorCode, null);
	}

	/**
	 * Default score at or above which a result counts as passing.
	 */
	public static final double DEFAULT_PASS_THRESHOLD = 0.5;

	/**
	 * Returns true if this result indicates a passing score (&gt;=
	 * {@value #DEFAULT_PASS_THRESHOLD}).
	 */
	public boolean isPassing() {
		return this.isPassing(DEFAULT_PASS_THRESHOLD);
	}

	/**
	 * Returns true if this result has a score at or above {@code threshold}.
	 * @param threshold the minimum passing score
	 * @return whether the score passes
	 */
	public boolean isPassing(double threshold) {
		return this.score != null && this.score >= threshold;
	}

	/**
	 * Returns true if the API returned an error for this evaluation instead of a score.
	 */
	public boolean isError() {
		return this.errorCode != null;
	}

	/**
	 * Create a builder for a result.
	 * @return a new builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Builder for {@link EvaluationResult}.
	 */
	public static final class Builder {

		private String evaluatorId;

		private Double score;

		private String label;

		private String explanation;

		private Integer inputTokens;

		private Integer outputTokens;

		private String errorCode;

		private String errorMessage;

		private String evaluatorArn;

		private String evaluatorName;

		private String evaluationDimensionName;

		private String sessionId;

		private String traceId;

		private String spanId;

		private List<String> ignoredReferenceInputFields = List.of();

		private Builder() {
		}

		public Builder evaluatorId(String evaluatorId) {
			this.evaluatorId = evaluatorId;
			return this;
		}

		public Builder score(Double score) {
			this.score = score;
			return this;
		}

		public Builder label(String label) {
			this.label = label;
			return this;
		}

		public Builder explanation(String explanation) {
			this.explanation = explanation;
			return this;
		}

		public Builder inputTokens(Integer inputTokens) {
			this.inputTokens = inputTokens;
			return this;
		}

		public Builder outputTokens(Integer outputTokens) {
			this.outputTokens = outputTokens;
			return this;
		}

		public Builder errorCode(String errorCode) {
			this.errorCode = errorCode;
			return this;
		}

		public Builder errorMessage(String errorMessage) {
			this.errorMessage = errorMessage;
			return this;
		}

		public Builder evaluatorArn(String evaluatorArn) {
			this.evaluatorArn = evaluatorArn;
			return this;
		}

		public Builder evaluatorName(String evaluatorName) {
			this.evaluatorName = evaluatorName;
			return this;
		}

		public Builder evaluationDimensionName(String evaluationDimensionName) {
			this.evaluationDimensionName = evaluationDimensionName;
			return this;
		}

		public Builder sessionId(String sessionId) {
			this.sessionId = sessionId;
			return this;
		}

		public Builder traceId(String traceId) {
			this.traceId = traceId;
			return this;
		}

		public Builder spanId(String spanId) {
			this.spanId = spanId;
			return this;
		}

		public Builder ignoredReferenceInputFields(List<String> ignoredReferenceInputFields) {
			this.ignoredReferenceInputFields = ignoredReferenceInputFields;
			return this;
		}

		public EvaluationResult build() {
			return new EvaluationResult(this.evaluatorId, this.score, this.label, this.explanation, this.inputTokens,
					this.outputTokens, this.errorCode, this.errorMessage, this.evaluatorArn, this.evaluatorName,
					this.evaluationDimensionName, this.sessionId, this.traceId, this.spanId,
					this.ignoredReferenceInputFields);
		}

	}

}
