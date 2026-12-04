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
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerCatalogITest {

  private static LocalSonarQubeServer server;
  private static McpSyncClient client;

  @BeforeAll
  static void startServer(@TempDir Path installation, @TempDir Path storage) throws IOException, InterruptedException {
    server = LocalSonarQubeServer.start(installation);
    client = server.newClient(storage, "languages,measures,rules,quality-gates,portfolios,agentic-readiness", false);
  }

  @AfterAll
  static void stopServer() {
    try {
      if (client != null) {
        client.close();
      }
    } finally {
      if (server != null) {
        server.close();
      }
    }
  }

  @Test
  void should_list_java_as_a_supported_language() {
    var response = call(client, "list_languages", Map.of("q", "java"));

    assertThat(response.getAsJsonArray("languages")).anySatisfy(entry -> {
      var language = entry.getAsJsonObject();
      assertThat(language.get("key").getAsString()).isEqualTo("java");
      assertThat(language.get("name").getAsString()).isEqualTo("Java");
    });
  }

  @Test
  void should_paginate_metrics() {
    var firstPage = call(client, "search_metrics", Map.of("pageIndex", 1, "pageSize", 2));
    var secondPage = call(client, "search_metrics", Map.of("pageIndex", 2, "pageSize", 2));

    assertThat(firstPage.get("page").getAsInt()).isEqualTo(1);
    assertThat(secondPage.get("page").getAsInt()).isEqualTo(2);
    assertThat(secondPage.get("pageSize").getAsInt()).isEqualTo(2);
    assertThat(secondPage.get("total").getAsInt()).isGreaterThan(4);
    var firstPageKeys = firstPage.getAsJsonArray("metrics").asList().stream()
      .map(JsonElement::getAsJsonObject)
      .map(metric -> metric.get("key").getAsString())
      .toList();
    assertThat(firstPageKeys).hasSize(2).allSatisfy(key -> assertThat(key).isNotBlank());
    var secondPageMetrics = secondPage.getAsJsonArray("metrics");
    assertThat(secondPageMetrics).hasSize(2).allSatisfy(entry -> {
      var metric = entry.getAsJsonObject();
      assertThat(metric.get("key").getAsString()).isNotBlank();
      assertThat(metric.get("type").getAsString()).isNotBlank();
    }).anySatisfy(entry ->
      assertThat(entry.getAsJsonObject().get("key").getAsString()).isNotIn(firstPageKeys));
  }

  @Test
  void should_show_a_java_rule() {
    var rule = call(client, "show_rule", Map.of("key", "java:S106"));

    assertThat(rule.get("key").getAsString()).isEqualTo("java:S106");
    assertThat(rule.get("lang").getAsString()).isEqualTo("java");
    assertThat(rule.get("name").getAsString()).isNotBlank();
    assertThat(rule.getAsJsonArray("descriptionSections")).isNotEmpty();
  }

  @Test
  void should_list_the_built_in_quality_gate() {
    var response = call(client, "list_quality_gates", Map.of());

    assertThat(response.getAsJsonArray("qualityGates")).anySatisfy(entry -> {
      var gate = entry.getAsJsonObject();
      assertThat(gate.get("name").getAsString()).isEqualTo("Sonar way");
      assertThat(gate.get("isBuiltIn").getAsBoolean()).isTrue();
    });
  }

  @Test
  void should_omit_cloud_only_tools_from_the_catalog() {
    assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name).isNotEmpty().doesNotContain(
      "list_organizations",
      "list_enterprises",
      "start_agentic_readiness_assessment",
      "get_agentic_readiness_assessment",
      "list_agentic_readiness_assessments");
  }

}
