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
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.issues.ChangeIssueStatusTool;
import org.sonarsource.sonarqube.mcp.tools.issues.SearchIssuesTool;
import org.sonarsource.sonarqube.mcp.tools.rules.ShowRuleTool;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class LocalServerHotspotsITest {

  private static final String PROJECT = "mcp-server-hotspots-it";
  private static final String FILE_PATH = "src/main/java/sample/TokenGenerator.java";
  private static final String RULE = "java:S2245";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

  @Test
  @DisabledIfSystemProperty(named = "sonarqube.it.serverVersion", matches = "DEV")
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

  @Test
  @EnabledIfSystemProperty(named = "sonarqube.it.serverVersion", matches = "DEV")
  void should_find_and_review_the_analyzed_security_issue(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation)) {
      analyzeFixture(server, workspace);

      try (var client = server.newClient(storage, "security-hotspots,issues,rules", false)) {
        var rule = call(client, ShowRuleTool.TOOL_NAME, Map.of(ShowRuleTool.KEY_PROPERTY, RULE));
        assertThat(rule.get("type").getAsString()).isEqualTo("VULNERABILITY");
        var hotspots = call(client, "search_security_hotspots", Map.of("projectKey", PROJECT));
        assertThat(hotspots.getAsJsonArray("hotspots")).isEmpty();

        var issue = await().atMost(Duration.ofSeconds(30)).until(() -> call(client, SearchIssuesTool.TOOL_NAME, Map.of(
          SearchIssuesTool.FILES_PROPERTY, List.of(PROJECT + ":" + FILE_PATH),
          SearchIssuesTool.ISSUE_STATUSES_PROPERTY, List.of("OPEN"))).getAsJsonArray("issues").asList().stream()
          .map(JsonElement::getAsJsonObject)
          .filter(entry -> RULE.equals(entry.get("rule").getAsString()))
          .findFirst(), Optional::isPresent).orElseThrow();
        var issueKey = issue.get("key").getAsString();
        assertThat(issueKey).isNotBlank();

        var review = call(client, ChangeIssueStatusTool.TOOL_NAME, Map.of(ChangeIssueStatusTool.KEY_PROPERTY, issueKey,
          ChangeIssueStatusTool.STATUS_PROPERTY, "accept", ChangeIssueStatusTool.COMMENT_PROPERTY, "Reviewed the synthetic fixture"));
        assertThat(review.get("success").getAsBoolean()).isTrue();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
          var accepted = call(client, SearchIssuesTool.TOOL_NAME, Map.of(SearchIssuesTool.ISSUE_KEY_PROPERTY, List.of(issueKey),
            SearchIssuesTool.ISSUE_STATUSES_PROPERTY, List.of("ACCEPTED")));
          assertThat(accepted.getAsJsonArray("issues"))
            .extracting(entry -> entry.getAsJsonObject().get("key").getAsString()).containsExactly(issueKey);
        });
      }
    }
  }

  private static void analyzeFixture(LocalSonarQubeServer server, Path workspace) throws IOException, InterruptedException {
    var source = workspace.resolve(FILE_PATH);
    Files.createDirectories(source.getParent());
    Files.writeString(source, """
      package sample;

      import java.util.Random;

      public final class TokenGenerator {
        public int generateToken() {
          return new Random().nextInt();
        }
      }
      """);
    try (var pom = requireNonNull(LocalServerHotspotsITest.class.getResourceAsStream("/server-hotspot-fixture/pom.xml"))) {
      Files.copy(pom, workspace.resolve("pom.xml"));
    }

    var log = workspace.resolve("scanner.log");
    var report = workspace.resolve("report-task.txt").toAbsolutePath();
    var command = new ArrayList<>(List.of("mvn", "--batch-mode", "--no-transfer-progress"));
    var mavenRepository = System.getProperty("sonarqube.it.mavenRepository");
    if (mavenRepository != null) {
      // Keep Maven's Repox repository ID so it can use the artifacts cached by CI.
      var settings = Files.writeString(workspace.resolve("settings.xml"), """
        <settings>
          <mirrors>
            <mirror>
              <id>sonarsource</id>
              <mirrorOf>*</mirrorOf>
              <url>https://repo.maven.apache.org/maven2</url>
            </mirror>
          </mirrors>
        </settings>
        """);
      command.addAll(List.of("--offline", "--settings", settings.toString(), "-Dmaven.repo.local=" + mavenRepository));
    }
    command.addAll(List.of("compile", "sonar:sonar",
      "-Dsonar.host.url=" + server.url(), "-Dsonar.projectKey=" + PROJECT, "-Dsonar.scm.disabled=true",
      "-Dsonar.branch.autoconfig.disabled=true", "-Dsonar.scanner.skipJreProvisioning=true",
      "-Dsonar.scanner.metadataFilePath=" + report));
    var builder = new ProcessBuilder(command)
      .directory(workspace.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
    var environment = builder.environment();
    environment.put("JAVA_HOME", System.getProperty("java.home"));
    environment.put("MAVEN_SKIP_RC", "true");
    environment.put("SONAR_TOKEN", server.token());
    environment.put("SONAR_USER_HOME", workspace.resolve(".sonar").toString());

    var process = builder.start();
    try {
      assertThat(process.waitFor(5, TimeUnit.MINUTES)).as("Maven analysis finished within five minutes").isTrue();
      assertThat(process.exitValue()).as("Maven analysis log:%n%s", Files.readString(log).replace(server.token(), "[redacted]")).isZero();
    } finally {
      if (process.isAlive()) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
      }
    }

    var metadata = new Properties();
    try (var reader = Files.newBufferedReader(report)) {
      metadata.load(reader);
    }
    awaitAnalysis(server, metadata.getProperty("ceTaskId"));
  }

  private static void awaitAnalysis(LocalSonarQubeServer server, String taskId) {
    assertThat(taskId).isNotBlank();
    var request = HttpRequest.newBuilder(URI.create(server.url() + "/api/ce/task?id=" + taskId))
      .header("Authorization", "Bearer " + server.token()).timeout(REQUEST_TIMEOUT).build();
    try (var http = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
      await().alias("Server analysis " + taskId).atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofSeconds(1)).until(() -> {
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var status = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonObject("task").get("status").getAsString();
        return switch (status) {
          case "SUCCESS" -> true;
          case "PENDING", "IN_PROGRESS" -> false;
          default -> throw new IllegalStateException("Server analysis " + taskId + " returned " + status);
        };
      });
    }
  }

}
