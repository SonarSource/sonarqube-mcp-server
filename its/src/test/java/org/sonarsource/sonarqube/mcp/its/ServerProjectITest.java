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
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.projects.SearchMyProjectsTool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerProjectITest {

  @Test
  void should_read_the_project_before_and_after_analysis(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation);
      var project = ServerProject.create(server);
      var client = server.newClient(storage, "projects,quality-gates,measures,issues", true)) {
      var before = call(client, "get_project_quality_gate_status", Map.of("projectKey", project.projectKey()));
      assertThat(before.get("status").getAsString()).isEqualTo("NONE");
      assertThat(before.getAsJsonArray("conditions")).isEmpty();

      configureQualityGate(project);
      project.useIssueProfile();
      project.analyze(workspace);

      assertProjectDiscovery(client, project);
      assertMainBranch(client, project);
      assertQualityGate(client, project);
      assertLinesOfCode(client, project);
      assertIssue(client, project);
    }
  }

  private static void assertProjectDiscovery(McpSyncClient client, ServerProject project) {
    var response = call(client, SearchMyProjectsTool.TOOL_NAME, Map.of(
      SearchMyProjectsTool.SEARCH_QUERY_PROPERTY, project.projectKey(),
      SearchMyProjectsTool.PAGE_INDEX_PROPERTY, 1,
      SearchMyProjectsTool.PAGE_SIZE_PROPERTY, 1));
    assertThat(response.getAsJsonArray("projects")).singleElement().satisfies(entry ->
      assertThat(entry.getAsJsonObject().get("key").getAsString()).isEqualTo(project.projectKey()));
    var paging = response.getAsJsonObject("paging");
    assertThat(paging.get("total").getAsInt()).isEqualTo(1);
    assertThat(paging.get("hasNextPage").getAsBoolean()).isFalse();
  }

  private static void configureQualityGate(ServerProject project) throws IOException, InterruptedException {
    var name = "MCP fixture coverage gate";
    project.post("/api/qualitygates/create", Map.of("name", name));
    project.post("/api/qualitygates/create_condition", Map.of("gateName", name, "metric", "coverage", "op", "LT", "error", "1"));
    project.post("/api/qualitygates/select", Map.of("gateName", name, "projectKey", project.projectKey()));
  }

  private static void assertMainBranch(McpSyncClient client, ServerProject project) {
    var response = call(client, "list_branches", Map.of("projectKey", project.projectKey()));
    assertThat(response.get("projectKey").getAsString()).isEqualTo(project.projectKey());
    assertThat(response.getAsJsonArray("branches")).singleElement().satisfies(entry -> {
      var branch = entry.getAsJsonObject();
      assertThat(branch.get("name").getAsString()).isEqualTo(ServerProject.MAIN_BRANCH);
      assertThat(branch.get("isMain").getAsBoolean()).isTrue();
      assertThat(branch.get("analysisDate").getAsString()).isNotBlank();
    });
  }

  private static void assertQualityGate(McpSyncClient client, ServerProject project) {
    var response = call(client, "get_project_quality_gate_status", Map.of("projectKey", project.projectKey()));
    assertThat(response.get("status").getAsString()).isEqualTo("OK");
    assertThat(response.getAsJsonArray("conditions")).singleElement().satisfies(entry -> {
      var condition = entry.getAsJsonObject();
      assertThat(condition.get("metricKey").getAsString()).isEqualTo("coverage");
      assertThat(condition.get("status").getAsString()).isEqualTo("OK");
      assertThat(condition.get("actualValue").getAsDouble()).isGreaterThan(1).isLessThan(100);
    });
  }

  private static void assertLinesOfCode(McpSyncClient client, ServerProject project) {
    var response = call(client, "get_component_measures", Map.of("projectKey", project.projectKey(), "metricKeys", List.of("ncloc")));
    var component = response.getAsJsonObject("component");
    assertThat(component.get("key").getAsString()).isEqualTo(project.projectKey());
    assertThat(response.getAsJsonArray("measures")).singleElement().satisfies(entry -> {
      var measure = entry.getAsJsonObject();
      assertThat(measure.get("metric").getAsString()).isEqualTo("ncloc");
      assertThat(measure.get("value").getAsInt()).isPositive();
    });
  }

  private static void assertIssue(McpSyncClient client, ServerProject project) {
    var response = call(client, "search_sonar_issues_in_projects", Map.of("projectKeys", List.of(project.projectKey())));
    assertThat(response.getAsJsonArray("issues")).anySatisfy(entry -> {
      var issue = entry.getAsJsonObject();
      assertThat(issue.get("project").getAsString()).isEqualTo(project.projectKey());
      assertThat(issue.get("component").getAsString()).isEqualTo(project.fileKey());
      assertThat(issue.get("rule").getAsString()).isEqualTo(ServerProject.ISSUE_RULE);
      assertThat(issue.get("key").getAsString()).isNotBlank();
    });
  }

}
