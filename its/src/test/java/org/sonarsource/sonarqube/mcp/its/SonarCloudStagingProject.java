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
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static java.util.Objects.requireNonNull;
import static org.sonarsource.sonarqube.mcp.its.McpServerTestContainers.SONAR_CLOUD_API_URL;
import static org.sonarsource.sonarqube.mcp.its.McpServerTestContainers.SONAR_CLOUD_ORGANIZATION;
import static org.sonarsource.sonarqube.mcp.its.McpServerTestContainers.SONAR_CLOUD_URL;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

final class SonarCloudStagingProject implements AutoCloseable {

  static final String MAIN_BRANCH = "main";
  static final String FILE_PATH = "src/main/java/sample/Example.java";
  static final String ISSUE_RULE = "java:S1118";

  private static final String TEST_FILE_PATH = "src/test/java/sample/ExampleTest.java";
  private static final Path SAMPLE_PROJECT = Path.of("projects", "mcp-staging-java");
  private static final List<String> SAMPLE_FILES = List.of("pom.xml", FILE_PATH, TEST_FILE_PATH,
    "src/main/java/sample/DailyReport.java", "src/main/java/sample/WeeklyReport.java",
    "src/main/java/sample/architecture/consumer/ReportConsumer.java", "src/main/java/sample/architecture/model/ReportModel.java");
  private static final Path DEPENDENCY_RISKS_SAMPLE = Path.of("projects", "mcp-staging-dependency-risks");
  private static final String PROJECTS_CREATE = "/api/projects/create";
  private static final String PROJECTS_DELETE = "/api/projects/delete";
  private static final String RENAME_MAIN_BRANCH = "/api/project_branches/rename";
  private static final String QUALITY_GATES_CREATE = "/api/qualitygates/create";
  private static final String QUALITY_GATES_SHOW = "/api/qualitygates/show";
  private static final String QUALITY_GATES_CREATE_CONDITION = "/api/qualitygates/create_condition";
  private static final String QUALITY_GATES_SELECT = "/api/qualitygates/select";
  private static final String QUALITY_GATES_DESTROY = "/api/qualitygates/destroy";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
  private static final Duration SCANNER_TIMEOUT = Duration.ofMinutes(5);
  private static final Duration ANALYSIS_TIMEOUT = Duration.ofMinutes(3);

  private final String token = McpServerTestContainers.getSonarCloudToken();
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build();
  private final String projectKey = "sonarqube-mcp-staging-it-" + UUID.randomUUID();
  @Nullable
  private final String revision;
  private boolean needsCleanup;
  private boolean needsQualityGateCleanup;

  private SonarCloudStagingProject(@Nullable String revision) {
    this.revision = revision;
  }

  static SonarCloudStagingProject create() throws IOException, InterruptedException {
    return createWithWorkspace(null, SAMPLE_PROJECT, SAMPLE_FILES);
  }

  static SonarCloudStagingProject createAnalyzed(Path workspace, String... additionalFiles) throws IOException, InterruptedException {
    var sampleFiles = new ArrayList<>(SAMPLE_FILES);
    sampleFiles.addAll(List.of(additionalFiles));
    return createWithWorkspace(workspace, SAMPLE_PROJECT, sampleFiles);
  }

  static SonarCloudStagingProject createAnalyzedWithDependencyRisks(Path workspace) throws IOException, InterruptedException {
    return createWithWorkspace(workspace, DEPENDENCY_RISKS_SAMPLE, List.of("pom.xml", FILE_PATH));
  }

