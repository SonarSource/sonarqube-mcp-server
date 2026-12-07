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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.branches.ListBranchesTool;
import org.sonarsource.sonarqube.mcp.tools.pullrequests.ListPullRequestsTool;
import org.sonarsource.sonarqube.mcp.tools.qualitygates.ProjectStatusTool;
import org.sonarsource.sonarqube.mcp.tools.sources.GetRawSourceTool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

class StagingPullRequestsITest {

  private static final String BRANCH = "mcp-staging-branch";
  private static final String PASSING_PR_BRANCH = "mcp-staging-pr-pass";
  private static final String PASSING_PR_KEY = "1";
  private static final String FAILING_PR_BRANCH = "mcp-staging-pr-fail";
  private static final String FAILING_PR_KEY = "2";
  private static final String MAIN_MARKER = "Hello from the MCP staging fixture";
  private static final String BRANCH_MARKER = "MCP staging branch revision";
  private static final String PASSING_PR_MARKER = "MCP staging pull request revision";
  private static final String FAILING_PR_MARKER = "MCP staging pull request revision with more new lines";

  @Test
  void should_discover_and_read_analyzed_branches_and_pull_requests(@TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var project = SonarCloudStagingProject.createAnalyzed(workspace);
      var client = SonarCloudStagingTestClient.start(storage, "projects,quality-gates,sources", true)) {
      project.limitNewLinesInQualityGate(3);
      var source = Files.readString(workspace.resolve(SonarCloudStagingProject.FILE_PATH));
      project.analyzeBranch(workspace, BRANCH, source.replace(MAIN_MARKER, BRANCH_MARKER));
      project.analyzePullRequest(workspace, PASSING_PR_BRANCH, PASSING_PR_KEY, source.replace(MAIN_MARKER, PASSING_PR_MARKER));
      project.analyzePullRequest(workspace, FAILING_PR_BRANCH, FAILING_PR_KEY, failingPullRequestSource(source));

      await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
        var branches = client.call(ListBranchesTool.TOOL_NAME, Map.of(ListBranchesTool.PROJECT_KEY_PROPERTY, project.projectKey()));
        assertThat(branches.get("projectKey").getAsString()).isEqualTo(project.projectKey());
        assertThat(branches.getAsJsonArray("branches")).extracting(entry -> entry.getAsJsonObject().get("name").getAsString())
          .containsExactlyInAnyOrder(SonarCloudStagingProject.MAIN_BRANCH, BRANCH);

        var pullRequests = client.call(ListPullRequestsTool.TOOL_NAME, Map.of(ListPullRequestsTool.PROJECT_KEY_PROPERTY, project.projectKey()));
        assertThat(pullRequests.get("projectKey").getAsString()).isEqualTo(project.projectKey());
        assertThat(pullRequests.get("totalPullRequests").getAsInt()).isEqualTo(2);
        assertThat(pullRequests.getAsJsonArray("pullRequests")).extracting(
          entry -> entry.getAsJsonObject().get("key").getAsString(),
          entry -> entry.getAsJsonObject().get("branch").getAsString())
          .containsExactlyInAnyOrder(tuple(PASSING_PR_KEY, PASSING_PR_BRANCH), tuple(FAILING_PR_KEY, FAILING_PR_BRANCH));

        assertRawSource(client, project.fileKey(), GetRawSourceTool.BRANCH_PROPERTY, BRANCH, BRANCH_MARKER);
        assertRawSource(client, project.fileKey(), GetRawSourceTool.PULL_REQUEST_PROPERTY, PASSING_PR_KEY, PASSING_PR_MARKER);
        assertRawSource(client, project.fileKey(), GetRawSourceTool.PULL_REQUEST_PROPERTY, FAILING_PR_KEY, FAILING_PR_MARKER);
        assertEvaluatedQualityGate(client, project.projectKey(), PASSING_PR_KEY, "OK");
        assertEvaluatedQualityGate(client, project.projectKey(), FAILING_PR_KEY, "ERROR");
      });
    }
  }

  private static void assertRawSource(SonarCloudStagingTestClient client, String fileKey,
    String contextProperty, String context, String marker) {
    var response = client.call(GetRawSourceTool.TOOL_NAME, Map.of(GetRawSourceTool.KEY_PROPERTY, fileKey, contextProperty, context));
    assertThat(response.get("fileKey").getAsString()).isEqualTo(fileKey);
    assertThat(response.get("sourceCode").getAsString()).contains(marker);
  }

  private static void assertEvaluatedQualityGate(SonarCloudStagingTestClient client, String projectKey, String pullRequest, String expectedStatus) {
    var gate = client.call(ProjectStatusTool.TOOL_NAME, Map.of(
      ProjectStatusTool.PROJECT_KEY_PROPERTY, projectKey, ProjectStatusTool.PULL_REQUEST_PROPERTY, pullRequest));

    assertThat(gate.get("status").getAsString()).isEqualTo(expectedStatus);
    assertThat(gate.getAsJsonArray("conditions")).singleElement().satisfies(entry -> {
      var condition = entry.getAsJsonObject();
      assertThat(condition.get("metricKey").getAsString()).isEqualTo("new_lines");
      assertThat(condition.get("status").getAsString()).isEqualTo(expectedStatus);
      assertThat(condition.get("actualValue").getAsInt()).isPositive();
    });
  }

  private static String failingPullRequestSource(String source) {
    return source.replace(MAIN_MARKER, FAILING_PR_MARKER).replace("\n}\n", """

        public static int countItems(boolean hasItems) {
          if (hasItems) {
            return 1;
          }
          return 0;
        }
      }
      """);
  }

}
