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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sonar.orchestrator.Orchestrator;
import com.sonar.orchestrator.config.Configuration;
import com.sonar.orchestrator.container.Edition;
import com.sonar.orchestrator.junit5.OrchestratorExtension;
import com.sonar.orchestrator.locator.Location;
import com.sonar.orchestrator.util.Version;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.sonarsource.sonarqube.mcp.client.ManagedStdioClientTransport;
import org.sonarsource.sonarqube.mcp.transport.McpJsonMappers;

import static java.util.Map.entry;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.sonarsource.sonarqube.mcp.configuration.McpServerLaunchConfiguration.MCP_WORKSPACE_PATH_OVERRIDE_PROPERTY;

final class LocalSonarQubeServer implements AutoCloseable {

  private static final String ADMIN_LOGIN = "admin";
  private static final String LOOPBACK = "127.0.0.1";
  private static final String DISABLED_TELEMETRY_URL = "http://" + LOOPBACK + ":1";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
  private static final Duration LOCAL_ANALYSIS_REQUEST_TIMEOUT = Duration.ofSeconds(90);

  private final Orchestrator orchestrator;
  private final String url;
  private final String token;

  private LocalSonarQubeServer(Orchestrator orchestrator, String url, String token) {
    this.orchestrator = orchestrator;
    this.url = url;
    this.token = token;
  }

  static LocalSonarQubeServer start(Path workspace) throws IOException, InterruptedException {
    return start(workspace, Map.of());
  }

  static LocalSonarQubeServer start(Path workspace, Map<String, String> properties, Location... plugins) throws IOException, InterruptedException {
    var selectedVersion = System.getProperty("sonarqube.it.serverVersion");
    var orchestratorHome = System.getProperty("sonarqube.it.orchestratorHome");
    var config = Configuration.builder()
      .setProperty("orchestrator.home", orchestratorHome != null ? Path.of(orchestratorHome) : workspace)
      .setProperty("orchestrator.workspaceDir", workspace)
      .setProperty("java.home", System.getProperty("java.home"));
    if (selectedVersion != null) {
      var configPath = requireNonNull(System.getProperty("sonarqube.it.orchestratorConfig"), "Missing Server Orchestrator configuration");
      config.setProperty("orchestrator.configUrl", Path.of(configPath).toUri().toString());
    }
    var builder = OrchestratorExtension.builder(config.build())
      .keepBundledPlugins()
      .defaultForceAuthentication()
      .setServerProperty("sonar.web.host", LOOPBACK)
      .setServerProperty("sonar.search.host", LOOPBACK)
      .setServerProperty("sonar.updatecenter.activate", "false")
      .setServerProperty("sonar.telemetry.enable", "false")
      .setServerProperty("sonar.telemetry.url", DISABLED_TELEMETRY_URL)
      .setServerProperty("sonar.telemetry.metrics.url", DISABLED_TELEMETRY_URL)
      .setServerProperty("sonar.gessie.url", DISABLED_TELEMETRY_URL)
      .setServerProperty("sonar.es.bootstrap.checks.disable", "true")
      .setServerProperty("sonar.web.javaAdditionalOpts", "-Djava.security.manager=allow")
      .setServerProperty("sonar.ce.javaAdditionalOpts", "-Djava.security.manager=allow")
      .setStartupLogWatcher(line -> line.contains("SonarQube is operational"));
    properties.forEach(builder::setServerProperty);
    for (var plugin : plugins) {
      builder.addPlugin(plugin);
    }
    if (selectedVersion != null) {
      builder.setEdition(Edition.ENTERPRISE).activateLicense();
    }
    var distribution = System.getProperty("sonarqube.it.distribution");
    if (distribution != null) {
      builder.setZipFile(Path.of(distribution).toFile());
    } else if ("DEV".equals(selectedVersion)) {
      builder.setSonarVersion(selectedVersion);
    } else {
      throw new IllegalStateException("Missing SonarQube distribution path");
    }
    var orchestrator = builder.build();

    try {
      orchestrator.start();
      var url = orchestrator.getServer().getUrl();
      awaitStatusUp(url);
      return new LocalSonarQubeServer(orchestrator, url, bootstrapToken(url));
    } catch (IOException | InterruptedException | RuntimeException | Error failure) {
      try {
        orchestrator.stop();
      } catch (RuntimeException closeFailure) {
        failure.addSuppressed(closeFailure);
      }
      throw failure;
    }
  }

  String url() {
    return url;
  }

  String token() {
    return token;
  }

  Version version() {
    return orchestrator.getServer().version();
  }

  McpSyncClient newClient(Path storage, String toolsets, boolean readOnly) {
    return newClient(storage, toolsets, readOnly, false, List.of(), Map.of());
  }

  McpSyncClient newClientWithLocalAnalysis(Path storage) {
    return newClient(storage, "analysis", true, true, List.of(), Map.of());
  }

  McpSyncClient newClientWithVortexWorkspace(Path storage, Path workspace) throws URISyntaxException {
    var binary = requireNonNull(LocalSonarQubeServer.class.getResource("/binaries/sonar-context-augmentation"));
    var binaryDirectory = Path.of(binary.toURI()).getParent();
    return newClient(storage, "vortex,cag,analysis,system", false, false,
      List.of("-D" + MCP_WORKSPACE_PATH_OVERRIDE_PROPERTY + "=" + workspace), Map.of(
        "PATH", binaryDirectory + File.pathSeparator + System.getenv("PATH"),
        "SONAR_WORKSPACE_DIR", workspace.toString()));
  }

