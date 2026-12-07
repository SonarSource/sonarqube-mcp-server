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

import com.google.gson.JsonObject;
import io.modelcontextprotocol.client.McpSyncClient;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.webhooks.CreateWebhookTool;
import org.sonarsource.sonarqube.mcp.tools.webhooks.ListWebhooksTool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerWebhooksITest {

  private static final String PROJECT = "mcp-server-webhooks-it";
  private static final String WEBHOOK_URL = "https://example.invalid/sonarqube-mcp-server-test";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

  private static LocalSonarQubeServer server;
  private static McpSyncClient client;

  @BeforeAll
  static void startServer(@TempDir Path installation, @TempDir Path storage) throws IOException, InterruptedException {
    server = LocalSonarQubeServer.start(installation);
    // This dedicated Server never analyzes a project, so the webhook cannot trigger a delivery.
    createProject();
    client = server.newClient(storage, "webhooks", false);
  }

  @AfterAll
  static void stopServer() {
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
  void should_create_and_list_a_project_webhook() {
    assertCreateAndListWebhook("project-webhook", Map.of(CreateWebhookTool.PROJECT_PROPERTY, PROJECT),
      Map.of(ListWebhooksTool.PROJECT_PROPERTY, PROJECT));
  }

  @Test
  void should_create_and_list_an_instance_webhook() {
    assertCreateAndListWebhook("instance-webhook", Map.of(), Map.of());
  }

  private static void assertCreateAndListWebhook(String name, Map<String, Object> createScope, Map<String, Object> listScope) {
    var secret = UUID.randomUUID().toString();
    var arguments = new HashMap<>(createScope);
    arguments.put(CreateWebhookTool.NAME_PROPERTY, name);
    arguments.put(CreateWebhookTool.URL_PROPERTY, WEBHOOK_URL);
    arguments.put(CreateWebhookTool.SECRET_PROPERTY, secret);
    var created = call(client, CreateWebhookTool.TOOL_NAME, arguments);
    assertWebhookDetails(created, name, secret);
    var key = created.get("key").getAsString();
    assertThat(key).isNotBlank();

    var listed = call(client, ListWebhooksTool.TOOL_NAME, listScope);
    assertFalse(listed.toString().contains(secret), "Listed response contains the signing secret");
    assertThat(listed.getAsJsonArray("webhooks")).anySatisfy(entry -> {
      var webhook = entry.getAsJsonObject();
      assertThat(webhook.get("key").getAsString()).isEqualTo(key);
      assertWebhookDetails(webhook, name, secret);
    });
  }

  private static void assertWebhookDetails(JsonObject webhook, String name, String secret) {
    assertFalse(webhook.toString().contains(secret), "Webhook response contains the signing secret");
    assertThat(webhook.keySet()).doesNotContain("secret");
    assertThat(webhook.get("name").getAsString()).isEqualTo(name);
    assertThat(webhook.get("url").getAsString()).isEqualTo(WEBHOOK_URL);
    assertThat(webhook.get("hasSecret").getAsBoolean()).isTrue();
  }

  private static void createProject() throws IOException, InterruptedException {
    var request = HttpRequest.newBuilder(URI.create(server.url() + "/api/projects/create")).timeout(REQUEST_TIMEOUT)
      .header("Authorization", "Bearer " + server.token())
      .header("Content-Type", "application/x-www-form-urlencoded")
      .POST(HttpRequest.BodyPublishers.ofString("name=" + PROJECT + "&project=" + PROJECT + "&visibility=private"))
      .build();
    try (var http = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
      var response = http.send(request, HttpResponse.BodyHandlers.discarding());
      assertThat(response.statusCode()).as("create the disposable webhook test project").isBetween(200, 299);
    }
  }

}
