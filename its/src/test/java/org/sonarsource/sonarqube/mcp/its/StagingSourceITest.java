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
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class StagingSourceITest {

  private static SonarCloudStagingProject project;
  private static SonarCloudStagingTestClient client;
  private static String expectedSource;

  @BeforeAll
  static void prepareAnalyzedProject(@TempDir Path workspace, @TempDir Path storage) throws IOException, InterruptedException {
    project = SonarCloudStagingProject.createAnalyzed(workspace);
    expectedSource = Files.readString(workspace.resolve(SonarCloudStagingProject.FILE_PATH)).replace("\r\n", "\n");
    client = SonarCloudStagingTestClient.start(storage, "sources", true);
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
  void should_read_the_analyzed_source_file() {
    var response = client.call("get_raw_source", Map.of("key", project.fileKey(), "branch", SonarCloudStagingProject.MAIN_BRANCH));

    assertThat(response.get("fileKey").getAsString()).isEqualTo(project.fileKey());
    var rawSource = response.get("sourceCode").getAsString().replace("\r\n", "\n");
    // Cloud may add a line terminator for the file's final empty line.
    assertThat(rawSource).isIn(expectedSource, expectedSource + "\n");
  }

  @Test
  void should_read_the_git_revision_for_each_requested_source_line() {
    var response = client.call("get_scm_info", Map.of("key", project.fileKey(), "commits_by_line", true, "from", 2, "to", 3));

    assertThat(response.getAsJsonArray("scmLines")).extracting(
      entry -> entry.getAsJsonObject().get("lineNumber").getAsInt(),
      entry -> entry.getAsJsonObject().get("revision").getAsString())
      .containsExactly(tuple(2, project.revision()), tuple(3, project.revision()));
  }

}
