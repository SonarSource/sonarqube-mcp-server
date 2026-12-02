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
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class StagingProjectITest {

  private static SonarCloudStagingProject project;
  private static SonarCloudStagingTestClient client;

  @BeforeAll
  static void prepareAnalyzedProject(@TempDir Path workspace, @TempDir Path storage) throws IOException, InterruptedException {
    project = SonarCloudStagingProject.createAnalyzed(workspace);
    client = SonarCloudStagingTestClient.start(storage, "projects,quality-gates,measures,issues", true);
  }

  @AfterAll
  static void cleanUp() throws IOException, InterruptedException {
    try {
      if (client != null) {
        client.close();
      }
    } finally {
      if (project != null) {
        project.close();
      }
    }
  }

  @Test
  void should_list_the_analyzed_main_branch() {
    var response = client.call("list_branches", Map.of("projectKey", project.projectKey()));

    assertThat(response.get("projectKey").getAsString()).isEqualTo(project.projectKey());
    assertThat(response.getAsJsonArray("branches")).anySatisfy(entry -> {
      var branch = entry.getAsJsonObject();
      assertThat(branch.get("name").getAsString()).isEqualTo(SonarCloudStagingProject.MAIN_BRANCH);
      assertThat(branch.get("isMain").getAsBoolean()).isTrue();
      assertThat(branch.get("analysisDate").getAsString()).isNotBlank();
    });
  }

  @Test
  void should_report_no_evaluated_quality_gate_for_the_first_analysis() {
    var response = client.call("get_project_quality_gate_status", Map.of("projectKey", project.projectKey()));

    assertThat(response.get("status").getAsString()).isEqualTo("NONE");
    assertThat(response.getAsJsonArray("conditions")).isEmpty();
  }

  @Test
  void should_read_the_analyzed_lines_of_code() {
    var response = client.call("get_component_measures", Map.of("projectKey", project.projectKey(), "metricKeys", List.of("ncloc")));

    assertThat(response.getAsJsonObject("component").get("key").getAsString()).isEqualTo(project.projectKey());
    assertThat(response.getAsJsonArray("measures")).singleElement().satisfies(entry -> {
      var measure = entry.getAsJsonObject();
      assertThat(measure.get("metric").getAsString()).isEqualTo("ncloc");
      assertThat(measure.get("value").getAsInt()).isPositive();
    });
  }

  @Test
  void should_find_an_issue_in_the_analyzed_file() {
    var response = client.call("search_sonar_issues_in_projects", Map.of("projectKeys", List.of(project.projectKey())));

    assertThat(response.getAsJsonArray("issues")).anySatisfy(entry -> {
      var issue = entry.getAsJsonObject();
      assertThat(issue.get("project").getAsString()).isEqualTo(project.projectKey());
      assertThat(issue.get("component").getAsString()).isEqualTo(project.fileKey());
      assertThat(issue.get("rule").getAsString()).isEqualTo(SonarCloudStagingProject.ISSUE_RULE);
      assertThat(issue.get("key").getAsString()).isNotBlank();
    });
  }

}
