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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class StagingAgenticReadinessITest {

  @Test
  void should_reject_an_unbound_project_without_creating_an_assessment(@TempDir Path storage) throws IOException, InterruptedException {
    try (var project = SonarCloudStagingProject.create();
      var client = SonarCloudStagingTestClient.start(storage, "agentic-readiness", false)) {
      var projectArguments = Map.<String, Object>of("projectKey", project.projectKey());
      var rejected = client.callWithError("start_agentic_readiness_assessment", projectArguments);
      assertThat(rejected).contains("400", "No ALM binding found");

      var listed = client.call("list_agentic_readiness_assessments", projectArguments);
      assertThat(listed.getAsJsonArray("assessments")).isEmpty();

      var assessmentId = UUID.randomUUID().toString();
      var missing = client.callWithError("get_agentic_readiness_assessment", Map.of("assessmentId", assessmentId));
      assertThat(missing).contains("404", assessmentId);
    }
  }

}