  private static SonarCloudStagingProject createWithWorkspace(@Nullable Path workspace, Path sampleProject, List<String> sampleFiles)
    throws IOException, InterruptedException {
    var project = new SonarCloudStagingProject(workspace == null ? null : prepareGitWorkspace(workspace, sampleProject, sampleFiles));
    try {
      project.provision();
      if (workspace != null) {
        var renameStatus = project.post(RENAME_MAIN_BRANCH, Map.of("project", project.projectKey, "name", MAIN_BRANCH));
        project.requireSuccess(RENAME_MAIN_BRANCH, renameStatus);
        project.analyze(workspace);
      }
      return project;
    } catch (IOException | InterruptedException | RuntimeException | Error failure) {
      try {
        project.close();
      } catch (IOException | InterruptedException | RuntimeException cleanupFailure) {
        failure.addSuppressed(cleanupFailure);
      }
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
    return requireNonNull(revision, "The staging project has no analyzed revision");
  }

  void limitNewLinesInQualityGate(int maximumNewLines) throws IOException, InterruptedException {
    needsQualityGateCleanup = true;
    requireSuccess(QUALITY_GATES_CREATE, post(QUALITY_GATES_CREATE, Map.of("organization", SONAR_CLOUD_ORGANIZATION, "name", projectKey)));
    var gateId = requireNonNull(findQualityGateId(), "The staging quality gate was not created");
    requireSuccess(QUALITY_GATES_CREATE_CONDITION, post(QUALITY_GATES_CREATE_CONDITION, Map.of(
      "organization", SONAR_CLOUD_ORGANIZATION, "gateId", gateId, "metric", "new_lines", "op", "GT", "error", Integer.toString(maximumNewLines))));
    requireSuccess(QUALITY_GATES_SELECT, post(QUALITY_GATES_SELECT, Map.of(
      "organization", SONAR_CLOUD_ORGANIZATION, "gateId", gateId, "projectKey", projectKey)));
  }

  void analyzeBranch(Path workspace, String branch, String source) throws IOException, InterruptedException {
    prepareTopicBranch(workspace, branch, source);
    awaitAnalysis(scan(workspace, "-Dsonar.branch.name=" + branch, "-Dsonar.branch.target=" + MAIN_BRANCH));
  }

  void analyzePullRequest(Path workspace, String branch, String pullRequest, String source) throws IOException, InterruptedException {
    prepareTopicBranch(workspace, branch, source);
    awaitAnalysis(scan(workspace, "-Dsonar.pullrequest.key=" + pullRequest,
      "-Dsonar.pullrequest.branch=" + branch, "-Dsonar.pullrequest.base=" + MAIN_BRANCH));
  }

  private static void prepareTopicBranch(Path workspace, String branch, String source) throws IOException, InterruptedException {
    git(workspace, "switch", "--quiet", "--create", branch, MAIN_BRANCH);
    Files.writeString(workspace.resolve(FILE_PATH), source);
    git(workspace, "add", "--", FILE_PATH);
    commit(workspace, "Change staging analysis fixture on " + branch);
  }

  private static String prepareGitWorkspace(Path workspace, Path sampleProject, List<String> sampleFiles) throws IOException, InterruptedException {
    for (var file : sampleFiles) {
      var destination = workspace.resolve(file);
      Files.createDirectories(destination.getParent());
      Files.copy(sampleProject.resolve(file), destination);
    }
    git(workspace, "init", "--quiet", "--initial-branch=" + MAIN_BRANCH, "--template=");
    var add = new ArrayList<>(List.of("add", "--"));
    add.addAll(sampleFiles);
    git(workspace, add.toArray(String[]::new));
    commit(workspace, "Seed staging analysis fixture");
    return git(workspace, "rev-parse", "HEAD");
  }

  private static void commit(Path workspace, String message) throws IOException, InterruptedException {
    git(workspace, "-c", "user.name=MCP Staging Fixture", "-c", "user.email=mcp-staging-fixture@example.invalid",
      "commit", "--quiet", "--no-gpg-sign", "-m", message);
  }

  private static String git(Path workspace, String... arguments) throws IOException, InterruptedException {
    var command = new ArrayList<>(List.of("git"));
    command.addAll(List.of(arguments));
    var builder = new ProcessBuilder(command).directory(workspace.toFile()).redirectErrorStream(true);
    // Inherited Git state could redirect these commands outside the disposable fixture.
    var environment = builder.environment();
    environment.keySet().removeIf(key -> key.startsWith("GIT_"));
    environment.put("GIT_CONFIG_NOSYSTEM", "1");
    environment.put("GIT_CONFIG_GLOBAL", workspace.resolve("git-config").toString());
    // Git versions before 2.32 do not support GIT_CONFIG_GLOBAL.
    environment.put("HOME", workspace.toString());
    environment.put("XDG_CONFIG_HOME", workspace.resolve("xdg-config").toString());
    var outputFile = Files.createTempFile("mcp-staging-git-", ".log");
    try {
      var process = builder.redirectOutput(outputFile.toFile()).start();
      try {
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
          throw new IllegalStateException("Git command timed out in staging fixture: git " + String.join(" ", arguments));
        }
        var output = Files.readString(outputFile, StandardCharsets.UTF_8).strip();
        if (process.exitValue() != 0) {
          throw new IllegalStateException("Git command failed in staging fixture: " + output);
        }
        return output;
      } finally {
        if (process.isAlive()) {
          process.destroyForcibly();
        }
      }
    } finally {
      Files.deleteIfExists(outputFile);
    }
  }

