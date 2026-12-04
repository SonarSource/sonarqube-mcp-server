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
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

record ServerArchitectureDependency(String from, String to) {

  private static final String CONSUMER = "sample.architecture.consumer.ReportConsumer";
  private static final String MODEL = "sample.architecture.model.ReportModel";

  static ServerArchitectureDependency awaitAnalyzed(McpSyncClient client, String projectKey) {
    return await().atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofSeconds(3))
      .until(() -> findAnalyzed(client, projectKey), Optional::isPresent).orElseThrow();
  }

  private static Optional<ServerArchitectureDependency> findAnalyzed(McpSyncClient client, String projectKey) {
    var current = call(client, "architecture_get", Map.of("target", "current", "projectKey", projectKey, "language", "java", "depth", 12));
    assertThat(current.get("projectKey").getAsString()).isEqualTo(projectKey);
    return current.getAsJsonArray("graphs").asList().stream()
      .flatMap(graph -> graph.getAsJsonObject().getAsJsonArray("edges").asList().stream())
      .map(JsonElement::getAsJsonObject)
      .filter(edge -> edge.get("weight").getAsInt() > 0)
      .map(edge -> new ServerArchitectureDependency(edge.get("from").getAsString(), edge.get("to").getAsString()))
      .filter(edge -> edge.from().endsWith(CONSUMER) && edge.to().endsWith(MODEL))
      .findFirst();
  }

}
