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

package org.springaicommunity.agentcore.evaluations.online;

import java.util.List;
import java.util.Map;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import org.junit.jupiter.api.Test;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.observation.ChatClientObservationContext;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.observation.ToolCallingObservationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link OnlineEvaluationObservationFilter}.
 */
class OnlineEvaluationObservationFilterTests {

	private final OnlineEvaluationObservationFilter filter = new OnlineEvaluationObservationFilter();

	@Test
	void chatClientObservationBecomesTheAgentInvocationWithPromptAndAnswer() {
		ChatClientObservationContext context = ChatClientObservationContext.builder()
			.request(ChatClientRequest.builder().prompt(new Prompt("Where is my order 4711?")).build())
			.build();
		context.setResponse(ChatClientResponse.builder()
			.chatResponse(new ChatResponse(List.of(new Generation(new AssistantMessage("It has shipped.")))))
			.build());

		Map<String, String> attributes = attributes(this.filter.map(context));

		assertThat(attributes).containsEntry("gen_ai.operation.name", "invoke_agent")
			.containsEntry("gen_ai.task.input", "Where is my order 4711?")
			.containsEntry("gen_ai.task.output", "It has shipped.");
	}

	@Test
	void toolCallObservationCarriesTheGenAiToolAttributes() {
		ToolCallingObservationContext context = ToolCallingObservationContext.builder()
			.toolDefinition(ToolDefinition.builder()
				.name("getOrderStatus")
				.description("Order status")
				.inputSchema("{}")
				.build())
			.toolCallId("call-1")
			.toolCallArguments("{\"orderId\":\"4711\"}")
			.toolCallResult("{\"status\":\"SHIPPED\"}")
			.build();

		Map<String, String> attributes = attributes(this.filter.map(context));

		assertThat(attributes).containsEntry("gen_ai.tool.name", "getOrderStatus")
			.containsEntry("gen_ai.tool.call.id", "call-1")
			.containsEntry("gen_ai.tool.call.arguments", "{\"orderId\":\"4711\"}")
			.containsEntry("gen_ai.tool.call.result", "{\"status\":\"SHIPPED\"}");
	}

	@Test
	void otherObservationsStayUnchanged() {
		Observation.Context context = new Observation.Context();

		assertThat(attributes(this.filter.map(context))).isEmpty();
	}

	private static Map<String, String> attributes(Observation.Context context) {
		return context.getAllKeyValues()
			.stream()
			.collect(java.util.stream.Collectors.toMap(KeyValue::getKey, KeyValue::getValue));
	}

}
