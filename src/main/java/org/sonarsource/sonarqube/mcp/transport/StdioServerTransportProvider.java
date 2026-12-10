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

/*
 * Portions from the MCP Java SDK, Copyright 2024-2024 the original author or authors.
 *
 * MIT License
 *
 * Copyright (c) 2025 the original author or authors.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpServerSession;
import io.modelcontextprotocol.spec.McpServerTransport;
import io.modelcontextprotocol.spec.McpServerTransportProvider;
import io.modelcontextprotocol.util.Assert;
import jakarta.annotation.Nullable;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonarsource.sonarqube.mcp.log.McpLogger;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * Based on the MCP Java SDK v2.2.0 stdio provider.
 * SonarQube adds an application shutdown callback and a bounded graceful close.
 *
 * Implementation of the MCP Stdio transport provider for servers that communicates using
 * standard input/output streams. Messages are exchanged as newline-delimited JSON-RPC
 * messages over stdin/stdout, with errors and debug information sent to stderr.
 *
 * @see <a href="https://github.com/modelcontextprotocol/java-sdk/tree/v2.2.0">MCP Java SDK v2.2.0</a>
 * @author Christian Tzolov
 */
public class StdioServerTransportProvider implements McpServerTransportProvider {

  private static final int DEFAULT_INPUT_MAX_SIZE = 16 * 1024 * 1024;
  private static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(10);
  private static final Logger logger = LoggerFactory.getLogger(StdioServerTransportProvider.class);

  private static final McpJsonMapper jsonMapper = McpJsonMappers.DEFAULT;

  private final InputStream inputStream;

  private final OutputStream outputStream;

  private final int inputMaxSize;

  private final AtomicReference<McpServerSession> session = new AtomicReference<>();

  private final AtomicBoolean isClosing = new AtomicBoolean(false);

  private final Sinks.One<Void> inboundReady = Sinks.one();

  @Nullable
  private final Runnable shutdownCallback;

  private final Duration gracefulShutdownTimeout;

  // Stdout carries the MCP protocol stream.
  @SuppressWarnings("java:S106")
  public StdioServerTransportProvider(@Nullable Runnable shutdownCallback) {
    this(System.in, System.out, shutdownCallback, DEFAULT_SHUTDOWN_TIMEOUT, DEFAULT_INPUT_MAX_SIZE);
  }

  public StdioServerTransportProvider(InputStream inputStream, OutputStream outputStream) {
    this(inputStream, outputStream, null, DEFAULT_SHUTDOWN_TIMEOUT, DEFAULT_INPUT_MAX_SIZE);
  }

  StdioServerTransportProvider(InputStream inputStream, OutputStream outputStream, @Nullable Runnable shutdownCallback, Duration gracefulShutdownTimeout) {
    this(inputStream, outputStream, shutdownCallback, gracefulShutdownTimeout, DEFAULT_INPUT_MAX_SIZE);
  }

  StdioServerTransportProvider(InputStream inputStream, OutputStream outputStream, @Nullable Runnable shutdownCallback, Duration gracefulShutdownTimeout,
    int inputMaxSize) {
    Assert.notNull(inputStream, "The InputStream can not be null");
    Assert.notNull(outputStream, "The OutputStream can not be null");
    Assert.notNull(gracefulShutdownTimeout, "The gracefulShutdownTimeout can not be null");
    Assert.isTrue(inputMaxSize > 0, "inputMaxSize must be positive");

    this.inputStream = inputStream;
    this.outputStream = outputStream;
    this.shutdownCallback = shutdownCallback;
    this.gracefulShutdownTimeout = gracefulShutdownTimeout;
    this.inputMaxSize = inputMaxSize;
  }

  @Override
  public void setSessionFactory(McpServerSession.Factory sessionFactory) {
    // Create a single session for the stdio connection
    var transport = new StdioMcpSessionTransport();
    this.session.set(sessionFactory.create(transport));
    transport.initProcessing();
  }

  @Override
  public Mono<Void> notifyClients(String method, Object params) {
    var activeSession = session.get();
    if (activeSession == null) {
      return Mono.error(new IllegalStateException("No session to notify"));
    }
    return activeSession.sendNotification(method, params)
      .doOnError(e -> logger.error("Failed to send notification: {}", e.getMessage()));
  }

