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
import com.sonar.orchestrator.locator.FileLocation;
import io.modelcontextprotocol.client.McpSyncClient;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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

class ServerHotspotsITest {

  private static final String SERVER_VERSION = "sonarqube.it.serverVersion";
  private static final String MINIMUM_SERVER_VERSION = "2025\\.1\\..+";
  private static final String PROJECT = "mcp-server-hotspots-it";
  private static final String FILE_PATH = "src/main/java/sample/TokenGenerator.java";
  private static final String RULE = "java:S2245";
  private static final String XOO_FILE_PATH = "src/main/xoo/Sample.xoo";
  private static final String XOO_PLUGIN_URL = "https://repo.maven.apache.org/maven2/org/sonarsource/sonarqube/sonar-xoo-plugin/"
    + "26.6.0.123539/sonar-xoo-plugin-26.6.0.123539.jar";
  private static final String XOO_PLUGIN_SHA256 = "4dbe09c0e59e3a95910eea7034fcdb13a8915282b1782292bb35fb7d42ca5f46";

  private static LocalSonarQubeServer server;

  @BeforeAll
  static void startLocalServer(@TempDir Path installation) throws IOException, InterruptedException {
    var selectedVersion = System.getProperty(SERVER_VERSION);
    var isPreMigrationServer = selectedVersion != null && selectedVersion.startsWith("2025.1.");
    if (isPreMigrationServer) {
      server = LocalSonarQubeServer.start(installation);
    } else {
      server = LocalSonarQubeServer.start(installation, Map.of(), FileLocation.of(downloadVerifiedXooPlugin(installation).toFile()));
    }
  }

  private static Path downloadVerifiedXooPlugin(Path directory) throws IOException, InterruptedException {
    var plugin = directory.resolve("sonar-xoo-plugin-26.6.0.123539.jar");
    var request = HttpRequest.newBuilder(URI.create(XOO_PLUGIN_URL)).timeout(Duration.ofSeconds(30)).GET().build();
    try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).followRedirects(HttpClient.Redirect.NORMAL).build()) {
      var response = http.send(request, HttpResponse.BodyHandlers.ofFile(plugin));
      if (response.statusCode() != 200) {
        throw new IllegalStateException("Failed to download sonar-xoo-plugin: HTTP " + response.statusCode());
      }
    }
    var digest = sha256(plugin);
    if (!XOO_PLUGIN_SHA256.equals(digest)) {
      throw new IllegalStateException("Unexpected SHA-256 for sonar-xoo-plugin");
    }
    return plugin;
  }

  private static String sha256(Path file) throws IOException {
    MessageDigest digest;
    try {
      digest = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
    try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
      input.transferTo(OutputStream.nullOutputStream());
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  @AfterAll
  static void stopLocalServer() {
    if (server != null) {
      server.close();
    }
  }

  @Test
  @EnabledIfSystemProperty(named = SERVER_VERSION, matches = MINIMUM_SERVER_VERSION)
  void should_find_review_and_read_back_an_analyzed_hotspot(@TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    analyzeFixture(server, workspace);

    try (var client = server.newClient(storage, "security-hotspots", false)) {
      reviewHotspot(client, PROJECT, FILE_PATH, 23, RULE);
    }
  }

  @Test
  @DisabledIfSystemProperty(named = SERVER_VERSION, matches = MINIMUM_SERVER_VERSION)
  void should_review_a_legacy_hotspot_from_a_custom_analyzer(@TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    var source = workspace.resolve(XOO_FILE_PATH);
    Files.createDirectories(source.getParent());
    Files.writeString(source, "HOTSPOT_WITHOUT_CONTEXT\n");
    copyPom(workspace);

    try (var project = ServerProject.create(server);
      var client = server.newClient(storage, "security-hotspots", false)) {
      project.post("/api/qualityprofiles/add_project", Map.of(
        "project", project.projectKey(), "language", "xoo", "qualityProfile", "Sonar way"));
      ServerAnalysis.analyze(server, workspace, project.projectKey(), "compile",
        "-Dsonar.scm.disabled=true", "-Dsonar.sources=src/main/xoo");
      reviewHotspot(client, project.projectKey(), XOO_FILE_PATH, 1, "xoo:Hotspot");
    }
  }

  @Test
  @DisabledIfSystemProperty(named = SERVER_VERSION, matches = MINIMUM_SERVER_VERSION)
  void should_find_and_review_the_analyzed_security_issue(@TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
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

  private static void reviewHotspot(McpSyncClient client, String projectKey, String filePath, int line, String ruleKey) {
    var hotspots = await().atMost(Duration.ofSeconds(30)).until(
      () -> call(client, "search_security_hotspots", Map.of("projectKey", projectKey, "status", "TO_REVIEW")).getAsJsonArray("hotspots"),
      result -> !result.isEmpty());

    assertThat(hotspots).singleElement().satisfies(entry -> {
      var hotspot = entry.getAsJsonObject();
      assertThat(hotspot.get("project").getAsString()).isEqualTo(projectKey);
      assertThat(hotspot.get("component").getAsString()).isEqualTo(projectKey + ":" + filePath);
      assertThat(hotspot.get("line").getAsInt()).isEqualTo(line);
      assertThat(hotspot.get("status").getAsString()).isEqualTo("TO_REVIEW");
      assertThat(hotspot.get("key").getAsString()).isNotBlank();
    });
    var hotspotKey = hotspots.get(0).getAsJsonObject().get("key").getAsString();
    var details = call(client, "show_security_hotspot", Map.of("hotspotKey", hotspotKey));
    assertThat(details.getAsJsonObject("rule").get("key").getAsString()).isEqualTo(ruleKey);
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

  private static void analyzeFixture(LocalSonarQubeServer server, Path workspace) throws IOException, InterruptedException {
    var source = workspace.resolve(FILE_PATH);
    Files.createDirectories(source.getParent());
    try (var fixture = requireNonNull(ServerHotspotsITest.class.getResourceAsStream("/server-hotspot-fixture/" + FILE_PATH))) {
      Files.copy(fixture, source);
    }
    copyPom(workspace);
    ServerAnalysis.analyze(server, workspace, PROJECT, "compile", "-Dsonar.scm.disabled=true");
  }

  private static void copyPom(Path workspace) throws IOException {
    try (var pom = requireNonNull(ServerHotspotsITest.class.getResourceAsStream("/server-hotspot-fixture/pom.xml"))) {
      Files.copy(pom, workspace.resolve("pom.xml"));
    }
  }

}
