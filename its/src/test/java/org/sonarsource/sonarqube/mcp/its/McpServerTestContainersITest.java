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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class McpServerTestContainersITest {

  @Test
  void it_should_use_only_the_supplied_cloud_connection_for_a_local_fixture() {
    try (var container = McpServerTestContainers.cloudBuilder("http://cloud.test", "http://api.cloud.test", "test-org", "test-token").build()) {
      assertThat(container.getEnvMap())
        .withFailMessage("The fixture must use its own Cloud settings and credentials with telemetry disabled")
        .containsEntry("SONARQUBE_URL", "http://cloud.test")
        .containsEntry("SONARQUBE_CLOUD_API_URL", "http://api.cloud.test")
        .containsEntry("SONARQUBE_ORG", "test-org")
        .containsEntry("SONARQUBE_TOKEN", "test-token")
        .containsEntry("SONARQUBE_IS_CLOUD", "true")
        .containsEntry("TELEMETRY_DISABLED", "true");
    }
  }

}