  @Override
  public Mono<Void> notifyClient(String sessionId, String method, Object params) {
    return Mono.defer(() -> {
      var activeSession = session.get();
      if (activeSession == null) {
        return Mono.error(new IllegalStateException("No session to notify"));
      }
      if (!activeSession.getId().equals(sessionId)) {
        return Mono.error(new IllegalStateException("Existing session id " + activeSession.getId()
          + " doesn't match the notification target: " + sessionId));
      }
      return activeSession.sendNotification(method, params);
    });
  }

  @Override
  public Mono<Void> closeGracefully() {
    return Mono.defer(() -> {
      var activeSession = session.get();
      if (activeSession == null) {
        return Mono.empty();
      }
      return Mono.defer(activeSession::closeGracefully)
        .timeout(gracefulShutdownTimeout, Mono.fromRunnable(() -> {
          logger.warn("Stdio graceful close timed out after {}, forcing session close", gracefulShutdownTimeout);
          activeSession.close();
        }))
        .doOnError(e -> logger.warn("Failed to close the stdio session", e))
        .onErrorComplete();
    });
  }

  /**
   * Implementation of McpServerTransport for the stdio session.
   */
  private class StdioMcpSessionTransport implements McpServerTransport {

    private final Sinks.Many<JSONRPCMessage> inboundSink;

    private final Sinks.Many<JSONRPCMessage> outboundSink;

    private final AtomicBoolean isStarted = new AtomicBoolean(false);

    /** Scheduler for handling inbound messages */
    private final Scheduler inboundScheduler;

    /** Scheduler for handling outbound messages */
    private final Scheduler outboundScheduler;

    private final Sinks.One<Void> outboundReady = Sinks.one();

    public StdioMcpSessionTransport() {

      this.inboundSink = Sinks.many().unicast().onBackpressureBuffer();
      this.outboundSink = Sinks.many().unicast().onBackpressureBuffer();

      // Use bounded schedulers for better resource management
      this.inboundScheduler = Schedulers.fromExecutorService(Executors.newSingleThreadExecutor(),
        "stdio-inbound");
      this.outboundScheduler = Schedulers.fromExecutorService(Executors.newSingleThreadExecutor(),
        "stdio-outbound");
    }

    @Override
    public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message) {

      return Mono.zip(inboundReady.asMono(), outboundReady.asMono()).then(Mono.defer(() -> {
        if (isClosing.get()) {
          return Mono.error(new IllegalStateException("The stdio session is closing"));
        }
        try {
          outboundSink.emitNext(message, Sinks.EmitFailureHandler.busyLooping(Duration.ofMillis(100)));
          return Mono.empty();
        } catch (Sinks.EmissionException e) {
          return Mono.error(new IllegalStateException("Failed to enqueue message", e));
        }
      }));
    }

