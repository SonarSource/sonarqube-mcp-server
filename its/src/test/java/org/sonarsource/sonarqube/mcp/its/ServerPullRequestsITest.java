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

import com.google.gson.JsonPrimitive;
import io.modelcontextprotocol.client.McpSyncClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.branches.ListBranchesTool;
import org.sonarsource.sonarqube.mcp.tools.pullrequests.ListPullRequestsTool;
import org.sonarsource.sonarqube.mcp.tools.qualitygates.ProjectStatusTool;
import org.sonarsource.sonarqube.mcp.tools.sources.GetRawSourceTool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

@EnabledIfSystemProperty(named = "sonarqube.it.serverVersion", matches = ".+")
class ServerPullRequestsITest {

  private static final String BRANCH = "mcp-server-branch";
  private static final String PR_BRANCH = "mcp-server-pr";
  private static final String PR_KEY = "1";
  private static final String MAIN_MARKER = "Hello from the MCP staging fixture";
  private static final String BRANCH_MARKER = "MCP Server branch revision";
  private static final String PR_MARKER = "MCP Server pull request revision";

  @Test
  void should_discover_and_read_analyzed_branches_and_pull_requests(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation);
      var project = ServerProject.createAnalyzed(server, workspace);
      var client = server.newClient(storage, "projects,quality-gates,sources", true)) {
      var source = Files.readString(workspace.resolve(ServerProject.FILE_PATH));
      project.analyzeBranch(workspace, BRANCH, source.replace(MAIN_MARKER, BRANCH_MARKER));
      project.analyzePullRequest(workspace, PR_BRANCH, PR_KEY, source.replace(MAIN_MARKER, PR_MARKER));

      await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
        var branches = call(client, ListBranchesTool.TOOL_NAME, Map.of(ListBranchesTool.PROJECT_KEY_PROPERTY, project.projectKey()));
        assertThat(branches.get("projectKey").getAsString()).isEqualTo(project.projectKey());
        assertThat(branches.getAsJsonArray("branches")).extracting(entry -> entry.getAsJsonObject().get("name").getAsString())
          .containsExactlyInAnyOrder(ServerProject.MAIN_BRANCH, BRANCH);

        var pullRequests = call(client, ListPullRequestsTool.TOOL_NAME, Map.of(ListPullRequestsTool.PROJECT_KEY_PROPERTY, project.projectKey()));
        assertThat(pullRequests.get("projectKey").getAsString()).isEqualTo(project.projectKey());
        assertThat(pullRequests.get("totalPullRequests").getAsInt()).isEqualTo(1);
        assertThat(pullRequests.getAsJsonArray("pullRequests")).singleElement().satisfies(entry -> {
          var pullRequest = entry.getAsJsonObject();
          assertThat(pullRequest.get("key").getAsString()).isEqualTo(PR_KEY);
          assertThat(pullRequest.get("branch").getAsString()).isEqualTo(PR_BRANCH);
        });

        assertRawSource(client, project.fileKey(), GetRawSourceTool.BRANCH_PROPERTY, BRANCH, BRANCH_MARKER);
        assertRawSource(client, project.fileKey(), GetRawSourceTool.PULL_REQUEST_PROPERTY, PR_KEY, PR_MARKER);
        assertEvaluatedQualityGate(client, project.projectKey());
      });
    }
  }

  private static void assertRawSource(McpSyncClient client, String fileKey,
    String contextProperty, String context, String marker) {
    var response = call(client, GetRawSourceTool.TOOL_NAME, Map.of(GetRawSourceTool.KEY_PROPERTY, fileKey, contextProperty, context));
    assertThat(response.get("fileKey").getAsString()).isEqualTo(fileKey);
    assertThat(response.get("sourceCode").getAsString()).contains(marker);
  }

  private static void assertEvaluatedQualityGate(McpSyncClient client, String projectKey) {
    var gate = call(client, ProjectStatusTool.TOOL_NAME, Map.of(
      ProjectStatusTool.PROJECT_KEY_PROPERTY, projectKey, ProjectStatusTool.PULL_REQUEST_PROPERTY, PR_KEY));

    assertThat(gate.get("status").getAsString()).isIn("OK", "ERROR");
    assertThat(gate.getAsJsonArray("conditions")).anySatisfy(entry -> {
      var condition = entry.getAsJsonObject();
      assertThat(condition.get("metricKey").getAsString()).isNotBlank();
      assertThat(condition.get("status").getAsString()).isIn("OK", "ERROR");
      assertThat(condition.get("actualValue")).isInstanceOfSatisfying(JsonPrimitive.class,
        actualValue -> assertThat(actualValue.getAsString()).isNotBlank());
    });
  }

}
