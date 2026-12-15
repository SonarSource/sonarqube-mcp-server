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
package org.sonarsource.sonarqube.mcp.tools.issues;

import com.google.gson.Gson;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.sonarsource.sonarqube.mcp.harness.ReceivedRequest;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTest;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTestHarness;
import org.sonarsource.sonarqube.mcp.serverapi.issues.IssuesApi;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpTestClient.assertResultEquals;
import static org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpTestClient.assertToolExecutionError;

class DeferredIssuesToolTests {

  private static final String CHANGE_TOOL = ChangeIssueStatusTool.TOOL_NAME;
  private static final String SEARCH_TOOL = SearchIssuesTool.TOOL_NAME;
  private static final String DATE = "2026-12-20";
  private static final Map<String, String> CLOUD_ENV = Map.of("SONARQUBE_ORG", "org", "SONARQUBE_TOOLSETS", "issues");
  private static final Map<String, Object> DEFER = Map.of("key", "k", "status", "defer", "deferralDate", DATE);

  @SonarQubeMcpServerTest
  void it_should_advertise_deferral_only_on_cloud(SonarQubeMcpServerTestHarness harness) {
    var cloud = harness.newClient(CLOUD_ENV);
    var server = harness.newClient(Map.of("SONARQUBE_TOOLSETS", "issues"));
    for (var toolName : List.of(CHANGE_TOOL, SEARCH_TOOL)) {
      var cloudSchema = new Gson().toJson(cloud.listTools().stream().filter(t -> t.name().equals(toolName)).findFirst().orElseThrow().inputSchema());
      var serverSchema = new Gson().toJson(server.listTools().stream().filter(t -> t.name().equals(toolName)).findFirst().orElseThrow().inputSchema());
      assertThat(cloudSchema).contains(toolName.equals(CHANGE_TOOL) ? "\"defer\"" : "\"DEFERRED\"");
      assertThat(serverSchema).doesNotContain("\"defer\"", "\"DEFERRED\"", "\"deferralDate\"");
    }
    assertToolExecutionError(server.callTool(CHANGE_TOOL, DEFER), "defer");
    assertToolExecutionError(server.callTool(SEARCH_TOOL, Map.of("issueStatuses", List.of("DEFERRED"))), "DEFERRED");
    assertThat(harness.getMockSonarQubeServer().hasReceivedRequestContaining(IssuesApi.DO_TRANSITION_PATH)).isFalse();
    assertThat(harness.getMockSonarQubeServer().hasReceivedRequestContaining(IssuesApi.SEARCH_PATH)).isFalse();
  }

  @SonarQubeMcpServerTest
  void it_should_validate_deferral_dates_before_any_write(SonarQubeMcpServerTestHarness harness) {
    var client = harness.newClient(CLOUD_ENV);
    assertToolExecutionError(client.callTool(CHANGE_TOOL, Map.of("key", "k", "status", "defer")), "deferralDate is required");
    assertToolExecutionError(client.callTool(CHANGE_TOOL, Map.of("key", "k", "status", "defer", "deferralDate", "")), "deferralDate is required");
    for (var date : List.of("2026-02-30", "2026-2-03", "2026-12-20T12:00:00Z", "tomorrow", " 2026-12-20", "+2026-12-20")) {
      assertToolExecutionError(client.callTool(CHANGE_TOOL, Map.of("key", "k", "status", "defer", "deferralDate", date)), "valid date");
    }
    for (var status : List.of("accept", "falsepositive", "reopen")) {
      assertToolExecutionError(client.callTool(CHANGE_TOOL, Map.of("key", "k", "status", status, "deferralDate", DATE)), "only allowed");
    }
    assertThat(harness.getMockSonarQubeServer().hasReceivedRequestContaining(IssuesApi.DO_TRANSITION_PATH)).isFalse();
    assertThat(harness.getMockSonarQubeServer().hasReceivedRequestContaining(IssuesApi.ADD_COMMENT_PATH)).isFalse();
  }

  @SonarQubeMcpServerTest
  void it_should_report_the_applied_status_for_new_and_legacy_deferrals(SonarQubeMcpServerTestHarness harness) {
    var client = harness.newClient(CLOUD_ENV);
    for (var status : List.of("DEFERRED", "ACCEPTED")) {
      harness.getMockSonarQubeServer().stubFor(post(IssuesApi.DO_TRANSITION_PATH).willReturn(okJson("""
        {"issue":{"issueStatus":"%s","deferralDate":"2026-12-20T00:00:00+0100"}}
        """.formatted(status))));
      assertResultEquals(client.callTool(CHANGE_TOOL, DEFER), """
        {"success":true,"message":"The issue status was successfully changed.","issueKey":"k","newStatus":"defer",
         "issueStatus":"%s","deferralDate":"2026-12-20T00:00:00+0100"}
        """.formatted(status));
    }
    assertThat(harness.getMockSonarQubeServer().getReceivedRequests())
      .contains(new ReceivedRequest("Bearer token", "issue=k&transition=defer&deferralDate=" + DATE));
  }

