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
import static org.sonarsource.sonarqube.mcp.tools.architecture.ArchitectureFixtures.CLOUD_ENV;
import static org.sonarsource.sonarqube.mcp.tools.architecture.ArchitectureFixtures.MAIN_BRANCH_ID;
import static org.sonarsource.sonarqube.mcp.tools.architecture.ArchitectureFixtures.intendedArchitectures;
import static org.sonarsource.sonarqube.mcp.tools.architecture.ArchitectureFixtures.stubMainBranch;
import static org.sonarsource.sonarqube.mcp.tools.architecture.ArchitectureFixtures.textOf;

class ArchitectureValidationTests {
  private static final String MODEL = """
    [{"type":"namespace","language":"java","groups":[
    {"label":"UI","groups":[{"label":"Shared"}]},
    {"label":"Services","groups":[{"label":"Shared"}]}],"constraints":[]}]
    """;

  @SonarQubeMcpServerTest
  void it_should_preserve_legacy_model_fields_in_complete_reads(SonarQubeMcpServerTestHarness harness) {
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
      assertThat(response.has("message")).isFalse();
      var stored = JsonParser.parseString(model).getAsJsonArray().get(0).getAsJsonObject();
      var exported = response.getAsJsonArray("models").get(0).getAsJsonObject();
      assertThat(exported.get("constraints")).isEqualTo(stored.get("constraints"));
      assertThat(exported.get("label")).isEqualTo(stored.get("label"));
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
