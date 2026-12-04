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
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerArchitectureITest {

  private static final String ARCHITECTURE_GET = "architecture_get";
  private static final String ARCHITECTURE_SET = "architecture_set";
  private static final String SERVER_VERSION = "sonarqube.it.serverVersion";
  private static final Gson GSON = new Gson();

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
  void should_manage_intended_architecture_and_directives(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation, Map.of("sonar.architecture.enterprise.enabled", "true"));
      var project = ServerProject.createAnalyzed(server, workspace);
      var client = server.newClient(storage, "architecture", false)) {
      var projectKey = project.projectKey();
      var dependency = ServerArchitectureDependency.awaitAnalyzed(client, projectKey);
      verifyIntendedArchitectureLifecycle(client, projectKey, dependency);
      verifyDirectiveLifecycle(client, projectKey, dependency);
    }
  }

  private static void verifyIntendedArchitectureLifecycle(McpSyncClient client, String projectKey, ServerArchitectureDependency dependency) {
    Map<String, Object> read = Map.of("target", "intended", "projectKey", projectKey);
    var before = call(client, ARCHITECTURE_GET, read);
    assertThat(before.getAsJsonArray("models")).isEmpty();
    var initialRevision = before.get("revision").getAsString();

    var created = writeIntended(client, projectKey, intendedModel("Server layers", dependency), initialRevision);
    assertThat(created.get("mode").getAsString()).isEqualTo("created");
    var afterCreate = call(client, ARCHITECTURE_GET, read);
    var createdRevision = afterCreate.get("revision").getAsString();
    assertThat(createdRevision).isNotEqualTo(initialRevision);
    assertIntendedModel(afterCreate, projectKey, "Server layers", dependency);

    var replaced = writeIntended(client, projectKey, intendedModel("Updated Server layers", dependency), createdRevision);
    assertThat(replaced.get("mode").getAsString()).isEqualTo("replaced");
    var afterReplace = call(client, ARCHITECTURE_GET, read);
    var replacedRevision = afterReplace.get("revision").getAsString();
    assertThat(replacedRevision).isNotEqualTo(createdRevision);
    assertIntendedModel(afterReplace, projectKey, "Updated Server layers", dependency);

    var cleared = writeIntended(client, projectKey, "[]", replacedRevision);
    assertThat(cleared.get("mode").getAsString()).isEqualTo("cleared");
    var afterClear = call(client, ARCHITECTURE_GET, read);
    assertThat(afterClear.getAsJsonArray("models")).isEmpty();
    assertThat(afterClear.get("revision").getAsString()).isEqualTo(initialRevision);
  }

  private static String intendedModel(String label, ServerArchitectureDependency dependency) {
    return GSON.toJson(List.of(Map.of("type", "namespace", "language", "java", "label", label,
      "groups", List.of(Map.of("label", "Consumer", "patterns", List.of(dependency.from())),
        Map.of("label", "Model", "patterns", List.of(dependency.to()))),
      "constraints", List.of(Map.of("from", "Consumer", "to", "Model")))));
  }

  private static JsonObject writeIntended(McpSyncClient client, String projectKey, String model, String revision) {
    return call(client, ARCHITECTURE_SET, Map.of("target", "intended", "projectKey", projectKey, "model", model, "dryRun", false, "revision", revision));
  }

  private static void assertIntendedModel(JsonObject response, String projectKey, String label, ServerArchitectureDependency dependency) {
    assertThat(response.get("projectKey").getAsString()).isEqualTo(projectKey);
    assertThat(response.getAsJsonArray("models")).singleElement().satisfies(entry -> {
      var model = entry.getAsJsonObject();
      assertThat(model.get("label").getAsString()).isEqualTo(label);
      assertThat(model.get("language").getAsString()).isEqualTo("java");
      assertThat(model.get("type").getAsString()).isEqualTo("namespace");
      assertThat(model.getAsJsonArray("groups")).extracting(
        group -> group.getAsJsonObject().get("label").getAsString(),
        group -> group.getAsJsonObject().getAsJsonArray("patterns").asList().stream().map(JsonElement::getAsString).toList())
        .containsExactlyInAnyOrder(tuple("Consumer", List.of(dependency.from())), tuple("Model", List.of(dependency.to())));
      assertThat(model.getAsJsonArray("constraints")).extracting(
        constraint -> constraint.getAsJsonObject().get("from").getAsString(),
        constraint -> constraint.getAsJsonObject().get("to").getAsString())
        .containsExactly(tuple("Consumer", "Model"));
    });
  }

  private static void verifyDirectiveLifecycle(McpSyncClient client, String projectKey, ServerArchitectureDependency dependency) {
    Map<String, Object> list = Map.of("target", "directives", "projectKey", projectKey);
    assertThat(call(client, ARCHITECTURE_GET, list).getAsJsonArray("directives")).isEmpty();

    var created = changeDirective(client, projectKey, "create", Map.of("type", "REMOVE_EDGE", "ecosystem", "java", "graphType", "namespace_graph",
      "fromNodeKey", dependency.from(), "toNodeKey", dependency.to(), "description", "Ignore fixture dependency"));
    assertThat(created.getAsJsonArray("createdIds")).hasSize(1);
    var id = created.getAsJsonArray("createdIds").get(0).getAsString();
    assertThat(call(client, ARCHITECTURE_GET, list).getAsJsonArray("directives"))
      .extracting(entry -> entry.getAsJsonObject().get("id").getAsString()).containsExactly(id);
    assertDirective(client, projectKey, id, dependency, "Ignore fixture dependency");

    var updated = changeDirective(client, projectKey, "update", Map.of("id", id, "description", "Updated fixture directive"));
    assertThat(updated.getAsJsonArray("updatedIds")).extracting(JsonElement::getAsString).containsExactly(id);
    assertDirective(client, projectKey, id, dependency, "Updated fixture directive");

    var deleted = changeDirective(client, projectKey, "delete", Map.of("id", id));
    assertThat(deleted.getAsJsonArray("deletedIds")).extracting(JsonElement::getAsString).containsExactly(id);
    assertThat(call(client, ARCHITECTURE_GET, list).getAsJsonArray("directives")).isEmpty();
  }

  private static JsonObject changeDirective(McpSyncClient client, String projectKey, String operation, Map<String, String> fields) {
    var model = GSON.toJson(Map.of(operation, List.of(fields)));
    return call(client, ARCHITECTURE_SET, Map.of("target", "directives", "projectKey", projectKey, "model", model, "dryRun", false));
  }

  private static void assertDirective(McpSyncClient client, String projectKey, String id, ServerArchitectureDependency dependency, String description) {
    var directive = call(client, ARCHITECTURE_GET, Map.of("target", "directives", "projectKey", projectKey, "directiveId", id)).getAsJsonObject("directive");
    assertThat(directive.get("id").getAsString()).isEqualTo(id);
    assertThat(directive.get("type").getAsString()).isEqualTo("REMOVE_EDGE");
    assertThat(directive.get("ecosystem").getAsString()).isEqualTo("java");
    assertThat(directive.get("graphType").getAsString()).isEqualTo("namespace_graph");
    assertThat(directive.get("fromNodeKey").getAsString()).isEqualTo(dependency.from());
    assertThat(directive.get("toNodeKey").getAsString()).isEqualTo(dependency.to());
    assertThat(directive.get("description").getAsString()).isEqualTo(description);
  }

}
