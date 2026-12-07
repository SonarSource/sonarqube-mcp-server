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
import com.google.gson.JsonElement;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

class StagingArchitectureFindingsITest {

  private static final String CONSUMER = "sample.architecture.consumer.ReportConsumer";
  private static final String MODEL = "sample.architecture.model.ReportModel";
  private static final Gson GSON = new Gson();

  @Test
  void should_report_the_disallowed_dependency_after_analysis(@TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var project = SonarCloudStagingProject.createAnalyzed(workspace);
      var client = SonarCloudStagingTestClient.start(storage, "architecture", false)) {
      var projectKey = project.projectKey();
      var dependency = await().alias("Java fixture dependency for " + projectKey).atMost(Duration.ofMinutes(2))
        .pollInterval(Duration.ofSeconds(3)).until(() -> findFixtureDependency(client, projectKey), Optional::isPresent).orElseThrow();
      replaceIntendedModel(client, projectKey, dependency);
      project.analyze(workspace);

      await().alias("Disallowed Java dependency for " + projectKey).atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofSeconds(3))
        .untilAsserted(() -> assertReportedDeviation(client, projectKey, dependency));
    }
  }

  private static Optional<Dependency> findFixtureDependency(SonarCloudStagingTestClient client, String projectKey) {
    var current = client.call("architecture_get", Map.of("target", "current", "projectKey", projectKey, "language", "java", "depth", 12));
    return current.getAsJsonArray("graphs").asList().stream()
      .flatMap(graph -> graph.getAsJsonObject().getAsJsonArray("edges").asList().stream())
      .map(JsonElement::getAsJsonObject)
      .map(edge -> new Dependency(edge.get("from").getAsString(), edge.get("to").getAsString()))
      .filter(edge -> edge.from().endsWith(CONSUMER) && edge.to().endsWith(MODEL))
      .findFirst();
  }

  private static void replaceIntendedModel(SonarCloudStagingTestClient client, String projectKey, Dependency dependency) {
    var intended = client.call("architecture_get", Map.of("target", "intended", "projectKey", projectKey));
    assertThat(intended.getAsJsonArray("models")).isEmpty();
    var model = GSON.toJson(List.of(Map.of("type", "namespace", "language", "java", "label", "Staging Java",
      "groups", List.of(
        Map.of("label", "Consumer", "patterns", List.of(dependency.from())),
        Map.of("label", "Model", "patterns", List.of(dependency.to()))),
      "constraints", List.of(Map.of("from", "Model", "to", "Consumer")))));
    var created = client.call("architecture_set", Map.of(
      "target", "intended", "projectKey", projectKey, "revision", intended.get("revision").getAsString(), "model", model, "dryRun", false));
    assertThat(created.get("mode").getAsString()).isEqualTo("created");
  }

  private static void assertReportedDeviation(SonarCloudStagingTestClient client, String projectKey, Dependency dependency) {
    var findings = client.call("architecture_get", Map.of("target", "findings", "projectKey", projectKey,
      "language", "java", "category", "deviation", "type", "relationshipDeviation"));

    assertThat(findings.get("projectKey").getAsString()).isEqualTo(projectKey);
    var total = findings.getAsJsonObject("page").get("total").getAsLong();
    assertThat(total).isPositive();
    assertThat(findings.getAsJsonArray("findings")).anySatisfy(entry -> {
      var finding = entry.getAsJsonObject();
      assertThat(finding.get("type").getAsString()).isEqualTo("relationshipDeviation");
      assertThat(finding.get("category").getAsString()).isEqualTo("deviation");
      assertThat(finding.get("language").getAsString()).isEqualTo("java");
      var details = finding.getAsJsonObject("details");
      assertThat(details.get("reason").getAsString()).isEqualTo("disallowedDependency");
      assertThat(details.get("fromNodeKey").getAsString()).isEqualTo(dependency.from());
      assertThat(details.get("toNodeKey").getAsString()).isEqualTo(dependency.to());
      assertThat(details.get("dependencyCount").getAsLong()).isPositive();
    });

    var summary = client.call("architecture_get", Map.of("target", "summary", "projectKey", projectKey, "language", "java"));
    assertThat(summary.getAsJsonArray("summaries")).singleElement().satisfies(entry -> {
      var item = entry.getAsJsonObject();
      assertThat(item.get("language").getAsString()).isEqualTo("java");
      assertThat(item.getAsJsonObject("deviations").get("relationshipDeviation").getAsLong()).isEqualTo(total);
    });
  }

  private record Dependency(String from, String to) {
  }

}
