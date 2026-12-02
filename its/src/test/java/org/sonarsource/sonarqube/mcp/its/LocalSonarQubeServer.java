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

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.sonarsource.sonarqube.mcp.client.ManagedStdioClientTransport;
import org.sonarsource.sonarqube.mcp.transport.McpJsonMappers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.utility.DockerImageName;

import static java.util.Map.entry;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

final class LocalSonarQubeServer implements AutoCloseable {

  static final String VERSION = "25.1.0.102122";

  private static final DockerImageName IMAGE = DockerImageName.parse(
    "docker.io/library/sonarqube@sha256:47e573f85879254dafd7be9845f750155f33de8a6f33542015c31ce050917059");
  private static final String ADMIN_LOGIN = "admin";
  private static final String LOOPBACK = "127.0.0.1";
  private static final int HTTP_PORT = 9000;
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

  private final GenericContainer<?> container;
  private final String url;
  private final String token;

  private LocalSonarQubeServer(GenericContainer<?> container, String url, String token) {
    this.container = container;
    this.url = url;
    this.token = token;
  }

  static LocalSonarQubeServer start() throws IOException, InterruptedException {
    var container = new GenericContainer<>(IMAGE)
      .withExposedPorts(HTTP_PORT)
      .withCreateContainerCmdModifier(cmd -> requireNonNull(cmd.getHostConfig())
        .withPortBindings(new PortBinding(Ports.Binding.bindIp(LOOPBACK), new ExposedPort(HTTP_PORT))))
      // Use disposable storage with enough space for Elasticsearch even on a nearly full Docker host.
      .withTmpFs(Map.of("/opt/sonarqube/data", "rw,size=1g,uid=1000,gid=0"))
      .withEnv("SONAR_ES_BOOTSTRAP_CHECKS_DISABLE", "true")
      .withEnv("SONAR_TELEMETRY_ENABLE", "false")
      // The MCP ping uses an anonymous request. Admin endpoints still enforce their permissions.
      .withEnv("SONAR_FORCEAUTHENTICATION", "false")
      // Web status turns UP before the Compute Engine starts; health and log checks need both.
      .waitingFor(new WaitAllStrategy()
        .withStrategy(Wait.forHttp("/api/system/status").forStatusCode(200)
          .withReadTimeout(Duration.ofSeconds(5)).forResponsePredicate(LocalSonarQubeServer::isUp))
        .withStrategy(Wait.forLogMessage(".*SonarQube is operational.*", 1))
        .withStartupTimeout(Duration.ofMinutes(3)));

    try {
      container.start();
      var url = "http://" + LOOPBACK + ":" + container.getMappedPort(HTTP_PORT);
      return new LocalSonarQubeServer(container, url, bootstrapToken(url));
    } catch (IOException | InterruptedException | RuntimeException | Error failure) {
      try {
        container.close();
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

  McpSyncClient newClient(Path storage, String toolsets, boolean readOnly) {
    var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    var parameters = ServerParameters.builder(java)
      .args("-jar", McpServerTestContainers.getJarPath())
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
        entry("SONARQUBE_DEBUG_ENABLED", "false"),
        entry("TELEMETRY_DISABLED", "true")))
      .build();
    var transport = new ManagedStdioClientTransport("Local SonarQube Server", parameters, McpJsonMappers.DEFAULT);
    transport.setStdErrorHandler(ignored -> {
      // Do not forward raw child output to the public CI logs.
    });
    var client = McpClient.sync(transport).requestTimeout(REQUEST_TIMEOUT).initializationTimeout(REQUEST_TIMEOUT).build();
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
    container.close();
  }

  private static boolean isUp(String response) {
    var status = JsonParser.parseString(response).getAsJsonObject().get("status");
    return status != null && "UP".equals(status.getAsString());
  }

  private static String bootstrapToken(String url) throws IOException, InterruptedException {
    var password = UUID.randomUUID() + "!A7";
    try (var http = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
      // The fresh container's shipped admin password equals the login. Replace it before issuing a token.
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
