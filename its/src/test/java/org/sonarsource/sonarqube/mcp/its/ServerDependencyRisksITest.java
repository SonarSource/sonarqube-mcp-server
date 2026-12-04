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

import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.dependencyrisks.SearchDependencyRisksTool;
import org.sonarsource.sonarqube.mcp.tools.projects.SearchMyProjectsTool;

import static org.assertj.core.api.Assertions.assertThat;

class ServerDependencyRisksITest {

  @Test
  @EnabledIfSystemProperty(named = "sonarqube.it.serverVersion", matches = "2025\\.1\\..+")
  void should_omit_dependency_risks_from_the_minimum_server(@TempDir Path installation, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation);
      var client = server.newClient(storage, "dependency-risks", true)) {
      assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name)
        .contains(SearchMyProjectsTool.TOOL_NAME)
        .doesNotContain(SearchDependencyRisksTool.TOOL_NAME);
    }
  }

}
