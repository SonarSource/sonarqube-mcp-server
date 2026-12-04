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

import com.google.gson.JsonElement;
import io.modelcontextprotocol.client.McpSyncClient;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerIssueTriageITest {

  @Test
  void should_accept_and_reopen_an_issue(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation);
      var project = ServerProject.create(server);
      var client = server.newClient(storage, "issues", false)) {
      project.useIssueProfile();
      project.analyze(workspace);
      var issueKey = findOpenIssueKey(client, project);
      transitionAndVerify(client, project, issueKey, "accept", "ACCEPTED");
      transitionAndVerify(client, project, issueKey, "reopen", "OPEN");
    }
  }

  private static String findOpenIssueKey(McpSyncClient client, ServerProject project) {
    var response = call(client, "search_sonar_issues_in_projects", Map.of("files", List.of(project.fileKey()), "issueStatuses", List.of("OPEN")));
    var issues = response.getAsJsonArray("issues").asList().stream()
      .map(JsonElement::getAsJsonObject)
      .filter(issue -> ServerProject.ISSUE_RULE.equals(issue.get("rule").getAsString()))
      .toList();
    assertThat(issues).singleElement().satisfies(issue -> {
      assertThat(issue.get("project").getAsString()).isEqualTo(project.projectKey());
      assertThat(issue.get("component").getAsString()).isEqualTo(project.fileKey());
      assertThat(issue.get("key").getAsString()).isNotBlank();
    });
    return issues.getFirst().get("key").getAsString();
  }

  private static void transitionAndVerify(McpSyncClient client, ServerProject project, String issueKey, String action, String status) {
    Map<String, Object> query = Map.of("projectKeys", List.of(project.projectKey()), "issueKey", List.of(issueKey), "issueStatuses", List.of(status));
    assertThat(call(client, "search_sonar_issues_in_projects", query).getAsJsonArray("issues")).isEmpty();

    var transition = call(client, "change_sonar_issue_status", Map.of("key", issueKey, "status", action));
    assertThat(transition.get("success").getAsBoolean()).isTrue();
    assertThat(transition.get("issueKey").getAsString()).isEqualTo(issueKey);
    assertThat(transition.get("newStatus").getAsString()).isEqualTo(action);

    await().alias("Server issue reaches " + status).atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
      var response = call(client, "search_sonar_issues_in_projects", query);
      assertThat(response.getAsJsonArray("issues")).singleElement()
        .satisfies(entry -> assertThat(entry.getAsJsonObject().get("key").getAsString()).isEqualTo(issueKey));
    });
  }

}
