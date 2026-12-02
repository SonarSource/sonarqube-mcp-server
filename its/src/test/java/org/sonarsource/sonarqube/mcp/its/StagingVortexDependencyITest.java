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
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledOnOs(OS.LINUX)
class StagingVortexDependencyITest {

  private static final String PACKAGE_URL = "pkg:maven/org.apache.commons/commons-lang3@3.17.0";

  @Test
  void should_find_a_known_advisory_for_a_dependency_version(@TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException, URISyntaxException {
    try (var project = SonarCloudStagingProject.createAnalyzed(workspace);
      var client = SonarCloudStagingTestClient.startWithVortex(storage, workspace, project.projectKey())) {
      var advisory = client.callText("check_dependency", Map.of("purl", PACKAGE_URL));

      assertThat(advisory).containsAnyOf("CVE-2025-48924", "GHSA-j288-q9x7-2f5v");
    }
  }

}
