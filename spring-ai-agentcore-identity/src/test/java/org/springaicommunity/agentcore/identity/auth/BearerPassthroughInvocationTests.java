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

package org.springaicommunity.agentcore.identity.auth;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Target;
import org.springaicommunity.agentcore.identity.auth.AgentCoreAuthProperties.Type;
import org.springaicommunity.agentcore.service.AgentCoreInvocationCallback;
import reactor.core.publisher.Flux;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.mcp.AsyncMcpToolCallbackProvider;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.http.HttpHeaders;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bearer pass-through through a whole invocation: the callbacks in the order
 * {@code AgentCoreMethodInvoker} runs them, a {@link ChatClient} whose model calls an MCP
 * tool, and an MCP server that records the {@code Authorization} header it receives.
 * Streaming invocations call the tool after the invocation method has returned.
 */
class BearerPassthroughInvocationTests {

	private static final String TOKEN = "Bearer caller-token";

	private final McpStubServer server = new McpStubServer();

	private final CallerAuthorizationHolder holder = new CallerAuthorizationHolder();

	private AgentCoreMcpRequestCustomizer requestCustomizer;

	private final List<AutoCloseable> clients = new ArrayList<>();

	@BeforeEach
	void start() throws IOException {
		this.server.start();
		AgentCoreRequestAuthenticator authenticator = new AgentCoreRequestAuthenticator(
				Map.of("gateway", new Target(this.server.url() + "/mcp", Type.BEARER_PASSTHROUGH, null, null)),
				AnonymousCredentialsProvider.create());
		this.requestCustomizer = new AgentCoreMcpRequestCustomizer(authenticator, this.holder);
	}

	@AfterEach
	void stop() throws Exception {
		for (AutoCloseable client : this.clients) {
			client.close();
		}
		this.server.stop();
	}

	@ParameterizedTest(name = "{0} invocation, {1} MCP client")
	@CsvSource({ "blocking, sync", "streaming, sync", "blocking, async", "streaming, async" })
	void forwardsTheCallerTokenToTheMcpServer(String invocation, String client) throws Exception {
		ToolCallbackProvider tools = ("sync".equals(client)) ? this.syncTools() : this.asyncTools();
		ChatClient chatClient = ChatClient.builder(new ToolThenAnswerModel(tools)).build();

		String answer = this.invoke(() -> {
			ChatClient.ChatClientRequestSpec prompt = chatClient.prompt("What is the weather?").toolCallbacks(tools);
			return ("streaming".equals(invocation)) ? prompt.stream().content() : prompt.call().content();
		});

		assertThat(answer).contains("sunny");
		assertThat(this.server.authorization("tools/call")).isEqualTo(TOKEN);
	}

