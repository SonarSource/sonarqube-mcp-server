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
package org.sonarsource.sonarqube.mcp.tools.architecture;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTest;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTestHarness;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.ArchitectureApi;
import org.sonarsource.sonarqube.mcp.tools.Tool.Arguments;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.sonarsource.sonarqube.mcp.tools.architecture.ArchitectureFixtures.*;

class ArchitectureValidationTests {
  private static final String MODEL = """
    [{"type":"namespace","language":"java","groups":[
    {"label":"UI","groups":[{"label":"Shared"}]},
    {"label":"Services","groups":[{"label":"Shared"}]}],"constraints":[]}]
    """;

  @Test
  void it_should_allow_reused_labels_outside_siblings() {
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(MODEL))).isNull();
    var duplicate = MODEL.replace("{\"label\":\"Shared\"}", "{\"label\":\"Shared\"},{\"label\":\"Shared\"}");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(duplicate))).contains("appears more than once");
  }

  @Test
  void it_should_validate_language_qualifiers_and_perspective_labels() {
    var models = JsonParser.parseString(MODEL).getAsJsonArray();
    var first = models.get(0).getAsJsonObject();
    first.addProperty("label", "Main");
    var second = first.deepCopy();
    second.addProperty("type", "file");
    models.add(second);
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).contains("one perspective");
    second.addProperty("language", "ts");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).isNull();
    second.addProperty("type", "namespace");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).contains("java and cs");
    second.addProperty("language", "cs");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).isNull();
    second.addProperty("label", "Files/Invalid");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).contains("must not contain '/'");
  }

  @Test
  void it_should_validate_patterns_in_their_perspective() {
    var models = JsonParser.parseString(MODEL).getAsJsonArray();
    var perspective = models.get(0).getAsJsonObject();
    var groups = perspective.getAsJsonArray("groups");
    var patterns = new JsonArray();
    groups.get(0).getAsJsonObject().add("patterns", patterns);
    for (var invalid : List.of("", "  ", " app", "app*core", "app***", "src/main/**", "1com.foo", "app::pkg", "module:*:type", "app:pkg.", "<unclosed", "pkg.1name")) {
      patterns.add(invalid);
      assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).contains("Invalid namespace pattern");
      patterns.remove(0);
    }
    for (var valid : List.of("com.foo.Bar", "module:com.foo.*", "one.two:sub-mod:pkg-name.Inner", "<global namespace>",
      "module:<node.with:punctuation>.Child", "pkg.1*", "1name**", "**")) {
      patterns.add(valid);
      assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).as(valid).isNull();
      patterns.remove(0);
    }
    patterns.add("module:org.example.**");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).isNull();
    groups.get(1).getAsJsonObject().add("patterns", patterns);
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).contains("appears more than once");
    groups.get(1).getAsJsonObject().remove("patterns");
    perspective.addProperty("type", "file");
    patterns.add("src/main/**");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).isNull();
  }

  @Test
  void it_should_enforce_group_labels_text_lengths_and_nesting_limits() {
    var models = JsonParser.parseString(MODEL).getAsJsonArray();
    var group = models.get(0).getAsJsonObject().getAsJsonArray("groups").get(0).getAsJsonObject();
    for (var invalid : List.of("UI API", "UI..API", "UI.", "é", "UI/API")) {
      group.addProperty("label", invalid);
      assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).contains("Group label");
    }
    group.addProperty("label", "UI-1.v2_ok");
    group.addProperty("description", "a".repeat(100_000));
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).isNull();
    group.addProperty("description", "a".repeat(100_001));
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(models.toString()))).contains("100000 characters");
    var nested = "{\"label\":\"A\",\"groups\":[%s]}";
    var tree = "{\"label\":\"Leaf\",\"groups\":[]}";
    for (int depth = 1; depth < 20; depth++) {
      tree = nested.formatted(tree);
    }
    var model = "[{\"type\":\"file\",\"language\":\"js\",\"groups\":[%s],\"constraints\":[]}]";
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(model.formatted(tree)))).isNull();
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(model.formatted(nested.formatted(tree))))).contains("20 levels");
  }

  @Test
  void it_should_allow_longer_cycles_between_siblings() {
    var model = """
      [{"type":"file","language":"py","groups":[{"label":"A"},{"label":"B"},{"label":"C"}],
        "constraints":[{"from":"A","to":"B"},{"from":"B","to":"C"},{"from":"C","to":"A"}]}]
      """;
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(model))).isNull();
  }

  @SonarQubeMcpServerTest
  void it_should_reject_reverse_constraints_before_preview_or_apply_on_server(SonarQubeMcpServerTestHarness harness) {
    var model = MODEL.replace("\"constraints\":[]", "\"constraints\":[{\"from\":\"UI\",\"to\":\"Services\"},{\"from\":\"Services\",\"to\":\"UI\"}]");
    var client = harness.newClient();
    for (var preview : List.of(true, false)) {
      var result = client.callTool(ArchitectureSetTool.TOOL_NAME, Map.of("target", "intended", "projectKey", "my_project", "model", model, "dryRun", preview));
      assertThat(result.isError()).isTrue();
      assertThat(textOf(result)).contains("direct cycle");
    }
    assertThat(harness.getMockSonarQubeServer().hasReceivedRequestContaining("/architecture/")).isFalse();
  }

  @Test
  void it_should_allow_constraints_to_an_import_but_not_its_children() {
    var model = MODEL.replace("{\"label\":\"UI\",", "{\"label\":\"UI\",\"patternId\":\"33333333-3333-4333-8333-333333333333\",")
      .replace("\"constraints\":[]", "\"constraints\":[{\"from\":\"UI\",\"to\":\"Services\"}]");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(model))).isNull();
    var descendant = model.replace("\"from\":\"UI\"", "\"from\":\"UI/Shared\"");
    assertThat(IntendedModels.invalidReason(IntendedModels.parse(descendant))).contains("does not name a unique group");
  }

  @SonarQubeMcpServerTest
  void it_should_preserve_invalid_stored_constraints_and_warn_without_marking_partial(SonarQubeMcpServerTestHarness harness) {
    stubMainBranch(harness);
    var client = harness.newClient(CLOUD_ENV);
    for (var model : List.of(
      MODEL.replace("\"constraints\":[]", "\"constraints\":[{\"from\":\"UI/*\",\"to\":\"Services\"}]"),
      MODEL.replace("\"type\":\"namespace\"", "\"label\":\"Invalid/Label\",\"type\":\"namespace\""))) {
      harness.getMockSonarQubeServer().stubFor(get(ArchitectureApi.INTENDED_ARCHITECTURES_PATH + "?projectId=" + MAIN_BRANCH_ID)
        .willReturn(okJson(intendedArchitectures(model))));
      var result = client.callTool(ArchitectureGetTool.TOOL_NAME, Map.of("target", "intended", "projectKey", "my_project"));
      assertThat(result.isError()).isFalse();
      var response = JsonParser.parseString(textOf(result)).getAsJsonObject();
      assertThat(response.has("partial")).isFalse();
      assertThat(response.get("message").getAsString()).contains("Correct the stored intended architecture before saving",
        model.contains("UI/*") ? "UI/*" : "Perspective label");
      assertThat(response.getAsJsonArray("models").get(0).getAsJsonObject().getAsJsonArray("constraints"))
        .isEqualTo(JsonParser.parseString(model).getAsJsonArray().get(0).getAsJsonObject().getAsJsonArray("constraints"));
    }
  }

  @Test
  void it_should_confine_strict_integer_types_to_architecture() {
    for (var value : List.of(true, List.of(), Map.of())) {
      var raw = new Arguments(Map.of("depth", value), null);
      var strict = new ArchitectureArguments(raw);
      assertThat(raw.getOptionalInteger("depth")).isNull();
      assertThatThrownBy(() -> strict.getOptionalInteger("depth")).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void it_should_reject_deep_models_with_a_validation_error() {
    var group = "{\"label\":\"Group\",\"groups\":[".repeat(65) + "{\"label\":\"Leaf\"}" + "]}".repeat(65);
    var model = MODEL.replace("{\"label\":\"Shared\"}", group);
    assertThatThrownBy(() -> IntendedModels.parse(model)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("depth limit");
    var partial = "{\"models\":" + model + ",\"partial\":true}";
    assertThatThrownBy(() -> IntendedModels.parse(partial)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("partial architecture view");
  }
}
