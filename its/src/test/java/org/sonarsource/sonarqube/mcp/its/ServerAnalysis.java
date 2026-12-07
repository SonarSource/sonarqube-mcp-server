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
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;

final class ServerAnalysis {
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
  private static final Set<String> SCANNER_ENVIRONMENT = Set.of("PATH", "LANG", "LC_ALL", "SystemRoot", "WINDIR");

  private ServerAnalysis() {
  }

  static void analyze(LocalSonarQubeServer server, Path workspace, String projectKey, String buildGoal, String... analysisOptions)
    throws IOException, InterruptedException {
    var runtime = Files.createTempDirectory("mcp-scanner-");
    try {
      var report = runtime.resolve("report-task.txt").toAbsolutePath();
      var log = runtime.resolve("scanner.log");
      var command = new ArrayList<>(List.of("mvn", "--batch-mode", "--no-transfer-progress"));
      var repository = System.getProperty("sonarqube.it.mavenRepository");
      var settings = Files.writeString(runtime.resolve("settings.xml"), repository == null ? "<settings/>" : """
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
      command.addAll(List.of("--settings", settings.toAbsolutePath().toString()));
      if (repository != null) {
        // Keep the Repox mirror ID associated with the cached dependencies.
        command.addAll(List.of("--offline", "-Dmaven.repo.local=" + repository));
      }
      command.addAll(List.of(buildGoal, "sonar:sonar",
        "-Dsonar.host.url=" + server.url(), "-Dsonar.projectKey=" + projectKey,
        "-Dsonar.branch.autoconfig.disabled=true", "-Dsonar.scanner.skipJreProvisioning=true",
        "-Dsonar.scanner.metadataFilePath=" + report));
      command.addAll(List.of(analysisOptions));
      var builder = new ProcessBuilder(command).directory(workspace.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
      var environment = builder.environment();
      environment.keySet().retainAll(SCANNER_ENVIRONMENT);
      environment.put("JAVA_HOME", System.getProperty("java.home"));
      environment.put("MAVEN_SKIP_RC", "true");
      environment.put("SONAR_TOKEN", server.token());
      environment.put("SONAR_USER_HOME", runtime.resolve("sonar").toAbsolutePath().toString());

      String failure = null;
      var process = builder.start();
      try {
        if (!process.waitFor(5, TimeUnit.MINUTES)) {
          failure = "Server fixture analysis timed out";
        } else if (process.exitValue() != 0) {
          failure = "Server fixture analysis exited with code " + process.exitValue();
        }
      } finally {
        if (process.isAlive()) {
          process.descendants().forEach(ProcessHandle::destroyForcibly);
          process.destroyForcibly();
        }
      }
      if (failure != null) {
        throw failedAnalysis(failure, workspace, log);
      }

      var metadata = new Properties();
      try (var reader = Files.newBufferedReader(report)) {
        metadata.load(reader);
      }
      var taskId = metadata.getProperty("ceTaskId");
      if (taskId == null || taskId.isBlank()) {
        throw new IllegalStateException("Server fixture analysis report has no compute engine task");
      }
      awaitAnalysis(server, taskId);
    } finally {
      deleteRecursively(runtime);
    }
  }

  static IllegalStateException failedAnalysis(String message, Path workspace, Path log) {
    try {
      // During the scan the log is outside the project, so it cannot be indexed.
      var directory = Files.createDirectories(workspace.resolve("target/mcp-it-diagnostics"));
      var savedLog = Files.move(log, directory.resolve("scanner-" + UUID.randomUUID() + ".log"));
      return new IllegalStateException(message + ". Scanner log: " + savedLog);
    } catch (IOException unavailableLog) {
      return new IllegalStateException(message + ". Could not retain the scanner log");
    }
  }

  private static void deleteRecursively(Path directory) throws IOException {
    try (var entries = Files.walk(directory)) {
      for (var entry : entries.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(entry);
      }
    }
  }

  private static void awaitAnalysis(LocalSonarQubeServer server, String taskId) {
    var uri = URI.create(server.url() + "/api/ce/task?id=" + URLEncoder.encode(taskId, StandardCharsets.UTF_8));
    var request = HttpRequest.newBuilder(uri)
      .header("Authorization", "Bearer " + server.token()).timeout(REQUEST_TIMEOUT).build();
    try (var http = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
      await().alias("Server fixture analysis").atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofSeconds(1)).until(() -> {
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
          throw new IllegalStateException("Server compute engine returned HTTP " + response.statusCode());
        }
        var status = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonObject("task").get("status").getAsString();
        return switch (status) {
          case "SUCCESS" -> true;
          case "PENDING", "IN_PROGRESS" -> false;
          default -> throw new IllegalStateException("Server fixture analysis returned " + status);
        };
      });
    }
  }
}
