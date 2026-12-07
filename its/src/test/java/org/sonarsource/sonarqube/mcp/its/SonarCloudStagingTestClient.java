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
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.sonarsource.sonarqube.mcp.client.ManagedStdioClientTransport;
import org.sonarsource.sonarqube.mcp.transport.McpJsonMappers;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

final class SonarCloudStagingTestClient implements AutoCloseable {

  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(45);

  private final McpSyncClient client;

  private SonarCloudStagingTestClient(McpSyncClient client) {
    this.client = client;
  }

  static SonarCloudStagingTestClient start(Path storage, String toolsets, boolean readOnly) {
    var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    var parameters = ServerParameters.builder(java)
      .args("-jar", McpServerTestContainers.getJarPath())
      .env(Map.ofEntries(
        entry("STORAGE_PATH", storage.toString()),
        entry("SONARQUBE_TRANSPORT", "stdio"),
        entry("SONARQUBE_URL", McpServerTestContainers.SONAR_CLOUD_URL),
        entry("SONARQUBE_CLOUD_API_URL", McpServerTestContainers.SONAR_CLOUD_API_URL),
        entry("SONARQUBE_IS_CLOUD", "true"),
        entry("SONARQUBE_ORG", McpServerTestContainers.SONAR_CLOUD_ORGANIZATION),
        entry("SONARQUBE_IDE_PORT", ""),
        entry("SONARQUBE_PROJECT_KEY", ""),
        entry("SONARQUBE_TOKEN", McpServerTestContainers.getSonarCloudToken()),
        entry("SONARQUBE_TOOLSETS", toolsets),
        entry("SONARQUBE_READ_ONLY", Boolean.toString(readOnly)),
        entry("SONARQUBE_DEBUG_ENABLED", "false"),
        entry("TELEMETRY_DISABLED", "true")))
      .build();
    var transport = new ManagedStdioClientTransport("SonarQube Cloud staging", parameters, McpJsonMappers.DEFAULT);
    var client = McpClient.sync(transport).requestTimeout(REQUEST_TIMEOUT).initializationTimeout(REQUEST_TIMEOUT).build();

    try {
      client.initialize();
      return new SonarCloudStagingTestClient(client);
    } catch (RuntimeException | Error failure) {
      try {
        client.close();
      } catch (RuntimeException closeError) {
        failure.addSuppressed(closeError);
      }
      throw failure;
    }
  }

  JsonObject call(String tool, Map<String, Object> arguments) {
    var result = client.callTool(new McpSchema.CallToolRequest(tool, arguments, null));
    assertThat(result.isError()).as("%s response: %s", tool, result.content()).isFalse();
    assertThat(result.content()).as("%s content", tool).singleElement().isInstanceOf(McpSchema.TextContent.class);
    return JsonParser.parseString(((McpSchema.TextContent) result.content().getFirst()).text()).getAsJsonObject();
  }

  @Override
  public void close() {
    client.close();
  }

}
