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
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

class StagingConnectedAnalysisITest {

  @Test
  void should_analyze_java_with_the_staging_project_quality_profile(@TempDir Path storage) throws IOException, InterruptedException {
    try (var project = SonarCloudStagingProject.create();
      var client = SonarCloudStagingTestClient.startWithLocalAnalysis(storage)) {
      var file = """
        public class Report {
          public static int total() {
            return 1;
          }
        }
        """;
      await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofSeconds(3)).untilAsserted(() -> {
        var result = client.call("analyze_code_snippet", Map.of(
          "projectKey", project.projectKey(), "fileContent", file, "language", "java", "scope", "MAIN"));

        assertThat(result.get("issueCount").getAsInt()).isPositive();
        assertThat(result.getAsJsonArray("issues")).extracting(issue -> issue.getAsJsonObject().get("ruleKey").getAsString())
          .contains(SonarCloudStagingProject.ISSUE_RULE);
      });
    }
  }

}
