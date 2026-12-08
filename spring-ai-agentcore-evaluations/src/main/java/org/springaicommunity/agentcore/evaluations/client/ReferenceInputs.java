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

/**
 * Ground truth for an evaluation, sent to the Evaluate API as
 * {@code evaluationReferenceInputs}.
 * <p>
 * The session and trace the ground truth applies to are taken from the evaluated spans:
 * {@code expectedResponse} applies to the evaluated turn (its trace), {@code assertions}
 * and {@code expectedToolNames} to the session. Evaluators that do not use a field report
 * it in {@link EvaluationResult#ignoredReferenceInputFields()}.
 *
 * @param expectedResponse the expected answer of the turn, used by evaluators such as
 * {@code Builtin.Correctness}; may be {@code null}
 * @param assertions statements describing behaviour or outcomes the agent should show in
 * the session, used by evaluators such as {@code Builtin.GoalSuccessRate}; may be empty
 * @param expectedToolNames the tools the agent is expected to call, for the trajectory
 * evaluators; may be empty
 * @author Andrei Shakirin
 */
public record ReferenceInputs(String expectedResponse, List<String> assertions, List<String> expectedToolNames) {

	public ReferenceInputs {
		assertions = (assertions != null) ? List.copyOf(assertions) : List.of();
		expectedToolNames = (expectedToolNames != null) ? List.copyOf(expectedToolNames) : List.of();
	}

	/**
	 * Ground truth with only an expected response.
	 * @param expectedResponse the expected answer of the turn
	 * @return the reference inputs
	 */
	public static ReferenceInputs expectedResponse(String expectedResponse) {
		return new ReferenceInputs(expectedResponse, List.of(), List.of());
	}

	/**
	 * Returns true if no ground truth is set.
	 * @return whether all fields are empty
	 */
	public boolean isEmpty() {
		return this.expectedResponse == null && this.assertions.isEmpty() && this.expectedToolNames.isEmpty();
	}

}