  private void provision() throws IOException, InterruptedException {
    // A timed-out creation can still have reached Staging. Clean up this run's exact key in that case.
    needsCleanup = true;
    var status = post(PROJECTS_CREATE, Map.of(
      "organization", SONAR_CLOUD_ORGANIZATION, "project", projectKey, "name", projectKey,
      "visibility", "private"));
    if (status >= 400 && status < 500) {
      needsCleanup = false;
    }
    requireSuccess(PROJECTS_CREATE, status);
  }

  void analyze(Path workspace) throws IOException, InterruptedException {
    awaitAnalysis(scan(workspace));
  }

  private String scan(Path workspace, String... analysisOptions) throws IOException, InterruptedException {
    var scannerLog = workspace.resolve("scanner.log");
    var report = workspace.resolve("report-task.txt").toAbsolutePath();
    Files.deleteIfExists(report);
    var command = new ArrayList<>(List.of("mvn", "--batch-mode", "--no-transfer-progress", "verify", "sonar:sonar",
      "-Dsonar.scanner.sonarcloudUrl=" + SONAR_CLOUD_URL, "-Dsonar.scanner.apiBaseUrl=" + SONAR_CLOUD_API_URL,
      "-Dsonar.organization=" + SONAR_CLOUD_ORGANIZATION,
      "-Dsonar.projectKey=" + projectKey, "-Dsonar.scm.provider=git", "-Dsonar.branch.autoconfig.disabled=true",
      "-Dsonar.scanner.skipJreProvisioning=true", "-Dsonar.scanner.metadataFilePath=" + report));
    command.addAll(List.of(analysisOptions));
    var builder = new ProcessBuilder(command).directory(workspace.toFile()).redirectErrorStream(true).redirectOutput(scannerLog.toFile());
    var environment = builder.environment();
    // Inherited scanner settings can override custom Cloud endpoint selection.
    environment.remove("SONAR_HOST_URL");
    environment.remove("SONAR_REGION");
    environment.remove("SONAR_SCANNER_JSON_PARAMS");
    environment.remove("SONARQUBE_SCANNER_PARAMS");
    environment.put("SONAR_TOKEN", token);
    var process = builder.start();
    try {
      if (!process.waitFor(SCANNER_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
        throw new IllegalStateException("Maven analysis did not finish in " + SCANNER_TIMEOUT + " for " + projectKey);
      }
      if (process.exitValue() != 0) {
        throw new IllegalStateException("Maven analysis failed for " + projectKey + ":\n" + Files.readString(scannerLog).replace(token, "[redacted]"));
      }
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
    var taskId = metadata.getProperty("ceTaskId");
    if (taskId == null || taskId.isBlank()) {
      throw new IllegalStateException("Scanner report has no compute-engine task ID for " + projectKey);
    }
    return taskId;
  }

  private void awaitAnalysis(String taskId) {
    var path = "/api/ce/task?id=" + encode(taskId);
    await().alias("Cloud staging analysis " + taskId + " for " + projectKey)
      .atMost(ANALYSIS_TIMEOUT).pollInterval(Duration.ofSeconds(2)).until(() -> {
        var response = http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
        requireSuccess(path, response.statusCode());
        var task = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonObject("task");
        var status = task.get("status").getAsString();
        return switch (status) {
          case "SUCCESS" -> true;
          case "PENDING", "IN_PROGRESS" -> false;
          default -> throw new IllegalStateException("Cloud staging analysis " + taskId + " for " + projectKey + " returned " + status);
        };
      });
  }

  @Override
  public void close() throws IOException, InterruptedException {
    var interrupted = Thread.interrupted();
    try (http) {
      try {
        cleanupProject();
      } catch (IOException | InterruptedException | RuntimeException | Error failure) {
        try {
          cleanupQualityGate();
        } catch (IOException | InterruptedException | RuntimeException | Error cleanupFailure) {
          failure.addSuppressed(cleanupFailure);
        }
        throw failure;
      }
      cleanupQualityGate();
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private void cleanupProject() throws IOException, InterruptedException {
    if (needsCleanup) {
      var status = post(PROJECTS_DELETE, Map.of("project", projectKey));
      if (status != 404) {
        requireSuccess(PROJECTS_DELETE, status);
      }
      needsCleanup = false;
    }
  }

  private void cleanupQualityGate() throws IOException, InterruptedException {
    if (needsQualityGateCleanup) {
      var gateId = findQualityGateId();
      if (gateId != null) {
        requireSuccess(QUALITY_GATES_DESTROY, post(QUALITY_GATES_DESTROY, Map.of("organization", SONAR_CLOUD_ORGANIZATION, "id", gateId)));
      }
      needsQualityGateCleanup = false;
    }
  }

  @Nullable
  private String findQualityGateId() throws IOException, InterruptedException {
    var path = QUALITY_GATES_SHOW + "?organization=" + encode(SONAR_CLOUD_ORGANIZATION) + "&name=" + encode(projectKey);
    var response = http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() == 404) {
      return null;
    }
    requireSuccess(QUALITY_GATES_SHOW, response.statusCode());
    return JsonParser.parseString(response.body()).getAsJsonObject().get("id").getAsString();
  }

  void deleteWebhookNamed(String name) throws IOException, InterruptedException {
    var path = "/api/webhooks/list?organization=" + encode(SONAR_CLOUD_ORGANIZATION) + "&project=" + encode(projectKey);
    var response = http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    requireSuccess(path, response.statusCode());
    var webhooks = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("webhooks");
    for (var entry : webhooks) {
      var webhook = entry.getAsJsonObject();
      if (!name.equals(webhook.get("name").getAsString())) {
        continue;
      }
      var deletePath = "/api/webhooks/delete";
      var status = post(deletePath, Map.of("webhook", webhook.get("key").getAsString()));
      if (status != 404) {
        requireSuccess(deletePath, status);
      }
    }
  }

  private int post(String path, Map<String, String> params) throws IOException, InterruptedException {
    var form = params.entrySet().stream().map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue())).collect(Collectors.joining("&"));
    var request = request(path).header("Content-Type", "application/x-www-form-urlencoded")
      .POST(HttpRequest.BodyPublishers.ofString(form)).build();
    return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create(SONAR_CLOUD_URL + path)).timeout(REQUEST_TIMEOUT).header("Authorization", "Bearer " + token);
  }

  private void requireSuccess(String path, int status) {
    if (status < 200 || status >= 300) {
      throw new IllegalStateException("Cloud staging " + path + " returned HTTP " + status + " for " + projectKey);
    }
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
