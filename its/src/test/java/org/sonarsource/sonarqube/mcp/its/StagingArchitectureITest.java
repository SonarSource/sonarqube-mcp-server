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

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

class StagingArchitectureITest {

  private static final String CONSUMER = "sample.architecture.consumer.ReportConsumer";
  private static final String MODEL = "sample.architecture.model.ReportModel";

  private static SonarCloudStagingProject project;
  private static SonarCloudStagingTestClient client;

  @BeforeAll
  static void prepareAnalyzedProject(@TempDir Path workspace, @TempDir Path storage) throws IOException, InterruptedException {
    project = SonarCloudStagingProject.createAnalyzed(workspace);
    client = SonarCloudStagingTestClient.start(storage, "architecture", true);
  }

  @AfterAll
  static void cleanUp() throws IOException, InterruptedException {
    try {
      if (client != null) {
        client.close();
      }
    } finally {
      if (project != null) {
        project.close();
      }
    }
  }

  @Test
  void should_read_the_dependency_between_analyzed_java_classes() {
    var response = awaitArchitectureResult(Map.of("target", "current", "projectKey", project.projectKey(), "language", "java", "depth", 12), "graphs");

    assertThat(response.get("projectKey").getAsString()).isEqualTo(project.projectKey());
    assertThat(response.getAsJsonArray("graphs")).anySatisfy(entry -> {
      var graph = entry.getAsJsonObject();
      assertThat(graph.get("language").getAsString()).isEqualTo("java");
      assertThat(graph.getAsJsonArray("nodes")).extracting(node -> node.getAsJsonObject().get("key").getAsString())
        .anySatisfy(key -> assertThat(key).endsWith(CONSUMER))
        .anySatisfy(key -> assertThat(key).endsWith(MODEL));
      assertThat(graph.getAsJsonArray("edges")).anySatisfy(edgeEntry -> {
        var edge = edgeEntry.getAsJsonObject();
        assertThat(edge.get("from").getAsString()).endsWith(CONSUMER);
        assertThat(edge.get("to").getAsString()).endsWith(MODEL);
        assertThat(edge.get("weight").getAsInt()).isPositive();
      });
    });
  }

  @Test
  void should_read_the_summary_for_the_analyzed_java_project() {
    var response = awaitArchitectureResult(Map.of("target", "summary", "projectKey", project.projectKey(), "language", "java"), "summaries");

    assertThat(response.get("projectKey").getAsString()).isEqualTo(project.projectKey());
    assertThat(response.getAsJsonArray("summaries")).singleElement().satisfies(entry -> {
      var summary = entry.getAsJsonObject();
      assertThat(summary.get("language").getAsString()).isEqualTo("java");
      assertThat(summary.getAsJsonObject("deviations").get("total").getAsLong()).isNotNegative();
      assertThat(summary.getAsJsonObject("flaws").get("total").getAsLong()).isNotNegative();
      assertThat(summary.getAsJsonObject("smells").get("total").getAsLong()).isNotNegative();
    });
  }

  private static JsonObject awaitArchitectureResult(Map<String, Object> arguments, String resultField) {
    return await().alias("Java architecture " + resultField + " for " + project.projectKey())
      .atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofSeconds(3))
      .until(() -> client.call("architecture_get", arguments), response -> !response.getAsJsonArray(resultField).isEmpty());
  }

}