    @Override
    public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
      return jsonMapper.convertValue(data, typeRef);
    }

    @Override
    public Mono<Void> closeGracefully() {
      return Mono.fromRunnable(() -> {
        isClosing.set(true);
        logger.debug("Session transport closing gracefully");
        inboundSink.tryEmitComplete();
      });
    }

    @Override
    public void close() {
      isClosing.set(true);
      logger.debug("Session transport closed");
    }

    private void initProcessing() {
      handleIncomingMessages();
      startInboundProcessing();
      startOutboundProcessing();
    }

    private void handleIncomingMessages() {
      this.inboundSink.asFlux().flatMap(session.get()::handle)
        .doOnTerminate(this.outboundSink::tryEmitComplete)
        .subscribe();
    }

    /**
     * Starts the inbound processing thread that reads JSON-RPC messages from stdin.
     * Messages are deserialized and passed to the session for handling.
     */
    private void startInboundProcessing() {
      if (isStarted.compareAndSet(false, true)) {
        this.inboundScheduler.schedule(() -> {
          inboundReady.tryEmitValue(null);
          try {
            var reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8));
            while (!isClosing.get()) {
              try {
                String line = readLine(reader, inputMaxSize);
                if (line == null || isClosing.get()) {
                  break;
                }

                logger.debug("Received JSON message: {}", line);

                try {
                  McpSchema.JSONRPCMessage message = McpSchema.deserializeJsonRpcMessage(jsonMapper,
                    line);
                  if (!this.inboundSink.tryEmitNext(message).isSuccess()) {
                    break;
                  }

                } catch (Exception e) {
                  logIfNotClosing("Error processing inbound message", e);
                  break;
                }
              } catch (MaxSizeExceededException e) {
                logIfNotClosing("Inbound message exceeds the maximum allowed size", e);
                break;
              } catch (IOException e) {
                logIfNotClosing("Error reading from stdin", e);
                break;
              }
            }
          } catch (Exception e) {
            logIfNotClosing("Error in inbound processing", e);
          } finally {
            finishInboundProcessing();
          }
        });
      }
    }

    private void finishInboundProcessing() {
      isClosing.set(true);
      try {
        session.get().close();
      } finally {
        inboundSink.tryEmitComplete();
        try {
          if (shutdownCallback != null) {
            McpLogger.getInstance().info("Stdio reader stopped, initiating graceful shutdown");
            shutdownCallback.run();
          }
        } catch (RuntimeException e) {
          logger.error("Error during graceful shutdown", e);
        } finally {
          // Disposing the scheduler interrupts the reader thread, so do it after SonarQube cleanup.
          inboundScheduler.dispose();
        }
      }
    }

    /**
     * Starts the outbound processing thread that writes JSON-RPC messages to stdout.
     * Messages are serialized to JSON and written with a newline delimiter.
     */
    private void startOutboundProcessing() {
      Function<Flux<JSONRPCMessage>, Flux<JSONRPCMessage>> outboundConsumer = messages -> messages // @formatter:off
        .doOnSubscribe(subscription -> outboundReady.tryEmitValue(null))
        .publishOn(outboundScheduler)
        .handle((message, sink) -> {
          if (message != null && !isClosing.get()) {
            try {
              String jsonMessage = jsonMapper.writeValueAsString(message);
              // Escape any embedded newlines in the JSON message as per spec
              jsonMessage = jsonMessage.replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n");

              synchronized (outputStream) {
                outputStream.write(jsonMessage.getBytes(StandardCharsets.UTF_8));
                outputStream.write("\n".getBytes(StandardCharsets.UTF_8));
                outputStream.flush();
              }
              sink.next(message);
            } catch (IOException e) {
              if (!isClosing.get()) {
                logger.error("Error writing message", e);
                sink.error(new RuntimeException(e));
              } else {
                logger.debug("Stream closed during shutdown", e);
              }
            }
          } else if (isClosing.get()) {
            sink.complete();
          }
        })
        .doOnComplete(() -> {
          isClosing.set(true);
          outboundScheduler.dispose();
        })
        .doOnError(e -> {
          if (!isClosing.get()) {
            logger.error("Error in outbound processing", e);
            isClosing.set(true);
            outboundScheduler.dispose();
          }
        })
        .map(JSONRPCMessage.class::cast);

      outboundConsumer.apply(outboundSink.asFlux()).subscribe();
    } // @formatter:on

    /**
     * Read line with a max size.
     */
    private static String readLine(BufferedReader reader, int maxSize) throws IOException {
      StringBuilder sb = new StringBuilder();
      int c;
      while ((c = reader.read()) != -1) {
        if (c == '\n') {
          return sb.toString();
        }
        if (c == '\r') {
          // Consume an optional trailing '\n' so that "\r\n" is treated as a
          // single terminator, mirroring BufferedReader#readLine().
          reader.mark(1);
          int next = reader.read();
          if (next != '\n' && next != -1) {
            reader.reset();
          }
          return sb.toString();
        }
        if (sb.length() >= maxSize) {
          throw new MaxSizeExceededException(
            "Inbound message exceeds the maximum allowed size of " + maxSize + " characters");
        }
        sb.append((char) c);
      }
      return sb.isEmpty() ? null : sb.toString();
    }

    private void logIfNotClosing(String message, Exception e) {
      if (!isClosing.get()) {
        logger.error(message, e);
      }
    }

  }

  private static class MaxSizeExceededException extends IOException {
    MaxSizeExceededException(String message) {
      super(message);
    }
  }

}
