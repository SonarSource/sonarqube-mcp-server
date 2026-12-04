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

import com.google.gson.Gson;
import io.modelcontextprotocol.client.McpSyncClient;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerArchitectureFindingsITest {

  private static final String CONSUMER = "sample.architecture.consumer";
  private static final String MODEL = "sample.architecture.model";
  private static final Gson GSON = new Gson();

  @Test
  @EnabledIfSystemProperty(named = "sonarqube.it.serverVersion", matches = "DEV")
  void should_report_analyzed_package_dependency_as_an_architecture_deviation(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation, Map.of("sonar.architecture.enterprise.enabled", "true"));
      var project = ServerProject.create(server);
      var client = server.newClient(storage, "architecture", false)) {
      var projectKey = project.projectKey();
      configureIntendedArchitecture(client, projectKey);
      project.analyze(workspace);

      await().atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofSeconds(3)).untilAsserted(() -> {
        assertAnalyzedDependency(client, projectKey);
        assertReportedDeviation(client, projectKey);
      });
    }
  }

  private static void configureIntendedArchitecture(McpSyncClient client, String projectKey) {
    var intended = call(client, "architecture_get", Map.of("target", "intended", "projectKey", projectKey));
    var model = GSON.toJson(List.of(Map.of("type", "namespace", "language", "java", "label", "Server Java",
      "groups", List.of(Map.of("label", "Consumer", "patterns", List.of(CONSUMER)), Map.of("label", "Model", "patterns", List.of(MODEL))),
      "constraints", List.of(Map.of("from", "Model", "to", "Consumer")))));
    var created = call(client, "architecture_set", Map.of("target", "intended", "projectKey", projectKey,
      "revision", intended.get("revision").getAsString(), "model", model, "dryRun", false));
    assertThat(created.get("mode").getAsString()).isEqualTo("created");
  }

  private static void assertAnalyzedDependency(McpSyncClient client, String projectKey) {
    var current = call(client, "architecture_get", Map.of("target", "current", "projectKey", projectKey, "language", "java", "depth", 12));
    assertThat(current.get("projectKey").getAsString()).isEqualTo(projectKey);
    assertThat(current.getAsJsonArray("graphs")).singleElement().satisfies(entry -> {
      var graph = entry.getAsJsonObject();
      assertThat(graph.get("language").getAsString()).isEqualTo("java");
      assertThat(graph.getAsJsonArray("edges")).anySatisfy(edgeEntry -> {
        var edge = edgeEntry.getAsJsonObject();
        assertThat(edge.get("from").getAsString()).endsWith(CONSUMER);
        assertThat(edge.get("to").getAsString()).endsWith(MODEL);
        assertThat(edge.get("weight").getAsInt()).isPositive();
      });
    });
  }

  private static void assertReportedDeviation(McpSyncClient client, String projectKey) {
    var findings = call(client, "architecture_get", Map.of("target", "findings", "projectKey", projectKey,
      "language", "java", "category", "deviation", "type", "relationshipDeviation"));
    assertThat(findings.get("projectKey").getAsString()).isEqualTo(projectKey);
    assertThat(findings.getAsJsonArray("findings")).anySatisfy(entry -> {
      var finding = entry.getAsJsonObject();
      assertThat(finding.get("type").getAsString()).isEqualTo("relationshipDeviation");
      assertThat(finding.get("category").getAsString()).isEqualTo("deviation");
      assertThat(finding.get("language").getAsString()).isEqualTo("java");
      var details = finding.getAsJsonObject("details");
      assertThat(details.get("reason").getAsString()).isEqualTo("disallowedDependency");
      assertThat(details.get("fromNodeKey").getAsString()).endsWith(CONSUMER);
      assertThat(details.get("toNodeKey").getAsString()).endsWith(MODEL);
      assertThat(details.get("dependencyCount").getAsLong()).isPositive();
    });
    var total = findings.getAsJsonObject("page").get("total").getAsLong();
    var summary = call(client, "architecture_get", Map.of("target", "summary", "projectKey", projectKey, "language", "java"));
    assertThat(summary.getAsJsonArray("summaries")).singleElement().satisfies(entry -> {
      var item = entry.getAsJsonObject();
      assertThat(item.get("language").getAsString()).isEqualTo("java");
      assertThat(item.getAsJsonObject("deviations").get("relationshipDeviation").getAsLong()).isEqualTo(total);
    });
  }

}
