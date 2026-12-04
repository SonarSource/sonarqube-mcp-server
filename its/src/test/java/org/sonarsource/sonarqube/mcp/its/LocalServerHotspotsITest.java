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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class LocalServerHotspotsITest {

  private static final String PROJECT = "mcp-server-hotspots-it";
  private static final String FILE_PATH = "src/main/java/sample/Dice.java";
  private static final String RULE = "java:S2245";

  @Test
  void should_find_review_and_read_back_an_analyzed_hotspot(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation)) {
      analyzeFixture(server, workspace);

      try (var client = server.newClient(storage, "security-hotspots", false)) {
        var hotspots = await().atMost(Duration.ofSeconds(30)).until(
          () -> call(client, "search_security_hotspots", Map.of("projectKey", PROJECT, "status", "TO_REVIEW")).getAsJsonArray("hotspots"),
          result -> !result.isEmpty());

        assertThat(hotspots).singleElement().satisfies(entry -> {
          var hotspot = entry.getAsJsonObject();
          assertThat(hotspot.get("project").getAsString()).isEqualTo(PROJECT);
          assertThat(hotspot.get("component").getAsString()).isEqualTo(PROJECT + ":" + FILE_PATH);
          assertThat(hotspot.get("line").getAsInt()).isEqualTo(7);
          assertThat(hotspot.get("status").getAsString()).isEqualTo("TO_REVIEW");
          assertThat(hotspot.get("key").getAsString()).isNotBlank();
        });
        var hotspotKey = hotspots.get(0).getAsJsonObject().get("key").getAsString();
        var details = call(client, "show_security_hotspot", Map.of("hotspotKey", hotspotKey));
        assertThat(details.getAsJsonObject("rule").get("key").getAsString()).isEqualTo(RULE);
        assertThat(details.get("canChangeStatus").getAsBoolean()).isTrue();

        var reviewNote = "Reviewed the fixture for the integration test";
        var review = call(client, "change_security_hotspot_status", Map.of(
          "hotspotKey", hotspotKey, "status", "REVIEWED", "resolution", "SAFE", "comment", reviewNote));
        assertThat(review.get("success").getAsBoolean()).isTrue();
        assertThat(review.get("hotspotKey").getAsString()).isEqualTo(hotspotKey);

        var reviewed = call(client, "show_security_hotspot", Map.of("hotspotKey", hotspotKey));
        assertThat(reviewed.get("status").getAsString()).isEqualTo("REVIEWED");
        assertThat(reviewed.get("resolution").getAsString()).isEqualTo("SAFE");
        assertThat(reviewed.getAsJsonArray("comments")).singleElement().satisfies(entry ->
          assertThat(entry.getAsJsonObject().get("markdown").getAsString()).isEqualTo(reviewNote));
      }
    }
  }

  private static void analyzeFixture(LocalSonarQubeServer server, Path workspace) throws IOException, InterruptedException {
    var source = workspace.resolve(FILE_PATH);
    Files.createDirectories(source.getParent());
    Files.writeString(source, """
      package sample;

      import java.util.Random;

      public final class Dice {
        public int roll() {
          return new Random().nextInt(6) + 1;
        }
      }
      """);
    try (var pom = requireNonNull(LocalServerHotspotsITest.class.getResourceAsStream("/server-hotspot-fixture/pom.xml"))) {
      Files.copy(pom, workspace.resolve("pom.xml"));
    }

    ServerAnalysis.analyze(server, workspace, PROJECT, "compile", "-Dsonar.scm.disabled=true");
  }

}
