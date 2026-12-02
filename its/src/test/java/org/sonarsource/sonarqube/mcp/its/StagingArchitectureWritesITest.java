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
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

class StagingArchitectureWritesITest {

  private static final String CONSUMER = "sample.architecture.consumer.ReportConsumer";
  private static final String MODEL = "sample.architecture.model.ReportModel";
  private static final Gson GSON = new Gson();

  private static SonarCloudStagingProject project;
  private static SonarCloudStagingTestClient client;
  private static Dependency fixtureDependency;

  @BeforeAll
  static void prepareAnalyzedProject(@TempDir Path workspace, @TempDir Path storage) throws IOException, InterruptedException {
    project = SonarCloudStagingProject.createAnalyzed(workspace);
    client = SonarCloudStagingTestClient.start(storage, "architecture", false);
    fixtureDependency = await().alias("Java fixture dependency for " + project.projectKey()).atMost(Duration.ofMinutes(2))
      .pollInterval(Duration.ofSeconds(3)).until(StagingArchitectureWritesITest::findFixtureDependency, Optional::isPresent).orElseThrow();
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
  void should_create_replace_and_clear_the_intended_architecture() {
    var before = readIntended();
    assertThat(before.getAsJsonArray("models")).isEmpty();

    var created = writeIntended(intendedModel("Staging Java"), revision(before));
    assertThat(created.get("mode").getAsString()).isEqualTo("created");
    var afterCreate = readIntended();
    assertThat(revision(afterCreate)).isNotEqualTo(revision(before));
    assertIntendedModel(afterCreate, "Staging Java");

    var replaced = writeIntended(intendedModel("Updated staging Java"), revision(afterCreate));
    assertThat(replaced.get("mode").getAsString()).isEqualTo("replaced");
    var afterReplace = readIntended();
    assertThat(revision(afterReplace)).isNotEqualTo(revision(afterCreate));
    assertIntendedModel(afterReplace, "Updated staging Java");

    var cleared = writeIntended("[]", revision(afterReplace));
    assertThat(cleared.get("mode").getAsString()).isEqualTo("cleared");
    var afterClear = readIntended();
    assertThat(afterClear.getAsJsonArray("models")).isEmpty();
    assertThat(revision(afterClear)).isEqualTo(revision(before));
  }

  @Test
  void should_create_update_and_delete_a_directive_for_the_analyzed_dependency() {
    assertThat(listDirectives().getAsJsonArray("directives")).isEmpty();
    var created = changeDirective("create", Map.of(
      "type", "REMOVE_EDGE", "ecosystem", "java", "graphType", "namespace_graph",
      "fromNodeKey", fixtureDependency.from(), "toNodeKey", fixtureDependency.to(), "description", "Ignore fixture dependency"));
    assertThat(created.getAsJsonArray("createdIds")).hasSize(1);
    var id = created.getAsJsonArray("createdIds").get(0).getAsString();

    assertThat(listDirectives().getAsJsonArray("directives"))
      .extracting(entry -> entry.getAsJsonObject().get("id").getAsString()).containsExactly(id);
    assertDirective(readDirective(id), id, "Ignore fixture dependency");

    var updated = changeDirective("update", Map.of("id", id, "description", "Updated fixture directive"));
    assertThat(updated.getAsJsonArray("updatedIds")).extracting(JsonElement::getAsString).containsExactly(id);
    assertDirective(readDirective(id), id, "Updated fixture directive");

    var deleted = changeDirective("delete", Map.of("id", id));
    assertThat(deleted.getAsJsonArray("deletedIds")).extracting(JsonElement::getAsString).containsExactly(id);
    assertThat(listDirectives().getAsJsonArray("directives")).isEmpty();
  }

  private static Optional<Dependency> findFixtureDependency() {
    var current = client.call("architecture_get", Map.of("target", "current", "projectKey", project.projectKey(), "language", "java", "depth", 12));
    return current.getAsJsonArray("graphs").asList().stream()
      .flatMap(graph -> graph.getAsJsonObject().getAsJsonArray("edges").asList().stream())
      .map(JsonElement::getAsJsonObject)
      .map(edge -> new Dependency(edge.get("from").getAsString(), edge.get("to").getAsString()))
      .filter(edge -> edge.from().endsWith(CONSUMER) && edge.to().endsWith(MODEL))
      .findFirst();
  }

  private static String intendedModel(String label) {
    return GSON.toJson(List.of(Map.of("type", "namespace", "language", "java", "label", label,
      "groups", List.of(
        Map.of("label", "Consumer", "patterns", List.of(fixtureDependency.from())),
        Map.of("label", "Model", "patterns", List.of(fixtureDependency.to()))),
      "constraints", List.of(Map.of("from", "Consumer", "to", "Model")))));
  }

  private static void assertIntendedModel(JsonObject response, String label) {
    assertThat(response.get("projectKey").getAsString()).isEqualTo(project.projectKey());
    assertThat(response.getAsJsonArray("models")).singleElement().satisfies(entry -> {
      var model = entry.getAsJsonObject();
      assertThat(model.get("label").getAsString()).isEqualTo(label);
      assertThat(model.get("language").getAsString()).isEqualTo("java");
      assertThat(model.get("type").getAsString()).isEqualTo("namespace");
      assertThat(model.getAsJsonArray("groups")).extracting(
        group -> group.getAsJsonObject().get("label").getAsString(),
        group -> group.getAsJsonObject().getAsJsonArray("patterns").asList().stream().map(JsonElement::getAsString).toList())
        .containsExactlyInAnyOrder(tuple("Consumer", List.of(fixtureDependency.from())), tuple("Model", List.of(fixtureDependency.to())));
      assertThat(model.getAsJsonArray("constraints")).extracting(
        constraint -> constraint.getAsJsonObject().get("from").getAsString(),
        constraint -> constraint.getAsJsonObject().get("to").getAsString())
        .containsExactly(tuple("Consumer", "Model"));
    });
  }

  private static JsonObject readIntended() {
    return client.call("architecture_get", Map.of("target", "intended", "projectKey", project.projectKey()));
  }

  private static String revision(JsonObject response) {
    return response.get("revision").getAsString();
  }

  private static JsonObject writeIntended(String model, String revision) {
    return client.call("architecture_set",
      Map.of("target", "intended", "projectKey", project.projectKey(), "model", model, "dryRun", false, "revision", revision));
  }

  private static JsonObject listDirectives() {
    return client.call("architecture_get", Map.of("target", "directives", "projectKey", project.projectKey()));
  }

  private static JsonObject readDirective(String id) {
    return client.call("architecture_get", Map.of("target", "directives", "projectKey", project.projectKey(), "directiveId", id))
      .getAsJsonObject("directive");
  }

  private static JsonObject changeDirective(String operation, Map<String, String> fields) {
    var model = GSON.toJson(Map.of(operation, List.of(fields)));
    return client.call("architecture_set", Map.of("target", "directives", "projectKey", project.projectKey(), "model", model, "dryRun", false));
  }

  private static void assertDirective(JsonObject directive, String id, String description) {
    assertThat(directive.get("id").getAsString()).isEqualTo(id);
    assertThat(directive.get("type").getAsString()).isEqualTo("REMOVE_EDGE");
    assertThat(directive.get("ecosystem").getAsString()).isEqualTo("java");
    assertThat(directive.get("graphType").getAsString()).isEqualTo("namespace_graph");
    assertThat(directive.get("fromNodeKey").getAsString()).isEqualTo(fixtureDependency.from());
    assertThat(directive.get("toNodeKey").getAsString()).isEqualTo(fixtureDependency.to());
    assertThat(directive.get("description").getAsString()).isEqualTo(description);
  }

  private record Dependency(String from, String to) {
  }

}
