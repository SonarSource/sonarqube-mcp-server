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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledOnOs(OS.LINUX)
class StagingVortexNavigationITest {

  private static final String FILE_PATH = "src/main/java/sample/NavigationExample.java";
  private static final String CLASS_FQN = "sample.NavigationExample";
  private static final String BASE_CLASS_FQN = "sample.NavigationBase";
  private static final String WELCOME_FQN = CLASS_FQN + "#welcome(java.lang.String)";
  private static final String FORMAT_NAME_FQN = CLASS_FQN + "#formatName(java.lang.String)";
  private static final int CALL_SITE_LINE = 6;

  private static SonarCloudStagingTestClient client;

  @BeforeAll
  static void startVortex(@TempDir Path workspace, @TempDir Path storage) throws IOException, URISyntaxException {
    var source = workspace.resolve(FILE_PATH);
    Files.createDirectories(source.getParent());
    Files.writeString(source, """
      package sample;

      public final class NavigationExample extends NavigationBase {
        private NavigationExample() {}
        public static String welcome(String name) {
          return formatName(name);
        }
        static String formatName(String name) {
          return "Welcome " + name.strip();
        }
      }
      """);
    Files.writeString(source.resolveSibling("NavigationBase.java"), """
      package sample;

      class NavigationBase {}
      """);
    // Staging entitlement enables the proxy. These tools index the workspace without a Cloud project.
    client = SonarCloudStagingTestClient.startWithVortex(storage, workspace, "");
  }

  @AfterAll
  static void closeVortex() {
    if (client != null) {
      client.close();
    }
  }

  @Test
  void should_find_java_signatures_and_bodies() {
    var signaturePattern = "\\bwelcome\\(";
    var signatures = client.call("search_by_signature_patterns", Map.of(
      "include_code_regex_list", List.of(signaturePattern), "include_globs", List.of("**/*.java")));
    assertThat(signatures.getAsJsonArray(signaturePattern)).singleElement().satisfies(entry -> {
      var signature = entry.getAsJsonObject();
      assertThat(signature.get("fqn").getAsString()).isEqualTo(WELCOME_FQN);
      assertThat(signature.get("file_path").getAsString()).isEqualTo(FILE_PATH);
    });

    var bodyPattern = "name\\.strip";
    var bodies = client.call("search_by_body_patterns", Map.of(
      "include_code_regex_list", List.of(bodyPattern), "include_globs", List.of("**/*.java")));
    assertThat(bodies.getAsJsonArray(bodyPattern)).singleElement().satisfies(entry -> {
      var body = entry.getAsJsonObject();
      assertThat(body.get("fqn").getAsString()).isEqualTo(FORMAT_NAME_FQN);
      assertThat(body.getAsJsonArray("match_lines")).extracting(JsonElement::getAsInt).containsExactly(9);
    });
  }

  @Test
  void should_read_the_method_source() {
    var source = client.call("get_source_code", Map.of("fqn", WELCOME_FQN,
      "fields", "signature,body,file_path,start_line,end_line"));

    assertThat(source.get("file_path").getAsString()).isEqualTo(FILE_PATH);
    assertThat(source.get("signature").getAsString()).isEqualTo("public static String welcome(String name)");
    assertThat(source.get("body").getAsString()).contains("return formatName(name);");
    assertThat(source.get("start_line").getAsInt()).isEqualTo(5);
    assertThat(source.get("end_line").getAsInt()).isEqualTo(7);
  }

  @Test
  void should_find_the_direct_caller_and_callee() {
    var upstream = client.call("get_upstream_call_flow", Map.of("fqn", FORMAT_NAME_FQN, "depth", 1));
    var downstream = client.call("get_downstream_call_flow", Map.of("fqn", WELCOME_FQN, "depth", 1));

    assertCallFlow(upstream, "upstream", FORMAT_NAME_FQN, WELCOME_FQN);
    assertCallFlow(downstream, "downstream", WELCOME_FQN, FORMAT_NAME_FQN);
  }

  @Test
  void should_find_the_parent_class_and_its_reference() {
    var hierarchy = client.call("get_type_hierarchy", Map.of("fqn", CLASS_FQN));
    assertThat(hierarchy.getAsJsonArray("parents")).singleElement().satisfies(entry -> {
      var parent = entry.getAsJsonObject();
      assertThat(parent.get("fqn").getAsString()).isEqualTo(BASE_CLASS_FQN);
      assertThat(parent.get("dependency_kind").getAsString()).isEqualTo("extends");
    });

    var references = client.call("get_references", Map.of("fqn", CLASS_FQN));
    assertThat(references.getAsJsonArray("outbound")).anySatisfy(entry -> {
      var dependency = entry.getAsJsonObject();
      assertThat(dependency.get("fqn").getAsString()).isEqualTo(BASE_CLASS_FQN);
      assertThat(dependency.get("file_path").getAsString()).isEqualTo(FILE_PATH);
      assertThat(dependency.getAsJsonArray("dependency_kinds")).extracting(JsonElement::getAsString).contains("extends");
    });
  }

  private static void assertCallFlow(JsonObject response, String direction, String origin, String target) {
    assertThat(response.get("direction").getAsString()).isEqualTo(direction);
    assertThat(response.get("fqn").getAsString()).isEqualTo(origin);
    assertThat(response.getAsJsonArray("calls")).singleElement().satisfies(entry -> {
      var call = entry.getAsJsonObject();
      assertThat(call.get("fqn").getAsString()).isEqualTo(target);
      assertThat(call.get("depth").getAsInt()).isEqualTo(1);
      assertThat(call.getAsJsonArray("call_site_lines")).extracting(JsonElement::getAsInt).containsExactly(CALL_SITE_LINE);
    });
  }

}