  private McpSyncClient newClient(Path storage, String toolsets, boolean readOnly, boolean forceLocalAnalysis,
    List<String> jvmArguments, Map<String, String> environment) {
    var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    var args = new ArrayList<>(jvmArguments);
    args.add("-jar");
    args.add(McpServerTestContainers.getJarPath());
    var parameters = ServerParameters.builder(java)
      .args(args)
      .env(Map.ofEntries(
        entry("STORAGE_PATH", storage.toString()),
        entry("SONARQUBE_TRANSPORT", "stdio"),
        entry("SONARQUBE_URL", url),
        entry("SONARQUBE_ORG", ""),
        entry("SONARQUBE_IS_CLOUD", "false"),
        entry("SONARQUBE_IDE_PORT", ""),
        entry("SONARQUBE_PROJECT_KEY", ""),
        entry("SONARQUBE_TOKEN", token),
        entry("SONARQUBE_TOOLSETS", toolsets),
        entry("SONARQUBE_READ_ONLY", Boolean.toString(readOnly)),
        entry("SONARQUBE_FORCE_LOCAL_ANALYSIS", Boolean.toString(forceLocalAnalysis)),
        entry("SONARQUBE_DEBUG_ENABLED", "false"),
        entry("TELEMETRY_DISABLED", "true")))
      .env(environment)
      .build();
    var transport = new ManagedStdioClientTransport("Local SonarQube Server", parameters, McpJsonMappers.DEFAULT);
    transport.setStdErrorHandler(ignored -> {
      // Do not forward raw child output to the public CI logs.
    });
    var requestTimeout = forceLocalAnalysis ? LOCAL_ANALYSIS_REQUEST_TIMEOUT : REQUEST_TIMEOUT;
    var client = McpClient.sync(transport).requestTimeout(requestTimeout).initializationTimeout(Duration.ofSeconds(90)).build();
    try {
      client.initialize();
      return client;
    } catch (RuntimeException | Error failure) {
      try {
        client.close();
      } catch (RuntimeException closeFailure) {
        failure.addSuppressed(closeFailure);
      }
      throw failure;
    }
  }

  static JsonObject call(McpSyncClient client, String tool, Map<String, Object> arguments) {
    var result = client.callTool(new McpSchema.CallToolRequest(tool, arguments, null));
    assertThat(result.isError()).as("%s call failed", tool).isFalse();
    assertThat(result.content()).as("%s text response", tool).singleElement().isInstanceOf(McpSchema.TextContent.class);
    return JsonParser.parseString(((McpSchema.TextContent) result.content().getFirst()).text()).getAsJsonObject();
  }

  @Override
  public void close() {
    orchestrator.stop();
  }

  private static void awaitStatusUp(String url) {
    var timeout = Duration.ofSeconds(5);
    var request = HttpRequest.newBuilder(URI.create(url + "/api/system/status")).timeout(timeout).build();
    try (var http = HttpClient.newBuilder().connectTimeout(timeout).build()) {
      await().alias("local SonarQube status UP").atMost(REQUEST_TIMEOUT).pollInterval(Duration.ofSeconds(1))
        .ignoreException(IOException.class).until(() -> {
          var response = http.send(request, HttpResponse.BodyHandlers.ofString());
          return response.statusCode() == 200
            && "UP".equals(JsonParser.parseString(response.body()).getAsJsonObject().get("status").getAsString());
        });
    }
  }

  private static String bootstrapToken(String url) throws IOException, InterruptedException {
    var password = UUID.randomUUID() + "!A7";
    try (var http = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
      // A fresh installation ships with the admin login as its password.
      post(http, url, "/api/users/change_password", ADMIN_LOGIN,
        Map.of("login", ADMIN_LOGIN, "previousPassword", ADMIN_LOGIN, "password", password));
      var response = post(http, url, "/api/user_tokens/generate", password,
        Map.of("name", "mcp-local-integration", "type", "USER_TOKEN"));
      var token = JsonParser.parseString(response).getAsJsonObject().get("token").getAsString();
      if (token.isBlank()) {
        throw new IllegalStateException("SonarQube did not generate a user token");
      }
      return token;
    }
  }

  private static String post(HttpClient http, String url, String path, String password, Map<String, String> form)
    throws IOException, InterruptedException {
    var credential = Base64.getEncoder().encodeToString((ADMIN_LOGIN + ":" + password).getBytes(StandardCharsets.UTF_8));
    var body = form.entrySet().stream().map(field -> encode(field.getKey()) + "=" + encode(field.getValue())).collect(Collectors.joining("&"));
    var request = HttpRequest.newBuilder(URI.create(url + path)).timeout(REQUEST_TIMEOUT)
      .header("Authorization", "Basic " + credential)
      .header("Content-Type", "application/x-www-form-urlencoded")
      .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    var response = http.send(request, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new IllegalStateException("Local SonarQube " + path + " returned HTTP " + response.statusCode());
    }
    return response.body();
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

}
