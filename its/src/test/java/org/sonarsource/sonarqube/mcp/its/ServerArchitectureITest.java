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
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerArchitectureITest {

  private static final String ARCHITECTURE_GET = "architecture_get";
  private static final String ARCHITECTURE_SET = "architecture_set";
  private static final String SERVER_VERSION = "sonarqube.it.serverVersion";

  @Test
  @EnabledIfSystemProperty(named = SERVER_VERSION, matches = "2025\\.1\\.0\\.102418")
  void should_omit_architecture_tools_from_the_minimum_server(@TempDir Path installation, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation);
      var client = server.newClient(storage, "architecture", false)) {
      assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name)
        .isNotEmpty()
        .doesNotContain(ARCHITECTURE_GET, ARCHITECTURE_SET);
    }
  }

  @Test
  @EnabledIfSystemProperty(named = SERVER_VERSION, matches = "DEV")
  void should_save_and_read_the_intended_architecture(@TempDir Path installation, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation, Map.of("sonar.architecture.enterprise.enabled", "true"));
      var project = ServerProject.create(server);
      var client = server.newClient(storage, "architecture", false)) {
      Map<String, Object> read = Map.of("target", "intended", "projectKey", project.projectKey());
      var before = call(client, ARCHITECTURE_GET, read);
      assertThat(before.getAsJsonArray("models")).isEmpty();
      var revision = before.get("revision").getAsString();

      var model = """
        [{"type":"namespace","language":"java","label":"Server layers",
          "groups":[{"label":"api","patterns":["sample.api"]},{"label":"service","patterns":["sample.service"]}],
          "constraints":[{"from":"api","to":"service"}]}]
        """;
      var created = call(client, ARCHITECTURE_SET,
        Map.of("target", "intended", "projectKey", project.projectKey(), "model", model, "dryRun", false, "revision", revision));
      assertThat(created.get("mode").getAsString()).isEqualTo("created");

      var after = call(client, ARCHITECTURE_GET, read);
      assertThat(after.get("projectKey").getAsString()).isEqualTo(project.projectKey());
      assertThat(after.get("revision").getAsString()).isNotEqualTo(revision);
      assertThat(after.getAsJsonArray("models")).singleElement().satisfies(entry -> {
        var saved = entry.getAsJsonObject();
        assertThat(saved.get("label").getAsString()).isEqualTo("Server layers");
        assertThat(saved.get("language").getAsString()).isEqualTo("java");
        assertThat(saved.get("type").getAsString()).isEqualTo("namespace");
        assertThat(saved.getAsJsonArray("groups"))
          .extracting(group -> group.getAsJsonObject().get("label").getAsString()).containsExactlyInAnyOrder("api", "service");
        assertThat(saved.getAsJsonArray("constraints")).singleElement().satisfies(constraint -> {
          assertThat(constraint.getAsJsonObject().get("from").getAsString()).isEqualTo("api");
          assertThat(constraint.getAsJsonObject().get("to").getAsString()).isEqualTo("service");
        });
      });
    }
  }

}
