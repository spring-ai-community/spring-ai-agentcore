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

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springaicommunity.agentcore.evaluations.client.AgentCoreEvaluationClient;
import org.springaicommunity.agentcore.evaluations.client.EvaluationEvent;
import org.springaicommunity.agentcore.evaluations.client.EvaluationResult;
import org.springaicommunity.agentcore.evaluations.client.ReferenceInputs;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Evaluates a turn with real tool calls through {@link AgentCoreEvaluationAdvisor}
 * against the live Evaluate API: a {@link ChatClient} tool loop calls {@code get_weather}
 * and then {@code convert_temperature}, and the tool-level and trajectory evaluators
 * score the captured tool calls.
 * <p>
 * The model is scripted so the tool sequence is deterministic; only the evaluation runs
 * against AWS. Requires {@code AGENTCORE_IT=true} and credentials for the Evaluate API
 * ({@code AGENTCORE_EVAL_REGION}, default {@code us-east-1}).
 *
 * @author Andrei Shakirin
 */
@Tag("integration")
@EnabledIfEnvironmentVariable(named = "AGENTCORE_IT", matches = "true")
class AgentCoreEvaluationToolCallIT {

	private static final String REGION = System.getenv().getOrDefault("AGENTCORE_EVAL_REGION", "us-east-1");

	private static final List<String> CALLED_TOOLS = List.of("get_weather", "convert_temperature");

	private final AgentCoreEvaluationClient client = new AgentCoreEvaluationClient(
			BedrockAgentCoreClient.builder().region(Region.of(REGION)).build());

	@Test
	void trajectoryEvaluatorsCompareTheCapturedToolCalls() {
		assertThat(this.score("Builtin.TrajectoryExactOrderMatch", CALLED_TOOLS)).isEqualTo(1.0);
		assertThat(this.score("Builtin.TrajectoryExactOrderMatch", List.of("convert_temperature", "get_weather")))
			.isEqualTo(0.0);
		assertThat(this.score("Builtin.TrajectoryInOrderMatch", List.of("get_weather"))).isEqualTo(1.0);
		assertThat(this.score("Builtin.TrajectoryAnyOrderMatch", List.of("convert_temperature", "get_weather")))
			.isEqualTo(1.0);
		assertThat(this.score("Builtin.TrajectoryAnyOrderMatch", List.of("search_flights"))).isEqualTo(0.0);
	}

	@Test
	void toolLevelEvaluatorsScoreEveryToolCall() {
		for (String evaluatorId : List.of("Builtin.ToolSelectionAccuracy", "Builtin.ToolParameterAccuracy")) {
			List<EvaluationResult> results = this.evaluate(evaluatorId, null);

			// one result per tool span
			assertThat(results).as(evaluatorId).hasSize(CALLED_TOOLS.size());
			assertThat(results).as(evaluatorId).allSatisfy((r) -> {
				assertThat(r.isError()).as(r.errorCode() + ": " + r.errorMessage()).isFalse();
				assertThat(r.score()).isNotNull();
				assertThat(r.spanId()).isNotNull();
			});
		}
	}

	private Double score(String evaluatorId, List<String> expectedToolNames) {
		List<EvaluationResult> results = this.evaluate(evaluatorId,
				new ReferenceInputs(null, List.of(), expectedToolNames));
		assertThat(results).as(evaluatorId).hasSize(1);
		EvaluationResult result = results.get(0);
		assertThat(result.isError()).as(result.errorCode() + ": " + result.errorMessage()).isFalse();
		return result.score();
	}

	private List<EvaluationResult> evaluate(String evaluatorId, ReferenceInputs reference) {
		AtomicReference<EvaluationEvent> event = new AtomicReference<>();
		AgentCoreEvaluationAdvisor advisor = AgentCoreEvaluationAdvisor.builder(this.client)
			.evaluatorIds(List.of(evaluatorId))
			.async(false)
			.callback(event::set)
			.build();
		ChatClient chatClient = ChatClient.builder(new ScriptedToolModel()).defaultAdvisors(advisor).build();

		String answer = chatClient.prompt().user("What is the weather in Paris, in Fahrenheit?").advisors((a) -> {
			if (reference != null) {
				a.param(AgentCoreEvaluationAdvisor.REFERENCE_INPUTS_KEY, reference);
			}
		})
			.toolCallbacks(
					tool("get_weather", "Current weather of a city, temperature in Celsius",
							"{\"sky\":\"sunny\",\"celsius\":18}"),
					tool("convert_temperature", "Converts a Celsius temperature to Fahrenheit",
							"{\"fahrenheit\":64.4}"))
			.call()
			.content();

		assertThat(answer).contains("64.4");
		assertThat(event.get()).as("evaluation event").isNotNull();
		return event.get().results();
	}

	private static ToolCallback tool(String name, String description, String result) {
		return FunctionToolCallback.builder(name, (ToolInput input) -> result)
			.description(description)
			.inputType(ToolInput.class)
			.build();
	}

	record ToolInput(String city, Double celsius) {
	}

	/**
	 * Calls {@code get_weather}, then {@code convert_temperature}, then answers. The next
	 * step is chosen from the number of tool responses already in the prompt, so every
	 * {@link ChatClient} call runs the same sequence.
	 */
	static class ScriptedToolModel implements ChatModel {

		@Override
		public ChatResponse call(Prompt prompt) {
			long toolResponses = prompt.getInstructions()
				.stream()
				.filter(ToolResponseMessage.class::isInstance)
				.count();
			if (toolResponses == 0) {
				return toolCall("call-1", "get_weather", "{\"city\":\"Paris\"}");
			}
			if (toolResponses == 1) {
				return toolCall("call-2", "convert_temperature", "{\"celsius\":18}");
			}
			return new ChatResponse(
					List.of(new Generation(new AssistantMessage("It is sunny in Paris at 64.4 degrees Fahrenheit."))));
		}

		@Override
		public ChatOptions getOptions() {
			return ToolCallingChatOptions.builder().build();
		}

		private static ChatResponse toolCall(String id, String name, String arguments) {
			AssistantMessage message = AssistantMessage.builder()
				.content("")
				.toolCalls(List.of(new AssistantMessage.ToolCall(id, "function", name, arguments)))
				.build();
			return new ChatResponse(List.of(new Generation(message)));
		}

	}

}