	// Runs the callbacks as AgentCoreMethodInvoker does, then consumes a streamed result,
	// as the runtime does after the invocation method has returned.
	private String invoke(InvocationMethod method) throws Exception {
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, TOKEN);
		List<AgentCoreInvocationCallback> callbacks = this.callbacks();
		Object result;
		try {
			callbacks.forEach((callback) -> callback.beforeInvocation(Map.of(), headers));
			result = method.invoke();
			for (AgentCoreInvocationCallback callback : callbacks) {
				result = callback.processResult(Map.of(), headers, result);
			}
		}
		finally {
			callbacks.forEach((callback) -> callback.afterInvocation(Map.of(), headers));
		}
		if (result instanceof Flux<?> flux) {
			return String.join("", flux.map(Object::toString).collectList().block());
		}
		return (String) result;
	}

	private List<AgentCoreInvocationCallback> callbacks() {
		return List.of(new CallerAuthorizationCallback(this.holder),
				new CallerAuthorizationContextPropagationCallback(this.holder));
	}

	private ToolCallbackProvider syncTools() {
		McpClient.SyncSpec spec = McpClient.sync(this.transport());
		new AgentCoreMcpSyncClientCustomizer(this.holder).customize("gateway", spec);
		var client = spec.build();
		this.clients.add(client);
		return SyncMcpToolCallbackProvider.builder().mcpClients(client).build();
	}

	private ToolCallbackProvider asyncTools() {
		var client = McpClient.async(this.transport()).build();
		this.clients.add(() -> client.closeGracefully().block());
		return AsyncMcpToolCallbackProvider.builder().mcpClients(client).build();
	}

	private HttpClientStreamableHttpTransport transport() {
		return HttpClientStreamableHttpTransport.builder(this.server.url())
			.endpoint("/mcp")
			.asyncHttpRequestCustomizer(this.requestCustomizer)
			.build();
	}

	@FunctionalInterface
	private interface InvocationMethod {

		Object invoke() throws Exception;

	}

	/**
	 * Calls the first tool it is offered, then answers once the tool result is in the
	 * prompt.
	 */
	static class ToolThenAnswerModel implements ChatModel {

		private final ToolCallbackProvider tools;

		ToolThenAnswerModel(ToolCallbackProvider tools) {
			this.tools = tools;
		}

		@Override
		public ChatResponse call(Prompt prompt) {
			boolean toolAnswered = prompt.getInstructions()
				.stream()
				.anyMatch((message) -> message instanceof ToolResponseMessage);
			if (toolAnswered) {
				return new ChatResponse(List.of(new Generation(new AssistantMessage("It is sunny."))));
			}
			String tool = this.tools.getToolCallbacks()[0].getToolDefinition().name();
			AssistantMessage toolCall = AssistantMessage.builder()
				.content("")
				.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", tool, "{\"city\":\"Paris\"}")))
				.build();
			return new ChatResponse(List.of(new Generation(toolCall)));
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

	/**
	 * Minimal MCP server over streamable HTTP with one tool; records the
	 * {@code Authorization} header of the last request per JSON-RPC method.
	 */
	static class McpStubServer {

		private static final Pattern METHOD = Pattern.compile("\"method\"\\s*:\\s*\"([^\"]+)\"");

		private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*(\"[^\"]*\"|\\d+)");

		private final Map<String, String> authorizations = new ConcurrentHashMap<>();

		private HttpServer server;

		void start() throws IOException {
			this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
			this.server.createContext("/mcp", this::handle);
			this.server.start();
		}

		void stop() {
			this.server.stop(0);
		}

		String url() {
			return "http://localhost:" + this.server.getAddress().getPort();
		}

		String authorization(String method) {
			return this.authorizations.getOrDefault(method, "<none>");
		}

		private void handle(HttpExchange exchange) throws IOException {
			if (!"POST".equals(exchange.getRequestMethod())) {
				exchange.sendResponseHeaders(405, -1);
				exchange.close();
				return;
			}
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			Matcher method = METHOD.matcher(body);
			Matcher id = ID.matcher(body);
			String name = (method.find()) ? method.group(1) : "";
			String authorization = exchange.getRequestHeaders().getFirst("Authorization");
			this.authorizations.put(name, (authorization != null) ? authorization : "<none>");
			if (!id.find()) {
				exchange.sendResponseHeaders(202, -1);
				exchange.close();
				return;
			}
			String result = switch (name) {
				case "initialize" -> "{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{\"tools\":{}},"
						+ "\"serverInfo\":{\"name\":\"stub\",\"version\":\"1\"}}";
				case "tools/list" -> "{\"tools\":[{\"name\":\"get_weather\",\"description\":\"Weather of a city\","
						+ "\"inputSchema\":{\"type\":\"object\","
						+ "\"properties\":{\"city\":{\"type\":\"string\"}}}}]}";
				case "tools/call" -> "{\"content\":[{\"type\":\"text\",\"text\":\"sunny\"}],\"isError\":false}";
				default -> "{}";
			};
			byte[] response = ("{\"jsonrpc\":\"2.0\",\"id\":" + id.group(1) + ",\"result\":" + result + "}")
				.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, response.length);
			exchange.getResponseBody().write(response);
			exchange.close();
		}

	}

}
