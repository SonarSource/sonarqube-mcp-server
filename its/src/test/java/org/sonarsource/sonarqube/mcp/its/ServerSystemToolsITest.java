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
package org.sonarsource.sonarqube.mcp.its;

import io.modelcontextprotocol.client.McpSyncClient;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.serverapi.system.SystemApi;

import static org.assertj.core.api.Assertions.assertThat;

class ServerSystemToolsITest {

  private static LocalSonarQubeServer server;
  private static McpSyncClient client;

  @BeforeAll
  static void startLocalServer(@TempDir Path installation, @TempDir Path storage) throws IOException, InterruptedException {
    server = LocalSonarQubeServer.start(installation);
    client = server.newClient(storage, "system", true);
  }

  @AfterAll
  static void stopLocalServer() {
    try {
      if (client != null) {
        client.close();
      }
    } finally {
      if (server != null) {
        server.close();
      }
    }
  }

  @Test
  void should_read_the_running_server_status() {
    var response = LocalSonarQubeServer.call(client, "get_system_status", Map.of());

    assertThat(response.get("status").getAsString()).isEqualTo("UP");
    assertThat(response.get("version").getAsString()).isEqualTo(LocalSonarQubeServer.VERSION);
    assertThat(response.get("id").getAsString()).isNotBlank();
  }

  @Test
  void should_ping_the_running_server_that_requires_authentication() throws IOException, InterruptedException {
    var anonymousPing = HttpRequest.newBuilder(URI.create(server.url() + SystemApi.PING_PATH))
      .timeout(Duration.ofSeconds(10)).GET().build();
    try (var http = HttpClient.newHttpClient()) {
      var anonymousResponse = http.send(anonymousPing, HttpResponse.BodyHandlers.discarding());
      assertThat(anonymousResponse.statusCode()).isEqualTo(401);
    }

    var response = LocalSonarQubeServer.call(client, "ping_system", Map.of());

    assertThat(response.get("response").getAsString()).isEqualTo("pong");
  }

  @Test
  void should_read_the_server_health() {
    var response = LocalSonarQubeServer.call(client, "get_system_health", Map.of());

    assertThat(response.get("health").getAsString()).isEqualTo("GREEN");
  }

  @Test
  void should_read_server_and_database_information() {
    var response = LocalSonarQubeServer.call(client, "get_system_info", Map.of());

    assertThat(response.getAsJsonArray("sections"))
      .extracting(section -> section.getAsJsonObject().get("name").getAsString())
      .contains("System", "Database");
  }

  @Test
  void should_read_application_logs() {
    var response = LocalSonarQubeServer.call(client, "get_system_logs", Map.of("name", "app"));

    assertThat(response.get("logType").getAsString()).isEqualTo("app");
    assertThat(response.get("content").getAsString().lines().filter(line -> line.contains("SonarQube is operational")))
      .as("application log readiness marker").isNotEmpty();
  }

}
