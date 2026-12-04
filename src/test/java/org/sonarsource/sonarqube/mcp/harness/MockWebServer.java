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
package org.sonarsource.sonarqube.mcp.harness;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import java.util.List;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

public class MockWebServer {
  private final WireMockServer mockServer;

  public MockWebServer() {
    this(options().dynamicPort());
  }

  public MockWebServer(int port) {
    this(options().port(port));
  }

  private MockWebServer(WireMockConfiguration wireMockConfiguration) {
    this.mockServer = new WireMockServer(wireMockConfiguration);
  }

  public void start() {
    mockServer.start();
  }

  public void stop() {
    mockServer.stop();
  }

  public List<ReceivedRequest> getReceivedRequests() {
    return mockServer.getServeEvents().getRequests()
      .stream().map(event -> new ReceivedRequest(event.getRequest().getHeader("Authorization"), event.getRequest().getBodyAsString()))
      .toList();
  }

  public boolean hasReceivedInstalledPluginsRequest() {
    return hasReceivedRequestContaining("/api/plugins/installed");
  }

  public boolean hasReceivedRequestContaining(String urlSubstring) {
    return mockServer.getServeEvents().getRequests()
      .stream()
      .anyMatch(event -> event.getRequest().getUrl().contains(urlSubstring));
  }

  public long countRequestsContaining(String urlSubstring) {
    return mockServer.getServeEvents().getRequests()
      .stream()
      .filter(event -> event.getRequest().getUrl().contains(urlSubstring))
      .count();
  }

  /**
   * Bodies of the requests received with the HTTP method on a URL containing the substring, oldest first.
   */
  public List<String> getReceivedBodies(String method, String urlSubstring) {
    return mockServer.getServeEvents().getRequests().reversed()
      .stream()
      .filter(event -> event.getRequest().getMethod().getName().equals(method) && event.getRequest().getUrl().contains(urlSubstring))
      .map(event -> event.getRequest().getBodyAsString())
      .toList();
  }

  public StubMapping stubFor(MappingBuilder mappingBuilder) {
    return mockServer.stubFor(mappingBuilder);
  }

  public void verify(int count, RequestPatternBuilder requestPattern) {
    mockServer.verify(count, requestPattern);
  }

  public boolean isStubConfigured(String path) {
    return mockServer.listAllStubMappings().getMappings()
      .stream()
      .anyMatch(stub -> {
        var req = stub.getRequest();
        var url = req.getUrl();
        if (url != null) {
          return url.contains(path);
        }
        var urlPath = req.getUrlPath();
        return urlPath != null && urlPath.contains(path);
      });
  }

  public String baseUrl() {
    return mockServer.baseUrl();
  }

  public int getPort() {
    return mockServer.port();
  }
}
