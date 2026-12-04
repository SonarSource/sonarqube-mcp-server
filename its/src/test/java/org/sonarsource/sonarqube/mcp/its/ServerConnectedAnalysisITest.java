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
import static org.awaitility.Awaitility.await;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerConnectedAnalysisITest {

  @Test
  void should_use_the_servers_project_quality_profile_for_java_analysis(@TempDir Path installation, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation);
      var project = ServerProject.create(server);
      var client = server.newClientWithLocalAnalysis(storage)) {
      var file = """
        public class Report {
          public static int total() {
            return 1;
          }
        }
        """;
      Map<String, Object> arguments = Map.of(
        "projectKey", project.projectKey(), "fileContent", file, "language", "java", "scope", "MAIN");
      await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofSeconds(3)).untilAsserted(() -> {
        var result = call(client, "analyze_code_snippet", arguments);
        assertThat(result.getAsJsonArray("issues")).extracting(issue -> issue.getAsJsonObject().get("ruleKey").getAsString())
          .contains(ServerProject.ISSUE_RULE);
      });

      var profile = "MCP snippet integration test";
      project.post("/api/qualityprofiles/create", Map.of("language", "java", "name", profile));
      project.post("/api/qualityprofiles/add_project", Map.of("language", "java", "qualityProfile", profile, "project", project.projectKey()));

      var result = call(client, "analyze_code_snippet", arguments);
      assertThat(result.getAsJsonArray("issues")).extracting(issue -> issue.getAsJsonObject().get("ruleKey").getAsString())
        .doesNotContain(ServerProject.ISSUE_RULE);
    }
  }

}
