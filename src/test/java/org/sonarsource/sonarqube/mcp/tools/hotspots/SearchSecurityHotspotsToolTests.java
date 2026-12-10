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
package org.sonarsource.sonarqube.mcp.tools.hotspots;

import com.github.tomakehurst.wiremock.http.Body;
import com.google.gson.Gson;
import com.google.gson.JsonParser;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.Nullable;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.SonarQubeMcpServer;
import org.sonarsource.sonarqube.mcp.harness.ReceivedRequest;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTest;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTestHarness;
import org.sonarsource.sonarqube.mcp.serverapi.hotspots.HotspotsApi;
import org.sonarsource.sonarqube.mcp.serverapi.system.SystemApi;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpTestClient.assertResultEquals;

class SearchSecurityHotspotsToolTests {

  @SonarQubeMcpServerTest
  void it_should_validate_annotations(SonarQubeMcpServerTestHarness harness) {
    var mcpClient = harness.newClient();

    var tool = mcpClient.listTools().stream().filter(t -> t.name().equals(SearchSecurityHotspotsTool.TOOL_NAME)).findFirst().orElseThrow();

    assertThat(tool.annotations()).isNotNull();
    assertThat(tool.annotations().readOnlyHint()).isTrue();
    assertThat(tool.annotations().openWorldHint()).isTrue();
    assertThat(tool.annotations().idempotentHint()).isFalse();
    assertThat(tool.annotations().destructiveHint()).isFalse();

    assertThat(tool.description()).isEqualTo("Search for Security Hotspots in a project. "
      + "Deprecated: Security Hotspots are being migrated to issues. "
      + "For security findings, prefer search_sonar_issues_in_projects with impactSoftwareQualities=[\"SECURITY\"] "
      + "(migrated hotspots carry tags=[\"former-hotspot\"]); unmigrated servers may still hold remaining hotspots.");
    assertThat(tool.outputSchema()).isNull();
  }

  @Nested
  class WithSonarQubeCloud {

    @SonarQubeMcpServerTest
    void it_should_return_an_error_if_the_request_fails_due_to_token_permission(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?projectKey=my-project").willReturn(aResponse().withStatus(403)));
      var mcpClient = harness.newClient(Map.of(
        "SONARQUBE_ORG", "org"));

      var result = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));

