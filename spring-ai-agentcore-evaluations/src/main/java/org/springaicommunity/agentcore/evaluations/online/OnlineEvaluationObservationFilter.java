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

import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;

import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.observation.ChatClientObservationContext;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.tool.observation.ToolCallingObservationContext;

/**
 * Adds the span attributes that AgentCore online evaluation reads from the traces in
 * CloudWatch.
 *
 * <p>
 * The {@code ChatClient} observation becomes the agent invocation span
 * ({@code gen_ai.operation.name=invoke_agent}) and carries the user prompt and the answer
 * as {@code gen_ai.task.input} and {@code gen_ai.task.output}. A tool call observation
 * carries the tool name, the call id, the arguments, and the result under the
 * {@code gen_ai.tool.*} names.
 *
 * <p>
 * The attributes contain the content of the conversation. Mask personal data before the
 * spans leave the application.
 *
 * @author Andrei Shakirin
 */
public class OnlineEvaluationObservationFilter implements ObservationFilter {

	static final String OPERATION_NAME = "gen_ai.operation.name";

	static final String INVOKE_AGENT = "invoke_agent";

	static final String TASK_INPUT = "gen_ai.task.input";

	static final String TASK_OUTPUT = "gen_ai.task.output";

	static final String TOOL_NAME = "gen_ai.tool.name";

	static final String TOOL_CALL_ID = "gen_ai.tool.call.id";

	static final String TOOL_CALL_ARGUMENTS = "gen_ai.tool.call.arguments";

	static final String TOOL_CALL_RESULT = "gen_ai.tool.call.result";

	@Override
	public Observation.Context map(Observation.Context context) {
		if (context instanceof ChatClientObservationContext chatClient) {
			addAgentInvocation(chatClient);
		}
		else if (context instanceof ToolCallingObservationContext toolCall) {
			addToolCall(toolCall);
		}
		return context;
	}

	private static void addAgentInvocation(ChatClientObservationContext context) {
		context.addLowCardinalityKeyValue(KeyValue.of(OPERATION_NAME, INVOKE_AGENT));
		var userMessage = context.getRequest().prompt().getUserMessage();
		if (userMessage.getText() != null) {
			context.addHighCardinalityKeyValue(KeyValue.of(TASK_INPUT, userMessage.getText()));
		}
		String answer = answer(context.getResponse());
		if (answer != null) {
			context.addHighCardinalityKeyValue(KeyValue.of(TASK_OUTPUT, answer));
		}
	}

	private static String answer(ChatClientResponse response) {
		if (response == null) {
			return null;
		}
		ChatResponse chatResponse = response.chatResponse();
		if (chatResponse == null || chatResponse.getResult() == null) {
			return null;
		}
		return chatResponse.getResult().getOutput().getText();
	}

	private static void addToolCall(ToolCallingObservationContext context) {
		context.addLowCardinalityKeyValue(KeyValue.of(TOOL_NAME, context.getToolDefinition().name()));
		context.addHighCardinalityKeyValue(KeyValue.of(TOOL_CALL_ID, context.getToolCallId()));
		context.addHighCardinalityKeyValue(KeyValue.of(TOOL_CALL_ARGUMENTS, context.getToolCallArguments()));
		if (context.getToolCallResult() != null) {
			context.addHighCardinalityKeyValue(KeyValue.of(TOOL_CALL_RESULT, context.getToolCallResult()));
		}
	}

}
