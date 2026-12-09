/*
 * SonarQube MCP Server
 * Copyright (C) SonarSource
 * mailto:info AT sonarsource DOT com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the Sonar Source-Available License Version 1, as published by SonarSource Sàrl.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the Sonar Source-Available License for more details.
 *
 * You should have received a copy of the Sonar Source-Available License
 * along with this program; if not, see https://sonarsource.com/license/ssal/
 */
package org.sonarsource.sonarqube.mcp.transport;

import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCNotification;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpServerSession;
import io.modelcontextprotocol.spec.McpServerTransport;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Timeout(10)
class StdioServerTransportProviderTest {

  private static final Duration TEST_TIMEOUT = Duration.ofSeconds(3);
  private static final Duration SHUTDOWN_TIMEOUT = Duration.ofMillis(100);

  private final StdioConnection connection = new StdioConnection();
  private final McpServerSession session = mock(McpServerSession.class);
  private final StdioServerTransportProvider provider =
    new StdioServerTransportProvider(connection.input, connection.output, null, SHUTDOWN_TIMEOUT);

  StdioServerTransportProviderTest() throws IOException {
  }

  @AfterEach
  void closeConnection() throws IOException {
    connection.close();
  }

  @Test
  void it_should_close_before_a_session_is_created() {
    assertThatCode(() -> provider.closeGracefully().block(TEST_TIMEOUT)).doesNotThrowAnyException();
  }

  @Test
  void it_should_allow_a_session_to_close_gracefully() {
    registerSession(Mono.empty());

    provider.closeGracefully().block(TEST_TIMEOUT);

    verify(session).closeGracefully();
    verify(session, never()).close();
  }

  @Test
  void it_should_force_close_a_stalled_session() {
    registerSession(Mono.never());

    provider.closeGracefully().block(TEST_TIMEOUT);

    verify(session).close();
  }

  @Test
  void it_should_allow_shutdown_to_continue_when_graceful_close_fails() {
    registerSession(Mono.error(new IllegalStateException("Graceful close failed")));

    assertThatCode(() -> provider.closeGracefully().block(TEST_TIMEOUT)).doesNotThrowAnyException();
    verify(session, never()).close();
  }

  @Test
  void it_should_allow_shutdown_to_continue_when_forced_close_fails() {
    registerSession(Mono.never());
    doThrow(new IllegalStateException("Force close failed")).when(session).close();

    assertThatCode(() -> provider.closeGracefully().block(TEST_TIMEOUT)).doesNotThrowAnyException();
    verify(session).close();
  }

  @Test
  void it_should_reject_sends_subscribed_after_closure() {
    var transport = registerSession(Mono.empty());
    when(session.closeGracefully()).thenReturn(transport.closeGracefully());
    var send = transport.sendMessage(new JSONRPCNotification("test/message", null));

    provider.closeGracefully().block(TEST_TIMEOUT);

    assertThatThrownBy(() -> send.block(TEST_TIMEOUT))
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("The stdio session is closing");
  }

  @ParameterizedTest
  @ValueSource(strings = {"2024-11-05", "2025-11-25"})
  void it_should_negotiate_protocol_and_list_tools(String protocolVersion) throws Exception {
    var server = McpServer.sync(provider)
      .serverInfo("stdio-test", "1")
      .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
      .build();
    try {
      connection.send("""
        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"%s","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}
        """.formatted(protocolVersion).stripTrailing());
      var initialize = (JSONRPCResponse) connection.read();
      var result = McpJsonMappers.DEFAULT.convertValue(initialize.result(), new TypeRef<McpSchema.InitializeResult>() {});
      assertThat(result.protocolVersion()).isEqualTo(protocolVersion);

      connection.send("""
        {"jsonrpc":"2.0","method":"notifications/initialized"}
        """.stripTrailing());
      connection.send("""
        {"jsonrpc":"2.0","id":2,"method":"tools/list"}
        """.stripTrailing());
      var listTools = (JSONRPCResponse) connection.read();
      assertThat(listTools.error()).isNull();
      assertThat(McpJsonMappers.DEFAULT.convertValue(listTools.result(), new TypeRef<McpSchema.ListToolsResult>() {}).tools()).isEmpty();
    } finally {
      server.closeGracefully();
    }
  }

