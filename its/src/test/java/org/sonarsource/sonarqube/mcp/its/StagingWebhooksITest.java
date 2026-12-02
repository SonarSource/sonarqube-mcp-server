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
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.webhooks.CreateWebhookTool;
import org.sonarsource.sonarqube.mcp.tools.webhooks.ListWebhooksTool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

class StagingWebhooksITest {

  private static final String WEBHOOK_URL = "https://example.invalid/sonarqube-mcp-staging-test";

  @Test
  void should_create_and_list_a_project_webhook(@TempDir Path storage) throws IOException, InterruptedException {
    // The project is provisioned without analysis, so it never triggers a delivery.
    try (var project = SonarCloudStagingProject.create();
      var client = SonarCloudStagingTestClient.start(storage, "webhooks", false)) {
      var name = project.projectKey() + "-webhook";
      try {
        var created = client.call(CreateWebhookTool.TOOL_NAME, Map.of(
          CreateWebhookTool.PROJECT_PROPERTY, project.projectKey(),
          CreateWebhookTool.NAME_PROPERTY, name,
          CreateWebhookTool.URL_PROPERTY, WEBHOOK_URL,
          CreateWebhookTool.SECRET_PROPERTY, UUID.randomUUID().toString()));
        var webhookKey = created.get("key").getAsString();
        assertThat(webhookKey).isNotBlank();

        assertWebhookDetails(created, name);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
          var listed = client.call(ListWebhooksTool.TOOL_NAME, Map.of(ListWebhooksTool.PROJECT_PROPERTY, project.projectKey()));
          assertThat(listed.getAsJsonArray("webhooks")).singleElement().satisfies(entry -> {
            var webhook = entry.getAsJsonObject();
            assertThat(webhook.get("key").getAsString()).isEqualTo(webhookKey);
            assertWebhookDetails(webhook, name);
          });
        });
      } finally {
        project.deleteWebhookNamed(name);
      }
    }
  }

  private static void assertWebhookDetails(JsonObject webhook, String name) {
    assertThat(webhook.get("name").getAsString()).isEqualTo(name);
    assertThat(webhook.get("url").getAsString()).isEqualTo(WEBHOOK_URL);
    assertThat(webhook.get("hasSecret").getAsBoolean()).isTrue();
    assertThat(webhook.keySet()).doesNotContain("secret");
  }

}
