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
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springaicommunity.agentcore.evaluations.client.AgentCoreEvaluationClient;
import reactor.core.publisher.Flux;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.ai.tool.metadata.ToolMetadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

/**
 * Tool-call capture of {@link AgentCoreEvaluationAdvisor} through a real
 * {@link ChatClient} tool loop.
 *
 * @author Andrei Shakirin
 */
class AgentCoreEvaluationAdvisorToolCallTests {

	@Test
	@SuppressWarnings("unchecked")
	void evaluatesTheFinalAnswerOnceWithTheTurnsToolCalls() {
		AgentCoreEvaluationClient client = mock(AgentCoreEvaluationClient.class);
		given(client.evaluateAll(anyList(), anyList(), any(), any())).willReturn(List.of());
		AgentCoreEvaluationAdvisor advisor = AgentCoreEvaluationAdvisor.builder(client).async(false).build();
		ChatClient chatClient = ChatClient.builder(new ToolThenAnswerModel()).defaultAdvisors(advisor).build();

		String answer = chatClient.prompt()
			.user("What is the weather in Paris?")
			.toolCallbacks(FunctionToolCallback.builder("get_weather", (WeatherRequest request) -> "sunny")
				.description("Current weather of a city")
				.inputType(WeatherRequest.class)
				.build())
			.call()
			.content();

		assertThat(answer).isEqualTo("It is sunny in Paris.");
		ArgumentCaptor<List<Map<String, Object>>> spans = ArgumentCaptor.forClass(List.class);
		then(client).should().evaluateAll(anyList(), spans.capture(), any(), any());
		assertThat(spans.getValue()).extracting((span) -> span.get("name")).contains("execute_tool get_weather");
		assertThat(spans.getValue().toString()).contains("Paris").contains("sunny");
	}

	@Test
	void doesNotEvaluateATurnThatEndsWithAReturnDirectTool() {
		// Documented limitation: the tool result is returned without a final model call,
		// so the advisor inside the tool loop only sees the tool-call round.
		AgentCoreEvaluationClient client = mock(AgentCoreEvaluationClient.class);
		AgentCoreEvaluationAdvisor advisor = AgentCoreEvaluationAdvisor.builder(client).async(false).build();
		ChatClient chatClient = ChatClient.builder(new ToolThenAnswerModel()).defaultAdvisors(advisor).build();

		String answer = chatClient.prompt()
			.user("What is the weather in Paris?")
			.toolCallbacks(FunctionToolCallback.builder("get_weather", (WeatherRequest request) -> "sunny")
				.description("Current weather of a city")
				.inputType(WeatherRequest.class)
				.toolMetadata(ToolMetadata.builder().returnDirect(true).build())
				.build())
			.call()
			.content();

		assertThat(answer).contains("sunny");
		then(client).shouldHaveNoInteractions();
	}

	@Test
	@SuppressWarnings("unchecked")
	void streamingEvaluatesTheFinalAnswerOnceWithTheTurnsToolCalls() {
		AgentCoreEvaluationClient client = mock(AgentCoreEvaluationClient.class);
		given(client.evaluateAll(anyList(), anyList(), any(), any())).willReturn(List.of());
		AgentCoreEvaluationAdvisor advisor = AgentCoreEvaluationAdvisor.builder(client).async(false).build();
		ChatClient chatClient = ChatClient.builder(new ToolThenAnswerModel()).defaultAdvisors(advisor).build();

		String answer = String.join("",
				chatClient.prompt()
					.user("What is the weather in Paris?")
					.toolCallbacks(weatherTool(false))
					.stream()
					.content()
					.collectList()
					.block());

		assertThat(answer).isEqualTo("It is sunny in Paris.");
		ArgumentCaptor<List<Map<String, Object>>> spans = ArgumentCaptor.forClass(List.class);
		then(client).should().evaluateAll(anyList(), spans.capture(), any(), any());
		assertThat(spans.getValue()).extracting((span) -> span.get("name")).contains("execute_tool get_weather");
	}

	@Test
	void streamingDoesNotEvaluateATurnThatEndsWithAReturnDirectTool() {
		AgentCoreEvaluationClient client = mock(AgentCoreEvaluationClient.class);
		AgentCoreEvaluationAdvisor advisor = AgentCoreEvaluationAdvisor.builder(client).async(false).build();
		ChatClient chatClient = ChatClient.builder(new ToolThenAnswerModel()).defaultAdvisors(advisor).build();

		String answer = String.join("",
				chatClient.prompt()
					.user("What is the weather in Paris?")
					.toolCallbacks(weatherTool(true))
					.stream()
					.content()
					.collectList()
					.block());

		assertThat(answer).contains("sunny");
		then(client).shouldHaveNoInteractions();
	}

	private static FunctionToolCallback<WeatherRequest, String> weatherTool(boolean returnDirect) {
		return FunctionToolCallback.builder("get_weather", (WeatherRequest request) -> "sunny")
			.description("Current weather of a city")
			.inputType(WeatherRequest.class)
			.toolMetadata(ToolMetadata.builder().returnDirect(returnDirect).build())
			.build();
	}

	record WeatherRequest(String city) {
	}

	/**
	 * Asks for one tool call, then answers once the tool result is in the prompt.
	 */
	static class ToolThenAnswerModel implements ChatModel {

		private final AtomicInteger calls = new AtomicInteger();

		@Override
		public ChatResponse call(Prompt prompt) {
			if (this.calls.getAndIncrement() == 0) {
				String arguments = "{\"city\":\"Paris\"}";
				AssistantMessage toolCall = AssistantMessage.builder()
					.content("")
					.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "get_weather", arguments)))
					.build();
				return new ChatResponse(List.of(new Generation(toolCall)));
			}
			return new ChatResponse(List.of(new Generation(new AssistantMessage("It is sunny in Paris."))));
		}

		@Override
		public Flux<ChatResponse> stream(Prompt prompt) {
			return Flux.just(this.call(prompt));
		}

		@Override
		public ChatOptions getOptions() {
			return ToolCallingChatOptions.builder().build();
		}

	}

}