      assertThat(result).isEqualTo(McpSchema.CallToolResult.builder().isError(true).addTextContent("An error occurred during the tool execution: SonarQube answered with Forbidden. Please verify your token has the required permissions for this operation.").build());
    }

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_when_api_returns_not_found(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, "projectKey", 404, Map.of("SONARQUBE_ORG", "org"));
    }

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_when_api_returns_gone(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, "projectKey", 410, Map.of("SONARQUBE_ORG", "org"));
    }

    @SonarQubeMcpServerTest
    void it_should_fetch_hotspots_for_a_project(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?projectKey=my-project")
        .willReturn(aResponse().withResponseBody(
          Body.fromJsonBytes("""
            {
                "paging": {
                  "pageIndex": 1,
                  "pageSize": 100,
                  "total": 1
                },
                "hotspots": [%s],
                "components": []
              }
            """.formatted(generateHotspot(hotspotKey)).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient(Map.of(
        "SONARQUBE_ORG", "org"));

      var result = mcpClient.callTool(
        SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));

      assertResultEquals(result, """
        {
          "hotspots" : [ {
            "key" : "AXJMFm6ERa2AinNL_0fP",
            "component" : "com.example:project:src/main/java/com/example/Service.java",
            "project" : "com.example:project",
            "securityCategory" : "sql-injection",
            "vulnerabilityProbability" : "HIGH",
            "status" : "TO_REVIEW",
            "line" : 42,
            "message" : "Make sure using this hardcoded IP address is safe here.",
            "assignee" : "john.doe",
            "author" : "jane.smith",
            "creationDate" : "2023-05-13T17:55:39+0200",
            "updateDate" : "2023-05-14T10:20:15+0200",
            "textRange" : {
              "startLine" : 42,
              "endLine" : 42,
              "startOffset" : 15,
              "endOffset" : 30
            },
            "ruleKey" : "java:S1313"
          } ],
          "paging" : {
            "pageIndex" : 1,
            "pageSize" : 100,
            "total" : 1
          },
          "deprecationNotice" : %s
        }""".formatted(HotspotTestSupport.DEPRECATION_NOTICE_JSON));
      assertThat(harness.getMockSonarQubeServer().getReceivedRequests())
        .contains(new ReceivedRequest("Bearer token", ""));
    }

    @SonarQubeMcpServerTest
    void it_should_filter_by_status(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?projectKey=my-project&status=REVIEWED")
        .willReturn(aResponse().withResponseBody(
          Body.fromJsonBytes("""
            {
                "paging": {
                  "pageIndex": 1,
                  "pageSize": 100,
                  "total": 1
                },
                "hotspots": [%s],
                "components": []
              }
            """.formatted(generateReviewedHotspot(hotspotKey)).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient(Map.of(
        "SONARQUBE_ORG", "org"));

      var result = mcpClient.callTool(
        SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(
          SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project",
          SearchSecurityHotspotsTool.STATUS_PROPERTY, "REVIEWED"));

      assertResultEquals(result, """
        {
          "hotspots" : [ {
            "key" : "AXJMFm6ERa2AinNL_0fP",
            "component" : "com.example:project:src/main/java/com/example/Service.java",
            "project" : "com.example:project",
            "securityCategory" : "sql-injection",
            "vulnerabilityProbability" : "HIGH",
            "status" : "REVIEWED",
            "resolution" : "SAFE",
            "line" : 42,
            "message" : "Make sure using this hardcoded IP address is safe here.",
            "assignee" : "john.doe",
            "author" : "jane.smith",
            "creationDate" : "2023-05-13T17:55:39+0200",
            "updateDate" : "2023-05-14T10:20:15+0200",
            "textRange" : {
              "startLine" : 42,
              "endLine" : 42,
              "startOffset" : 15,
              "endOffset" : 30
            },
            "ruleKey" : "java:S1313"
          } ],
          "paging" : {
            "pageIndex" : 1,
            "pageSize" : 100,
            "total" : 1
          },
          "deprecationNotice" : %s
        }""".formatted(HotspotTestSupport.DEPRECATION_NOTICE_JSON));
    }

    @SonarQubeMcpServerTest
    void it_should_fetch_hotspots_with_pagination(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?projectKey=my-project&p=2&ps=50")
        .willReturn(aResponse().withResponseBody(
          Body.fromJsonBytes("""
            {
                "paging": {
                  "pageIndex": 2,
                  "pageSize": 50,
                  "total": 150
                },
                "hotspots": [%s],
                "components": []
              }
            """.formatted(generateHotspot(hotspotKey)).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient(Map.of(
        "SONARQUBE_ORG", "org"));

      var result = mcpClient.callTool(
        SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(
          SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project",
          SearchSecurityHotspotsTool.PAGE_INDEX_PROPERTY, 2,
          SearchSecurityHotspotsTool.PAGE_SIZE_PROPERTY, 50));

      assertResultEquals(result, """
        {
          "hotspots" : [ {
            "key" : "AXJMFm6ERa2AinNL_0fP",
            "component" : "com.example:project:src/main/java/com/example/Service.java",
            "project" : "com.example:project",
            "securityCategory" : "sql-injection",
            "vulnerabilityProbability" : "HIGH",
            "status" : "TO_REVIEW",
            "line" : 42,
            "message" : "Make sure using this hardcoded IP address is safe here.",
            "assignee" : "john.doe",
            "author" : "jane.smith",
            "creationDate" : "2023-05-13T17:55:39+0200",
            "updateDate" : "2023-05-14T10:20:15+0200",
            "textRange" : {
              "startLine" : 42,
              "endLine" : 42,
              "startOffset" : 15,
              "endOffset" : 30
            },
            "ruleKey" : "java:S1313"
          } ],
          "paging" : {
            "pageIndex" : 2,
            "pageSize" : 50,
            "total" : 150
          },
          "deprecationNotice" : %s
        }""".formatted(HotspotTestSupport.DEPRECATION_NOTICE_JSON));
    }

    @SonarQubeMcpServerTest
    void it_should_include_empty_result_hint_and_deprecation_notice_when_no_hotspots_found(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?projectKey=my-project")
        .willReturn(okJson(EMPTY_SEARCH_RESPONSE)));
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?hotspots=migrated-key")
        .willReturn(okJson(EMPTY_SEARCH_RESPONSE)));
      var mcpClient = harness.newClient(Map.of("SONARQUBE_ORG", "org"));

      var byProject = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));
      var byHotspotKeys = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(SearchSecurityHotspotsTool.HOTSPOT_KEYS_PROPERTY, List.of("migrated-key")));

      var expected = expectedEmptyResultJson(1, 100, 0,
        HotspotTestSupport.DEPRECATION_NOTICE_JSON, HotspotTestSupport.EMPTY_RESULT_HINT_JSON);
      assertResultEquals(byProject, expected);
      assertResultEquals(byHotspotKeys, expected);
      assertThat(harness.getMockSonarQubeServer().countRequestsContaining(SystemApi.STATUS_PATH)).isZero();
    }
  }

  @Nested
  class WithSonarQubeServer {

    @SonarQubeMcpServerTest
    void it_should_return_an_error_if_the_request_fails_due_to_token_permission(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project").willReturn(aResponse().withStatus(403)));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));

      assertThat(result).isEqualTo(McpSchema.CallToolResult.builder().isError(true).addTextContent("An error occurred during the tool execution: SonarQube answered with Forbidden. Please verify your token has the required permissions for this operation.").build());
    }

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_when_api_returns_not_found(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, "project", 404, Map.of());
    }

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_when_api_returns_gone(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, "project", 410, Map.of());
    }

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_on_community_build_when_api_is_unavailable(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, "project", 404, Map.of("SONARQUBE_VERSION", "25.1.0.102122"));
    }

    @SonarQubeMcpServerTest
    void it_should_propagate_client_error_unchanged(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project").willReturn(aResponse().withStatus(400)));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME, Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));

      assertThat(result.isError()).isTrue();
      assertThat(result.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
        content -> assertThat(content.text()).contains("An error occurred during the tool execution: Error 400"));
    }

    @SonarQubeMcpServerTest
    void it_should_fetch_hotspots_for_a_project(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project&status=TO_REVIEW")
        .willReturn(aResponse().withResponseBody(
          Body.fromJsonBytes("""
            {
                "paging": {
                  "pageIndex": 1,
                  "pageSize": 100,
                  "total": 1
                },
                "hotspots": [%s],
                "components": []
              }
            """.formatted(generateHotspot(hotspotKey)).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient(Map.of("SONARQUBE_VERSION", "26.11.0.134175"));

      var result = mcpClient.callTool(
        SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(
          SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project",
          SearchSecurityHotspotsTool.STATUS_PROPERTY, "TO_REVIEW"));

      assertResultEquals(result, """
        {
          "hotspots" : [ {
            "key" : "AXJMFm6ERa2AinNL_0fP",
            "component" : "com.example:project:src/main/java/com/example/Service.java",
            "project" : "com.example:project",
            "securityCategory" : "sql-injection",
            "vulnerabilityProbability" : "HIGH",
            "status" : "TO_REVIEW",
            "line" : 42,
            "message" : "Make sure using this hardcoded IP address is safe here.",
            "assignee" : "john.doe",
            "author" : "jane.smith",
            "creationDate" : "2023-05-13T17:55:39+0200",
            "updateDate" : "2023-05-14T10:20:15+0200",
            "textRange" : {
              "startLine" : 42,
              "endLine" : 42,
              "startOffset" : 15,
              "endOffset" : 30
            },
            "ruleKey" : "java:S1313"
          } ],
          "paging" : {
            "pageIndex" : 1,
            "pageSize" : 100,
            "total" : 1
          },
          "deprecationNotice" : %s
        }""".formatted(HotspotTestSupport.DEPRECATION_NOTICE_JSON));
      assertThat(harness.getMockSonarQubeServer().getReceivedRequests())
        .contains(new ReceivedRequest("Bearer token", ""));
    }

    @SonarQubeMcpServerTest
    void it_should_filter_by_pull_request(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project&pullRequest=123")
        .willReturn(aResponse().withResponseBody(
          Body.fromJsonBytes("""
            {
                "paging": {
                  "pageIndex": 1,
                  "pageSize": 100,
                  "total": 1
                },
                "hotspots": [%s],
                "components": []
              }
            """.formatted(generateHotspot(hotspotKey)).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(
        SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(
          SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project",
          SearchSecurityHotspotsTool.PULL_REQUEST_PROPERTY, "123"));

      assertResultEquals(result, """
        {
          "hotspots" : [ {
            "key" : "AXJMFm6ERa2AinNL_0fP",
            "component" : "com.example:project:src/main/java/com/example/Service.java",
            "project" : "com.example:project",
            "securityCategory" : "sql-injection",
            "vulnerabilityProbability" : "HIGH",
            "status" : "TO_REVIEW",
            "line" : 42,
            "message" : "Make sure using this hardcoded IP address is safe here.",
            "assignee" : "john.doe",
            "author" : "jane.smith",
            "creationDate" : "2023-05-13T17:55:39+0200",
            "updateDate" : "2023-05-14T10:20:15+0200",
            "textRange" : {
              "startLine" : 42,
              "endLine" : 42,
              "startOffset" : 15,
              "endOffset" : 30
            },
            "ruleKey" : "java:S1313"
          } ],
          "paging" : {
            "pageIndex" : 1,
            "pageSize" : 100,
            "total" : 1
          },
          "deprecationNotice" : %s
        }""".formatted(HotspotTestSupport.DEPRECATION_NOTICE_JSON));
    }

    @SonarQubeMcpServerTest
    void it_should_ignore_blank_pull_request(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project")
        .willReturn(aResponse().withResponseBody(
          Body.fromJsonBytes("""
            {
                "paging": {
                  "pageIndex": 1,
                  "pageSize": 100,
                  "total": 1
                },
                "hotspots": [%s],
                "components": []
              }
            """.formatted(generateHotspot(hotspotKey)).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(
        SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(
          SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project",
          SearchSecurityHotspotsTool.PULL_REQUEST_PROPERTY, ""));

      assertResultEquals(result, """
        {
          "hotspots" : [ {
            "key" : "AXJMFm6ERa2AinNL_0fP",
            "component" : "com.example:project:src/main/java/com/example/Service.java",
            "project" : "com.example:project",
            "securityCategory" : "sql-injection",
            "vulnerabilityProbability" : "HIGH",
            "status" : "TO_REVIEW",
            "line" : 42,
            "message" : "Make sure using this hardcoded IP address is safe here.",
            "assignee" : "john.doe",
            "author" : "jane.smith",
            "creationDate" : "2023-05-13T17:55:39+0200",
            "updateDate" : "2023-05-14T10:20:15+0200",
            "textRange" : {
              "startLine" : 42,
              "endLine" : 42,
              "startOffset" : 15,
              "endOffset" : 30
            },
            "ruleKey" : "java:S1313"
          } ],
          "paging" : {
            "pageIndex" : 1,
            "pageSize" : 100,
            "total" : 1
          },
          "deprecationNotice" : %s
        }""".formatted(HotspotTestSupport.DEPRECATION_NOTICE_JSON));
    }

    @SonarQubeMcpServerTest
    void it_should_include_deprecation_notice_when_no_hotspots_found(SonarQubeMcpServerTestHarness harness) {
      assertEmptySearchDeprecation(harness, Map.of(), true, true);
    }

    @SonarQubeMcpServerTest
    void it_should_deprecate_on_server_2026_5(SonarQubeMcpServerTestHarness harness) {
      assertEmptySearchDeprecation(harness, Map.of("SONARQUBE_VERSION", "2026.5"), true, true);
    }

    @SonarQubeMcpServerTest
    void it_should_omit_empty_result_hint_when_empty_page_has_non_zero_total(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project&p=4&ps=50")
        .willReturn(okJson("{\"paging\":{\"pageIndex\":4,\"pageSize\":50,\"total\":150},\"hotspots\":[],\"components\":[]}")));
      var mcpClient = harness.newClient(Map.of("SONARQUBE_VERSION", "2026.5"));

      var result = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME, Map.of(
        SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project",
        SearchSecurityHotspotsTool.PAGE_INDEX_PROPERTY, 4,
        SearchSecurityHotspotsTool.PAGE_SIZE_PROPERTY, 50));

      assertResultEquals(result, expectedEmptyResultJson(4, 50, 150, HotspotTestSupport.DEPRECATION_NOTICE_JSON, null));
    }

    @SonarQubeMcpServerTest
    void it_should_include_empty_result_hint_when_total_is_missing_on_first_page(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project")
        .willReturn(okJson("{\"paging\":{\"pageIndex\":1,\"pageSize\":100},\"hotspots\":[],\"components\":[]}")));
      var mcpClient = harness.newClient(Map.of("SONARQUBE_VERSION", "2026.5"));

      var result = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME,
        Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));

      assertResultEquals(result, expectedEmptyResultJson(1, 100, null,
        HotspotTestSupport.DEPRECATION_NOTICE_JSON, HotspotTestSupport.EMPTY_RESULT_HINT_JSON));
    }

    @SonarQubeMcpServerTest
    void it_should_omit_empty_result_hint_when_total_is_missing_on_later_page(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project&p=2")
        .willReturn(okJson("{\"paging\":{\"pageIndex\":2,\"pageSize\":100},\"hotspots\":[],\"components\":[]}")));
      var mcpClient = harness.newClient(Map.of("SONARQUBE_VERSION", "2026.5"));

      var result = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME, Map.of(
        SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project",
        SearchSecurityHotspotsTool.PAGE_INDEX_PROPERTY, 2));

      assertResultEquals(result, expectedEmptyResultJson(2, 100, null, HotspotTestSupport.DEPRECATION_NOTICE_JSON, null));
    }

    @SonarQubeMcpServerTest
    void it_should_advise_enabling_issues_toolset_when_issues_disabled(SonarQubeMcpServerTestHarness harness) {
      assertEmptySearchDeprecation(harness, Map.of("SONARQUBE_TOOLSETS", "security-hotspots"), true, false);
    }

    @SonarQubeMcpServerTest
    void it_should_not_deprecate_on_server_before_2026_5(SonarQubeMcpServerTestHarness harness) {
      assertEmptySearchDeprecation(harness, Map.of("SONARQUBE_VERSION", "2026.4"), false, true);
    }

    @SonarQubeMcpServerTest
    void it_should_not_deprecate_on_community_build_before_26_8(SonarQubeMcpServerTestHarness harness) {
      assertEmptySearchDeprecation(harness, Map.of("SONARQUBE_VERSION", "26.7"), false, true);
    }
  }

  @Nested
  class OverHttp {

    @SonarQubeMcpServerTest
    void it_should_adapt_hotspot_deprecation_and_hint_for_per_request_toolsets_header(SonarQubeMcpServerTestHarness harness,
      @TempDir Path storage) throws Exception {
      var mockServer = harness.getMockSonarQubeServer();
      var environment = Map.of(
        "STORAGE_PATH", storage.toString(),
        "SONARQUBE_TRANSPORT", "http",
        "SONARQUBE_HTTP_PORT", "0",
        "SONARQUBE_VERSION", "2026.5",
        "SONARQUBE_URL", mockServer.baseUrl(),
        "TELEMETRY_DISABLED", "true");
      harness.prepareMockWebServer(environment);
      mockServer.stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project")
        .withHeader("Authorization", equalTo("Bearer request-token"))
        .willReturn(okJson(EMPTY_SEARCH_RESPONSE)));
      mockServer.stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=AXJMFm6ERa2AinNL_0fP")
        .withHeader("Authorization", equalTo("Bearer request-token"))
        .willReturn(okJson(MINIMAL_SHOW_RESPONSE)));
      mockServer.stubFor(post(HotspotsApi.CHANGE_STATUS_PATH)
        .withHeader("Authorization", equalTo("Bearer request-token"))
        .willReturn(aResponse().withStatus(200)));

      var server = new SonarQubeMcpServer(environment);
      try (var client = HttpClient.newHttpClient()) {
        server.start();
        server.waitForInitialization();
        var serverUrl = server.getHttpServerUrl();

        var narrowedSearch = callToolOverHttp(client, serverUrl, "security-hotspots", SearchSecurityHotspotsTool.TOOL_NAME,
          Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));
        assertThat(JsonParser.parseString(narrowedSearch)).isEqualTo(JsonParser.parseString(expectedEmptyResultJson(1, 100, 0,
          HotspotTestSupport.DEPRECATION_NOTICE_WITHOUT_ISSUES_JSON, HotspotTestSupport.EMPTY_RESULT_HINT_WITHOUT_ISSUES_JSON)));
        assertThat(narrowedSearch).doesNotContain("search_sonar_issues_in_projects");

        var narrowedShow = callToolOverHttp(client, serverUrl, "security-hotspots", ShowSecurityHotspotTool.TOOL_NAME,
          Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, "AXJMFm6ERa2AinNL_0fP"));
        assertThat(narrowedShow).contains(HotspotTestSupport.DEPRECATION_NOTICE_WITHOUT_ISSUES_JSON)
          .doesNotContain("search_sonar_issues_in_projects");

        var narrowedChange = callToolOverHttp(client, serverUrl, "security-hotspots", ChangeSecurityHotspotStatusTool.TOOL_NAME,
          Map.of(ChangeSecurityHotspotStatusTool.HOTSPOT_KEY_PROPERTY, "AXJMFm6ERa2AinNL_0fP",
            ChangeSecurityHotspotStatusTool.STATUS_PROPERTY, "TO_REVIEW"));
        assertThat(narrowedChange).contains(HotspotTestSupport.DEPRECATION_NOTICE_WITHOUT_ISSUES_JSON)
          .doesNotContain("search_sonar_issues_in_projects");

        var defaultSearch = callToolOverHttp(client, serverUrl, null, SearchSecurityHotspotsTool.TOOL_NAME,
          Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));
        assertThat(JsonParser.parseString(defaultSearch)).isEqualTo(JsonParser.parseString(expectedEmptyResultJson(1, 100, 0,
          HotspotTestSupport.DEPRECATION_NOTICE_JSON, HotspotTestSupport.EMPTY_RESULT_HINT_JSON)));

        var defaultShow = callToolOverHttp(client, serverUrl, null, ShowSecurityHotspotTool.TOOL_NAME,
          Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, "AXJMFm6ERa2AinNL_0fP"));
        assertThat(defaultShow).contains(HotspotTestSupport.DEPRECATION_NOTICE_JSON);

        var defaultChange = callToolOverHttp(client, serverUrl, null, ChangeSecurityHotspotStatusTool.TOOL_NAME,
          Map.of(ChangeSecurityHotspotStatusTool.HOTSPOT_KEY_PROPERTY, "AXJMFm6ERa2AinNL_0fP",
            ChangeSecurityHotspotStatusTool.STATUS_PROPERTY, "TO_REVIEW"));
        assertThat(defaultChange).contains(HotspotTestSupport.DEPRECATION_NOTICE_JSON);

        assertThat(mockServer.countRequestsContaining(SystemApi.STATUS_PATH)).isEqualTo(1);
      } finally {
        server.shutdown();
      }
    }
  }

  private static final String EMPTY_SEARCH_RESPONSE = "{\"paging\":{\"pageIndex\":1,\"pageSize\":100,\"total\":0},\"hotspots\":[],\"components\":[]}";
  private static final String MINIMAL_SHOW_RESPONSE = "{\"key\":\"AXJMFm6ERa2AinNL_0fP\","
    + "\"component\":{\"key\":\"com.example:project:Service.java\",\"qualifier\":\"FIL\",\"name\":\"Service.java\"},"
    + "\"project\":{\"key\":\"com.example:project\",\"qualifier\":\"TRK\",\"name\":\"project\"},"
    + "\"securityCategory\":\"sql-injection\",\"vulnerabilityProbability\":\"HIGH\",\"status\":\"TO_REVIEW\","
    + "\"message\":\"msg\",\"author\":\"jane\",\"creationDate\":\"2023-05-13T17:55:39+0200\",\"updateDate\":\"2023-05-14T10:20:15+0200\","
    + "\"flows\":[],\"comments\":[],\"rule\":{\"key\":\"java:S1313\",\"name\":\"Rule\",\"securityCategory\":\"sql-injection\","
    + "\"vulnerabilityProbability\":\"HIGH\",\"riskDescription\":\"r\",\"vulnerabilityDescription\":\"v\",\"fixRecommendations\":\"f\"},"
    + "\"canChangeStatus\":true}";

  private static void assertEmptySearchDeprecation(SonarQubeMcpServerTestHarness harness, Map<String, String> env, boolean deprecated, boolean issuesEnabled) {
    harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?project=my-project")
      .willReturn(aResponse().withResponseBody(Body.fromJsonBytes(EMPTY_SEARCH_RESPONSE.getBytes(StandardCharsets.UTF_8)))));
    var mcpClient = harness.newClient(env);
    var tools = mcpClient.listTools();
    var tool = tools.stream().filter(t -> t.name().equals(SearchSecurityHotspotsTool.TOOL_NAME)).findFirst().orElseThrow();
    var expectedDeprecation = deprecated
      ? (issuesEnabled ? HotspotDeprecation.WITH_ISSUES : HotspotDeprecation.WITHOUT_ISSUES)
      : HotspotDeprecation.NONE;
    assertThat(tool.description()).isEqualTo(expectedDeprecation.describe("Search for Security Hotspots in a project."));
    if (deprecated && !issuesEnabled) {
      assertThat(tools).filteredOn(t -> t.name().contains("hotspot")).hasSize(3)
        .allSatisfy(t -> assertThat(t.description()).contains(HotspotDeprecation.DEPRECATION_NOTICE_WITHOUT_ISSUES).doesNotContain("search_sonar_issues_in_projects"));
    }
    var result = mcpClient.callTool(SearchSecurityHotspotsTool.TOOL_NAME, Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));
    var expectedNotice = deprecated
      ? (issuesEnabled ? HotspotTestSupport.DEPRECATION_NOTICE_JSON : HotspotTestSupport.DEPRECATION_NOTICE_WITHOUT_ISSUES_JSON)
      : null;
    var expectedHint = deprecated
      ? (issuesEnabled ? HotspotTestSupport.EMPTY_RESULT_HINT_JSON : HotspotTestSupport.EMPTY_RESULT_HINT_WITHOUT_ISSUES_JSON)
      : null;
    assertResultEquals(result, expectedEmptyResultJson(1, 100, 0, expectedNotice, expectedHint));
    assertThat(harness.getMockSonarQubeServer().countRequestsContaining(SystemApi.STATUS_PATH)).isEqualTo(1);
  }

  private static String callToolOverHttp(HttpClient client, String serverUrl, @Nullable String toolsetsHeader,
    String toolName, Map<String, Object> arguments) throws Exception {
    var payload = new Gson().toJson(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call",
      "params", Map.of("name", toolName, "arguments", arguments)));
    var builder = HttpRequest.newBuilder(URI.create(serverUrl))
      .header("Authorization", "Bearer request-token")
      .header("Content-Type", "application/json")
      .header("Accept", "application/json, text/event-stream");
    if (toolsetsHeader != null) {
      builder.header("SONARQUBE_TOOLSETS", toolsetsHeader);
    }
    var response = client.send(builder.POST(HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    var result = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonObject("result");
    assertThat(result.get("isError").getAsBoolean()).isFalse();
    return result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
  }

  private static String expectedEmptyResultJson(int pageIndex, int pageSize, @Nullable Integer total,
    @Nullable String deprecationNoticeJson, @Nullable String hintJson) {
    var paging = total == null
      ? "\"pageIndex\":%d,\"pageSize\":%d".formatted(pageIndex, pageSize)
      : "\"pageIndex\":%d,\"pageSize\":%d,\"total\":%d".formatted(pageIndex, pageSize, total);
    var json = new StringBuilder("{\"hotspots\":[],\"paging\":{").append(paging).append("}");
    if (deprecationNoticeJson != null) {
      json.append(",\"deprecationNotice\":").append(deprecationNoticeJson);
    }
    if (hintJson != null) {
      json.append(",\"hint\":").append(hintJson);
    }
    return json.append("}").toString();
  }

  private static void assertFallbackWhenApiIsUnavailable(SonarQubeMcpServerTestHarness harness, String projectParam, int statusCode, Map<String, String> env) {
    harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SEARCH_PATH + "?" + projectParam + "=my-project").willReturn(aResponse().withStatus(statusCode)));
    var result = harness.newClient(env).callTool(SearchSecurityHotspotsTool.TOOL_NAME, Map.of(SearchSecurityHotspotsTool.PROJECT_KEY_PROPERTY, "my-project"));
    assertThat(result).isEqualTo(McpSchema.CallToolResult.builder().isError(true).addTextContent("Security Hotspots are no longer available on this server, use the issue tools").build());
    assertThat(harness.getMockSonarQubeServer().countRequestsContaining(HotspotsApi.SEARCH_PATH)).isEqualTo(1);
  }

  private static String generateHotspot(String hotspotKey) {
    return """
        {
          "key": "%s",
          "component": "com.example:project:src/main/java/com/example/Service.java",
          "project": "com.example:project",
          "securityCategory": "sql-injection",
          "vulnerabilityProbability": "HIGH",
          "status": "TO_REVIEW",
          "line": 42,
          "message": "Make sure using this hardcoded IP address is safe here.",
          "assignee": "john.doe",
          "author": "jane.smith",
          "creationDate": "2023-05-13T17:55:39+0200",
          "updateDate": "2023-05-14T10:20:15+0200",
          "textRange": {
            "startLine": 42,
            "endLine": 42,
            "startOffset": 15,
            "endOffset": 30
          },
          "ruleKey": "java:S1313",
          "flows": []
        }""".formatted(hotspotKey);
  }

  private static String generateReviewedHotspot(String hotspotKey) {
    return """
        {
          "key": "%s",
          "component": "com.example:project:src/main/java/com/example/Service.java",
          "project": "com.example:project",
          "securityCategory": "sql-injection",
          "vulnerabilityProbability": "HIGH",
          "status": "REVIEWED",
          "resolution": "SAFE",
          "line": 42,
          "message": "Make sure using this hardcoded IP address is safe here.",
          "assignee": "john.doe",
          "author": "jane.smith",
          "creationDate": "2023-05-13T17:55:39+0200",
          "updateDate": "2023-05-14T10:20:15+0200",
          "textRange": {
            "startLine": 42,
            "endLine": 42,
            "startOffset": 15,
            "endOffset": 30
          },
          "ruleKey": "java:S1313",
          "flows": []
        }""".formatted(hotspotKey);
  }

}
