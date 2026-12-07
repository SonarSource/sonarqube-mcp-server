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

import com.google.gson.JsonParser;
import jakarta.annotation.Nullable;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static java.util.Objects.requireNonNull;

final class ServerProject implements AutoCloseable {
  static final String MAIN_BRANCH = "main";
  static final String FILE_PATH = "src/main/java/sample/Example.java";
  static final String ISSUE_RULE = "java:S1118";

  private static final Path SAMPLE_PROJECT = Path.of("projects", "mcp-staging-java");
  private static final List<String> SAMPLE_FILES = List.of("pom.xml", FILE_PATH, "src/test/java/sample/ExampleTest.java",
    "src/main/java/sample/DailyReport.java", "src/main/java/sample/WeeklyReport.java",
    "src/main/java/sample/architecture/consumer/ReportConsumer.java", "src/main/java/sample/architecture/model/ReportModel.java");
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
  private static final String CREATE_PROJECT = "/api/projects/create";
  private static final String DELETE_PROJECT = "/api/projects/delete";

  private final LocalSonarQubeServer server;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build();
  private final String projectKey = "mcp-server-it-" + UUID.randomUUID();
  @Nullable
  private String revision;

  private ServerProject(LocalSonarQubeServer server) {
    this.server = server;
  }

  static ServerProject create(LocalSonarQubeServer server) throws IOException, InterruptedException {
    var project = new ServerProject(server);
    try {
      project.post(CREATE_PROJECT, Map.of(
        "project", project.projectKey, "name", project.projectKey, "visibility", "private", "mainBranch", MAIN_BRANCH));
      return project;
    } catch (IOException | InterruptedException | RuntimeException | Error failure) {
      project.cleanUpAfter(failure);
      throw failure;
    }
  }

  static ServerProject createAnalyzed(LocalSonarQubeServer server, Path workspace) throws IOException, InterruptedException {
    var project = create(server);
    try {
      project.analyze(workspace);
      return project;
    } catch (IOException | InterruptedException | RuntimeException | Error failure) {
      project.cleanUpAfter(failure);
      throw failure;
    }
  }

  String projectKey() {
    return projectKey;
  }

  String fileKey() {
    return projectKey + ":" + FILE_PATH;
  }

  String revision() {
    return requireNonNull(revision, "The Server fixture has no analyzed revision");
  }

  void useIssueProfile() throws IOException, InterruptedException {
    assignJavaProfile("MCP fixture issue profile", ISSUE_RULE);
  }

  void useEmptyJavaProfile() throws IOException, InterruptedException {
    assignJavaProfile("MCP fixture empty profile", null);
  }

  private void assignJavaProfile(String name, @Nullable String ruleKey) throws IOException, InterruptedException {
    var profileName = name + " (" + projectKey + ")";
    var profile = post("/api/qualityprofiles/create", Map.of("language", "java", "name", profileName));
    if (ruleKey != null) {
      var key = JsonParser.parseString(profile).getAsJsonObject().getAsJsonObject("profile").get("key").getAsString();
      post("/api/qualityprofiles/activate_rule", Map.of("key", key, "rule", ruleKey));
    }
    post("/api/qualityprofiles/add_project", Map.of("language", "java", "qualityProfile", profileName, "project", projectKey));
  }

  void analyze(Path workspace) throws IOException, InterruptedException {
    revision = prepareWorkspace(workspace);
    ServerAnalysis.analyze(server, workspace, projectKey, "verify", "-Dsonar.scm.provider=git");
  }

  void analyzeBranch(Path workspace, String branch, String source) throws IOException, InterruptedException {
    prepareTopicBranch(workspace, branch, source);
    ServerAnalysis.analyze(server, workspace, projectKey, "verify", "-Dsonar.scm.provider=git", "-Dsonar.branch.name=" + branch);
  }

  void analyzePullRequest(Path workspace, String branch, String pullRequest, String source) throws IOException, InterruptedException {
    prepareTopicBranch(workspace, branch, source);
    ServerAnalysis.analyze(server, workspace, projectKey, "verify", "-Dsonar.scm.provider=git",
      "-Dsonar.pullrequest.key=" + pullRequest, "-Dsonar.pullrequest.branch=" + branch, "-Dsonar.pullrequest.base=" + MAIN_BRANCH);
  }