  @SonarQubeMcpServerTest
  void it_should_preserve_backend_refusals_without_adding_comments(SonarQubeMcpServerTestHarness harness) {
    var client = harness.newClient(CLOUD_ENV);
    for (var status : List.of(400, 403)) {
      var message = status == 400 ? "Deferral deadline reached" : "Issue deferral is disabled for this project";
      harness.getMockSonarQubeServer().stubFor(post(IssuesApi.DO_TRANSITION_PATH)
        .willReturn(aResponse().withStatus(status).withBody("{\"errors\":[{\"msg\":\"" + message + "\"}]}")));
      var result = client.callTool(CHANGE_TOOL, Map.of("key", "k", "status", "defer", "deferralDate", DATE, "comment", "Later"));
      assertToolExecutionError(result, message);
      if (status == 403) {
        assertThat(result).isEqualTo(McpSchema.CallToolResult.builder().isError(true)
          .addTextContent("SonarQube answered with " + message).build());
      }
    }
    assertThat(harness.getMockSonarQubeServer().hasReceivedRequestContaining(IssuesApi.ADD_COMMENT_PATH)).isFalse();
  }

  @SonarQubeMcpServerTest
  void it_should_keep_permission_advice_for_other_transitions(SonarQubeMcpServerTestHarness harness) {
    harness.getMockSonarQubeServer().stubFor(post(IssuesApi.DO_TRANSITION_PATH).willReturn(aResponse().withStatus(403)));
    var client = harness.newClient(CLOUD_ENV);
    for (var status : List.of("accept", "falsepositive", "reopen")) {
      assertThat(client.callTool(CHANGE_TOOL, Map.of("key", "k", "status", status)))
        .isEqualTo(McpSchema.CallToolResult.builder().isError(true)
          .addTextContent("An error occurred during the tool execution: SonarQube answered with Forbidden. "
            + "Please verify your token has the required permissions for this operation.").build());
    }
  }

  @SonarQubeMcpServerTest
  void it_should_not_report_an_unreadable_deferral_response_as_success_or_retry(SonarQubeMcpServerTestHarness harness) {
    var client = harness.newClient(CLOUD_ENV);
    var bodies = List.of("[]", "invalid json");
    for (var body : bodies) {
      harness.getMockSonarQubeServer().stubFor(post(IssuesApi.DO_TRANSITION_PATH).willReturn(aResponse().withBody(body)));
      assertToolExecutionError(client.callTool(CHANGE_TOOL, DEFER), "Expected BEGIN_OBJECT");
    }
    assertThat(harness.getMockSonarQubeServer().countRequestsContaining(IssuesApi.DO_TRANSITION_PATH)).isEqualTo(bodies.size());
  }

  @SonarQubeMcpServerTest
  void it_should_report_comment_failure_after_deferring(SonarQubeMcpServerTestHarness harness) {
    harness.getMockSonarQubeServer().stubFor(post(IssuesApi.DO_TRANSITION_PATH)
      .willReturn(okJson("{\"issue\":{\"issueStatus\":\"DEFERRED\",\"deferralDate\":\"" + DATE + "\"}}")));
    harness.getMockSonarQubeServer().stubFor(post(IssuesApi.ADD_COMMENT_PATH).willReturn(aResponse().withStatus(403)));
    var client = harness.newClient(CLOUD_ENV);
    assertToolExecutionError(client.callTool(CHANGE_TOOL, Map.of("key", "k", "status", "defer", "deferralDate", DATE, "comment", "Later")),
      "The issue status was changed to 'defer', but the comment could not be added");
    assertThat(harness.getMockSonarQubeServer().getReceivedBodies("POST", IssuesApi.ADD_COMMENT_PATH)).containsExactly("issue=k&text=Later");
    assertThat(harness.getMockSonarQubeServer().countRequestsContaining(IssuesApi.DO_TRANSITION_PATH)).isEqualTo(1);
  }

  @SonarQubeMcpServerTest
  void it_should_block_deferral_in_read_only_mode(SonarQubeMcpServerTestHarness harness) {
    var client = harness.newClient(Map.of("SONARQUBE_ORG", "org", "SONARQUBE_TOOLSETS", "issues", "SONARQUBE_READ_ONLY", "true"));
    assertThat(client.listTools()).noneMatch(t -> t.name().equals(CHANGE_TOOL));
    assertThatThrownBy(() -> client.callTool(CHANGE_TOOL, DEFER)).isInstanceOf(McpError.class);
    assertThat(harness.getMockSonarQubeServer().hasReceivedRequestContaining(IssuesApi.DO_TRANSITION_PATH)).isFalse();
  }