  @Test
  void it_should_send_concurrent_notifications() throws Exception {
    var transport = new AtomicReference<McpServerTransport>();
    provider.setSessionFactory(sessionTransport -> {
      transport.set(sessionTransport);
      return session;
    });

    Flux.range(0, 12)
      .flatMap(index -> transport.get().sendMessage(new JSONRPCNotification("test/" + index, null)).subscribeOn(Schedulers.parallel()))
      .blockLast(TEST_TIMEOUT);

    var methods = new HashSet<String>();
    for (int i = 0; i < 12; i++) {
      methods.add(((JSONRPCNotification) connection.read()).method());
    }
    assertThat(methods).containsExactlyInAnyOrderElementsOf(IntStream.range(0, 12).mapToObj(index -> "test/" + index).toList());
  }

  @Test
  void it_should_run_eof_cleanup_once_on_an_uninterrupted_thread() throws Exception {
    var cleanup = new CompletableFuture<Boolean>();
    var callback = mock(Runnable.class);
    doAnswer(invocation -> {
      cleanup.complete(!Thread.currentThread().isInterrupted() && !Thread.currentThread().isDaemon());
      return null;
    }).when(callback).run();
    var providerWithCallback = new StdioServerTransportProvider(connection.input, connection.output, callback, SHUTDOWN_TIMEOUT);
    providerWithCallback.setSessionFactory(transport -> session);

    connection.client.close();

    assertThat(cleanup.get(3, TimeUnit.SECONDS)).isTrue();
    verify(callback).run();
  }

  @Test
  void it_should_apply_the_sdk_input_limit_to_decoded_utf8() throws Exception {
    String message = """
      {"jsonrpc":"2.0","method":"test/café"}
      """.stripTrailing();
    var cleanup = new CompletableFuture<Void>();
    var received = new CompletableFuture<McpSchema.JSONRPCMessage>();
    var providerWithLimit = new StdioServerTransportProvider(connection.input, connection.output, () -> cleanup.complete(null),
      SHUTDOWN_TIMEOUT, message.length());
    when(session.handle(any())).thenAnswer(invocation -> {
      received.complete(invocation.getArgument(0));
      return Mono.empty();
    });
    providerWithLimit.setSessionFactory(transport -> session);

    connection.send(message);
    var notification = (JSONRPCNotification) received.get(3, TimeUnit.SECONDS);
    assertThat(notification.method()).isEqualTo("test/café");

    connection.send(message + " ");
    cleanup.get(3, TimeUnit.SECONDS);

    verify(session).handle(any());
  }

  private McpServerTransport registerSession(Mono<Void> gracefulClose) {
    var transport = new AtomicReference<McpServerTransport>();
    when(session.closeGracefully()).thenReturn(gracefulClose);
    provider.setSessionFactory(sessionTransport -> {
      transport.set(sessionTransport);
      return session;
    });
    return transport.get();
  }

  private static class StdioConnection implements AutoCloseable {
    private final PipedInputStream input = new PipedInputStream();
    private final PipedOutputStream client = new PipedOutputStream(input);
    private final PipedInputStream response = new PipedInputStream();
    private final PipedOutputStream output = new PipedOutputStream(response);
    private final BufferedReader reader = new BufferedReader(new InputStreamReader(response, StandardCharsets.UTF_8));

    StdioConnection() throws IOException {
    }

    void send(String line) throws IOException {
      client.write((line + "\n").getBytes(StandardCharsets.UTF_8));
      client.flush();
    }

    McpSchema.JSONRPCMessage read() throws IOException {
      return McpSchema.deserializeJsonRpcMessage(McpJsonMappers.DEFAULT, reader.readLine());
    }

    @Override
    public void close() throws IOException {
      client.close();
      output.close();
      reader.close();
    }
  }
}