  String post(String path, Map<String, String> fields) throws IOException, InterruptedException {
    var response = postForm(path, fields);
    int status = response.statusCode();
    if (status < 200 || status >= 300) {
      throw new IllegalStateException("Server fixture setup " + path + " returned HTTP " + status);
    }
    return response.body();
  }

  @Override
  public void close() throws IOException, InterruptedException {
    boolean interrupted = Thread.interrupted();
    try (http) {
      int status = postForm(DELETE_PROJECT, Map.of("project", projectKey)).statusCode();
      if (status != 404 && (status < 200 || status >= 300)) {
        throw new IllegalStateException("Server fixture removal returned HTTP " + status);
      }
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private void cleanUpAfter(Throwable failure) {
    try {
      close();
    } catch (IOException | InterruptedException | RuntimeException cleanupFailure) {
      failure.addSuppressed(cleanupFailure);
    }
  }

  private HttpResponse<String> postForm(String path, Map<String, String> fields) throws IOException, InterruptedException {
    var form = fields.entrySet().stream().map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue())).collect(Collectors.joining("&"));
    var request = HttpRequest.newBuilder(URI.create(server.url() + path)).timeout(REQUEST_TIMEOUT)
      .header("Authorization", "Bearer " + server.token())
      .header("Content-Type", "application/x-www-form-urlencoded")
      .POST(HttpRequest.BodyPublishers.ofString(form)).build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static String prepareWorkspace(Path workspace) throws IOException, InterruptedException {
    for (var file : SAMPLE_FILES) {
      var destination = workspace.resolve(file);
      Files.createDirectories(destination.getParent());
      Files.copy(SAMPLE_PROJECT.resolve(file), destination);
    }
    git(workspace, "init", "--quiet", "--initial-branch=" + MAIN_BRANCH, "--template=");
    var add = new ArrayList<>(List.of("add", "--"));
    add.addAll(SAMPLE_FILES);
    git(workspace, add.toArray(String[]::new));
    commit(workspace, "Seed Server analysis fixture");
    return git(workspace, "rev-parse", "HEAD");
  }

  private static void prepareTopicBranch(Path workspace, String branch, String source) throws IOException, InterruptedException {
    git(workspace, "switch", "--quiet", "--create", branch, MAIN_BRANCH);
    Files.writeString(workspace.resolve(FILE_PATH), source);
    git(workspace, "add", "--", FILE_PATH);
    commit(workspace, "Change Server analysis fixture on " + branch);
  }

  private static void commit(Path workspace, String message) throws IOException, InterruptedException {
    git(workspace, "commit", "--quiet", "--no-gpg-sign", "-m", message);
  }

  static String git(Path workspace, String... arguments) throws IOException, InterruptedException {
    var command = new ArrayList<>(List.of("git"));
    command.addAll(List.of(arguments));
    var builder = new ProcessBuilder(command).directory(workspace.toFile()).redirectErrorStream(true);
    var environment = builder.environment();
    environment.keySet().removeIf(key -> key.startsWith("GIT_"));
    environment.put("GIT_CONFIG_NOSYSTEM", "1");
    environment.put("GIT_CONFIG_GLOBAL", workspace.resolve(".gitconfig").toAbsolutePath().toString());
    // Git versions before 2.32 do not support GIT_CONFIG_GLOBAL.
    environment.put("HOME", workspace.toString());
    environment.put("XDG_CONFIG_HOME", workspace.resolve(".xdg-config").toAbsolutePath().toString());
    environment.putAll(Map.of(
      "GIT_AUTHOR_NAME", "MCP Server Fixture",
      "GIT_AUTHOR_EMAIL", "mcp-server-fixture@example.invalid",
      "GIT_COMMITTER_NAME", "MCP Server Fixture",
      "GIT_COMMITTER_EMAIL", "mcp-server-fixture@example.invalid"));
    var outputFile = Files.createTempFile(workspace, ".mcp-git-", ".log");
    var process = builder.redirectOutput(outputFile.toFile()).start();
    try {
      if (!process.waitFor(30, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Git " + arguments[0] + " timed out in the Server fixture (log: " + outputFile + ")");
      }
      if (process.exitValue() != 0) {
        throw new IllegalStateException("Git " + arguments[0] + " failed in the Server fixture with code " + process.exitValue() + " (log: " + outputFile + ")");
      }
      var output = Files.readString(outputFile, StandardCharsets.UTF_8).strip();
      Files.delete(outputFile);
      return output;
    } finally {
      if (process.isAlive()) {
        process.destroyForcibly();
      }
    }
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
