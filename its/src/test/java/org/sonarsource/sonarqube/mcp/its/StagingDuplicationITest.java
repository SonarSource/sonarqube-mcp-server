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
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class StagingDuplicationITest {

  @Test
  void should_find_duplicate_files_and_show_the_matching_blocks(@TempDir Path workspace, @TempDir Path storage) throws IOException, InterruptedException {
    try (var project = SonarCloudStagingProject.createAnalyzed(workspace);
      var client = SonarCloudStagingTestClient.start(storage, "duplications", true)) {
      var dailyReport = project.projectKey() + ":src/main/java/sample/DailyReport.java";
      var weeklyReport = project.projectKey() + ":src/main/java/sample/WeeklyReport.java";

      var search = client.call("search_duplicated_files", Map.of("projectKey", project.projectKey()));
      assertThat(search.getAsJsonArray("files"))
        .extracting(entry -> entry.getAsJsonObject().get("key").getAsString())
        .contains(dailyReport, weeklyReport);

      var details = client.call("get_duplications", Map.of("key", dailyReport, "branch", SonarCloudStagingProject.MAIN_BRANCH));
      assertThat(details.getAsJsonArray("duplications")).anySatisfy(duplication -> {
        var blocks = duplication.getAsJsonObject().getAsJsonArray("blocks");
        assertThat(blocks).allSatisfy(entry -> {
          var block = entry.getAsJsonObject();
          assertThat(block.get("from").getAsInt()).isPositive();
          assertThat(block.get("size").getAsInt()).isGreaterThanOrEqualTo(10);
        }).extracting(entry -> entry.getAsJsonObject().get("fileKey").getAsString())
          .contains(dailyReport, weeklyReport);
      });
    }
  }

}
