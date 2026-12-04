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
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.system.SystemInfoTool;
import org.sonarsource.sonarqube.mcp.tools.system.SystemStatusTool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerVortexAvailabilityITest {

  @Test
  @EnabledIfSystemProperty(named = "sonarqube.it.serverVersion", matches = "2025\\.1\\.0\\.102418")
  void should_omit_vortex_tools_on_2025_1(@TempDir Path installation, @TempDir Path storage, @TempDir Path workspace)
    throws IOException, InterruptedException, URISyntaxException {
    try (var server = LocalSonarQubeServer.start(installation);
      var client = server.newClientWithVortexWorkspace(storage, workspace)) {
      var status = call(client, SystemStatusTool.TOOL_NAME, Map.of());
      assertThat(status.get("version").getAsString()).isEqualTo("2025.1.0.102418");

      assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name)
        .contains(SystemStatusTool.TOOL_NAME, SystemInfoTool.TOOL_NAME)
        .doesNotContain("get_guidelines", "run_advanced_code_analysis", "search_by_signature_patterns", "search_by_body_patterns", "get_source_code",
          "get_upstream_call_flow", "get_downstream_call_flow", "get_type_hierarchy", "get_references", "check_dependency",
          "get_architecture_constraints", "get_navigation_map");
    }
  }

}
