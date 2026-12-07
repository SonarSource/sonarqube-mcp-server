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
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledOnOs(OS.LINUX)
class StagingVortexITest {

  private static SonarCloudStagingProject project;
  private static SonarCloudStagingTestClient client;

  @BeforeAll
  static void prepareAnalyzedProject(@TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException, URISyntaxException {
    project = SonarCloudStagingProject.createAnalyzed(workspace);
    client = SonarCloudStagingTestClient.startWithVortex(storage, workspace, project.projectKey());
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
  void should_read_guidelines_for_the_staging_project_through_the_proxy() {
    var guidelines = client.callText("get_guidelines", Map.of(
      "mode", "project_based", "languages", List.of("java"), "file_paths", List.of(SonarCloudStagingProject.FILE_PATH)));

    assertThat(guidelines).contains("Java: Utility classes should not have public constructors");
  }

  @Test
  void should_run_vortex_analysis_with_staging_branch_context() {
    var response = client.call("run_advanced_code_analysis", Map.of(
      "branch", SonarCloudStagingProject.MAIN_BRANCH, "filePath", SonarCloudStagingProject.FILE_PATH, "fileScope", "MAIN"));

    assertThat(response.has("analysisErrors")).as("Vortex response: %s", response).isFalse();
    assertThat(response.getAsJsonArray("issues")).extracting(issue -> issue.getAsJsonObject().get("rule").getAsString())
      .contains(SonarCloudStagingProject.ISSUE_RULE);
  }

}