  @SonarQubeMcpServerTest
  void it_should_request_transitions_only_when_explicitly_enabled_on_cloud_and_server(SonarQubeMcpServerTestHarness harness) {
    var response = "{\"paging\":{\"pageIndex\":1,\"pageSize\":100,\"total\":0},\"issues\":[]}";
    harness.getMockSonarQubeServer().stubFor(get(urlPathEqualTo(IssuesApi.SEARCH_PATH))
      .withQueryParam("additionalFields", absent()).willReturn(okJson(response)));
    for (var environment : List.of(CLOUD_ENV, Map.of("SONARQUBE_TOOLSETS", "issues", "SONARQUBE_VERSION", "2025.1.0.102418"))) {
      var client = harness.newClient(environment);
      var tool = client.listTools().stream().filter(t -> t.name().equals(SEARCH_TOOL)).findFirst().orElseThrow();
      var schema = new Gson().toJsonTree(tool.inputSchema()).getAsJsonObject();
      assertThat(schema.getAsJsonObject("properties").getAsJsonObject("includeTransitions").get("type").getAsString()).isEqualTo("boolean");
      assertThat(schema.has("required") && schema.getAsJsonArray("required").asList().stream()
        .anyMatch(p -> "includeTransitions".equals(p.getAsString()))).isFalse();
      assertResultEquals(client.callTool(SEARCH_TOOL), response);
      assertResultEquals(client.callTool(SEARCH_TOOL, Map.of("includeTransitions", false)), response);
      harness.getMockSonarQubeServer().stubFor(get(urlPathEqualTo(IssuesApi.SEARCH_PATH))
        .withQueryParam("additionalFields", equalTo("transitions")).willReturn(okJson(response)));
      assertResultEquals(client.callTool(SEARCH_TOOL, Map.of("includeTransitions", true)), response);
    }
    assertThat(harness.getMockSonarQubeServer().countRequestsContaining(IssuesApi.SEARCH_PATH)).isEqualTo(6);
  }

  @SonarQubeMcpServerTest
  void it_should_preserve_backend_transition_metadata_without_filtering_by_the_input(SonarQubeMcpServerTestHarness harness) {
    var response = """
      {"paging":{"pageIndex":1,"pageSize":100,"total":1},"issues":[
        {"key":"k","issueStatus":"OPEN","transitions":["defer"],"deferralDeadline":"2026-12-20"}
      ]}
      """;
    harness.getMockSonarQubeServer().stubFor(get(urlPathEqualTo(IssuesApi.SEARCH_PATH))
      .withQueryParam("additionalFields", absent()).willReturn(okJson(response)));
    var client = harness.newClient(CLOUD_ENV);
    assertResultEquals(client.callTool(SEARCH_TOOL), response);
  }

  @SonarQubeMcpServerTest
  void it_should_filter_deferred_issues_and_map_their_status_and_date(SonarQubeMcpServerTestHarness harness) {
    harness.getMockSonarQubeServer().stubFor(get(urlPathEqualTo(IssuesApi.SEARCH_PATH))
      .withQueryParam("additionalFields", absent())
      .withQueryParam("issueStatuses", equalTo("DEFERRED"))
      .withQueryParam("organization", equalTo("org"))
      .willReturn(okJson("""
        {"paging":{"pageIndex":1,"pageSize":100,"total":1},"issues":[
          {"key":"k","status":"RESOLVED","issueStatus":"DEFERRED","deferralDate":"2026-12-20T00:00:00+0100"}
        ]}
        """)));
    var client = harness.newClient(CLOUD_ENV);
    assertResultEquals(client.callTool(SEARCH_TOOL, Map.of("issueStatuses", List.of("DEFERRED"))), """
      {"paging":{"pageIndex":1,"pageSize":100,"total":1},"issues":[
        {"key":"k","status":"RESOLVED","issueStatus":"DEFERRED","deferralDate":"2026-12-20T00:00:00+0100"}
      ]}
      """);
  }

  @SonarQubeMcpServerTest
  void it_should_preserve_available_expired_and_absent_deadlines(SonarQubeMcpServerTestHarness harness) {
    var response = """
      {"paging":{"pageIndex":1,"pageSize":100,"total":4},"issues":[
        {"key":"available","issueStatus":"OPEN","deferralDeadline":"2026-12-20","transitions":["defer"]},
        {"key":"expired","issueStatus":"OPEN","deferralDeadline":"2026-01-01","transitions":[]},
        {"key":"unlimited-or-legacy","issueStatus":"OPEN","transitions":["defer"]},
        {"key":"old-server"}
      ]}
      """;
    harness.getMockSonarQubeServer().stubFor(get(urlPathEqualTo(IssuesApi.SEARCH_PATH))
      .withQueryParam("additionalFields", equalTo("transitions")).willReturn(okJson(response)));
    var client = harness.newClient(CLOUD_ENV);
    assertResultEquals(client.callTool(SEARCH_TOOL, Map.of("includeTransitions", true)), response);
  }

}
