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
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.sonarsource.sonarqube.mcp.client.ManagedStdioClientTransport;
import org.sonarsource.sonarqube.mcp.transport.McpJsonMappers;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

final class SonarCloudStagingTestClient implements AutoCloseable {

  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(45);
  // Connected analysis waits up to 30s for analyzer initialization and 30s for the analysis, plus the profile fetch.
  private static final Duration LOCAL_ANALYSIS_REQUEST_TIMEOUT = Duration.ofSeconds(90);

  private final McpSyncClient client;

  private SonarCloudStagingTestClient(McpSyncClient client) {
    this.client = client;
  }

  static SonarCloudStagingTestClient start(Path storage, String toolsets, boolean readOnly) {
    return start(parameters(storage, toolsets, readOnly).args("-jar", McpServerTestContainers.getJarPath()).build());
  }

  static SonarCloudStagingTestClient startWithLocalAnalysis(Path storage) {
    return start(parameters(storage, "analysis", true)
      .args("-jar", McpServerTestContainers.getJarPath())
      .addEnvVar("SONARQUBE_FORCE_LOCAL_ANALYSIS", "true")
      .build(), LOCAL_ANALYSIS_REQUEST_TIMEOUT);
  }

  static SonarCloudStagingTestClient startWithVortex(Path storage, Path workspace, String projectKey) throws URISyntaxException {
    var binary = requireNonNull(SonarCloudStagingTestClient.class.getResource("/binaries/sonar-context-augmentation"));
    var binaryDirectory = Path.of(binary.toURI()).getParent();
    return start(parameters(storage, "vortex", true)
      .args("-Dsonarqube.mcp.workspace.path=" + workspace, "-jar", McpServerTestContainers.getJarPath())
      .addEnvVar("PATH", binaryDirectory + File.pathSeparator + System.getenv("PATH"))
      .addEnvVar("SONARQUBE_PROJECT_KEY", projectKey)
      .addEnvVar("SONAR_SQ_BRANCH", SonarCloudStagingProject.MAIN_BRANCH)
      .addEnvVar("SONAR_WORKSPACE_DIR", workspace.toString())
      .build());
  }

  private static ServerParameters.Builder parameters(Path storage, String toolsets, boolean readOnly) {
    var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    return ServerParameters.builder(java)
      .env(Map.of(
        "STORAGE_PATH", storage.toString(),
        "SONARQUBE_TRANSPORT", "stdio",
        "SONARQUBE_URL", McpServerTestContainers.SONAR_CLOUD_URL,
        "SONARQUBE_CLOUD_API_URL", McpServerTestContainers.SONAR_CLOUD_API_URL,
        "SONARQUBE_IS_CLOUD", "true",
        "SONARQUBE_ORG", McpServerTestContainers.SONAR_CLOUD_ORGANIZATION,
        "SONARQUBE_TOKEN", McpServerTestContainers.getSonarCloudToken(),
        "SONARQUBE_TOOLSETS", toolsets,
        "SONARQUBE_READ_ONLY", Boolean.toString(readOnly),
        "TELEMETRY_DISABLED", "true"))
      .addEnvVar("SONARQUBE_FORCE_LOCAL_ANALYSIS", "false");
  }

  private static SonarCloudStagingTestClient start(ServerParameters parameters) {
    return start(parameters, REQUEST_TIMEOUT);
  }

  private static SonarCloudStagingTestClient start(ServerParameters parameters, Duration requestTimeout) {
    var transport = new ManagedStdioClientTransport("SonarQube Cloud staging", parameters, McpJsonMappers.DEFAULT);
    var client = McpClient.sync(transport).requestTimeout(requestTimeout).initializationTimeout(REQUEST_TIMEOUT).build();

    try {
      client.initialize();
      return new SonarCloudStagingTestClient(client);
    } catch (RuntimeException e) {
      try {
        client.close();
      } catch (RuntimeException closeError) {
        e.addSuppressed(closeError);
      }
      throw e;
    }
  }

  JsonObject call(String tool, Map<String, Object> arguments) {
    return JsonParser.parseString(callText(tool, arguments)).getAsJsonObject();
  }

  String callText(String tool, Map<String, Object> arguments) {
    return callText(tool, arguments, false);
  }

  String callWithError(String tool, Map<String, Object> arguments) {
    return callText(tool, arguments, true);
  }

  private String callText(String tool, Map<String, Object> arguments, boolean expectedError) {
    var result = client.callTool(new McpSchema.CallToolRequest(tool, arguments, null));
    assertThat(result.isError()).as("%s response: %s", tool, result.content()).isEqualTo(expectedError);
    assertThat(result.content()).as("%s content", tool).singleElement().isInstanceOf(McpSchema.TextContent.class);
    return ((McpSchema.TextContent) result.content().getFirst()).text();
  }

  @Override
  public void close() {
    client.close();
  }

}
