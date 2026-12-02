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
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

@EnabledOnOs(OS.LINUX)
class StagingVortexArchitectureITest {

  private static final String CONSUMER = "sample.vortex.consumer.ReportConsumer";
  private static final String MODEL = "sample.vortex.model.ReportModel";
  private static final String CONSUMER_GROUP = "ReportReaders";
  private static final String MODEL_GROUP = "ReportData";

  @Test
  void should_read_current_and_intended_architecture_through_vortex(@TempDir Path workspace, @TempDir Path storage,
    @TempDir Path configurationStorage) throws IOException, InterruptedException, URISyntaxException {
    try (var project = SonarCloudStagingProject.createAnalyzed(workspace,
      "src/main/java/sample/vortex/consumer/ReportConsumer.java", "src/main/java/sample/vortex/model/ReportModel.java");
      var configuration = SonarCloudStagingTestClient.start(configurationStorage, "architecture", false)) {
      var key = project.projectKey();
      var dependency = await().alias("published Java fixture dependency").atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofSeconds(3))
        .until(() -> findFixtureDependency(configuration, key), Optional::isPresent).orElseThrow();
      setIntendedArchitecture(configuration, key, dependency);

      try (var vortex = SonarCloudStagingTestClient.startWithVortex(storage, workspace, key)) {
        var navigation = vortex.callText("get_navigation_map", Map.of("depth", 12, "fqn_prefix", "sample.vortex", "ecosystem", "java"));
        assertThat(navigation).contains(CONSUMER, MODEL);

        var intended = vortex.call("get_architecture_constraints", Map.of());
        assertThat(intended.getAsJsonArray("constraints")).singleElement().satisfies(entry -> {
          var constraint = entry.getAsJsonObject();
          assertThat(constraint.get("from").getAsString()).isEqualTo(dependency.from());
          assertThat(constraint.get("to").getAsString()).isEqualTo(dependency.to());
          assertThat(constraint.get("can_depend_on").getAsBoolean()).isTrue();
        });
      }
    }
  }

  private static Optional<Dependency> findFixtureDependency(SonarCloudStagingTestClient client, String project) {
    var graph = client.call("architecture_get", Map.of("target", "current", "projectKey", project, "language", "java", "depth", 12));
    return graph.getAsJsonArray("graphs").asList().stream()
      .flatMap(entry -> entry.getAsJsonObject().getAsJsonArray("edges").asList().stream())
      .map(JsonElement::getAsJsonObject)
      .map(edge -> new Dependency(edge.get("from").getAsString(), edge.get("to").getAsString()))
      .filter(edge -> edge.from().endsWith(CONSUMER) && edge.to().endsWith(MODEL))
      .findFirst();
  }

  private static void setIntendedArchitecture(SonarCloudStagingTestClient client, String project, Dependency dependency) {
    var current = client.call("architecture_get", Map.of("target", "intended", "projectKey", project));
    var model = new Gson().toJson(List.of(Map.of("type", "namespace", "language", "java", "label", "Reporting architecture",
      "groups", List.of(
        Map.of("label", CONSUMER_GROUP, "patterns", List.of(dependency.from())),
        Map.of("label", MODEL_GROUP, "patterns", List.of(dependency.to()))),
      "constraints", List.of(Map.of("from", CONSUMER_GROUP, "to", MODEL_GROUP)))));
    var result = client.call("architecture_set", Map.of("target", "intended", "projectKey", project,
      "revision", current.get("revision").getAsString(), "model", model, "dryRun", false));
    assertThat(result.get("mode").getAsString()).isEqualTo("created");
  }

  private record Dependency(String from, String to) {
  }

}
