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

import com.google.gson.JsonElement;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class StagingIssueTriageITest {

  @Test
  void should_accept_and_reopen_an_issue(@TempDir Path workspace, @TempDir Path storage) throws IOException, InterruptedException {
    try (var project = SonarCloudStagingProject.createAnalyzed(workspace);
      var client = SonarCloudStagingTestClient.start(storage, "issues", false)) {
      var issueKey = findOpenIssueKey(client, project);

      changeStatusAndVerify(client, project, issueKey, "accept", "ACCEPTED");
      changeStatusAndVerify(client, project, issueKey, "reopen", "OPEN");
    }
  }

  @Test
  void should_defer_and_reopen_an_issue(@TempDir Path workspace, @TempDir Path storage) throws IOException, InterruptedException {
    try (var project = SonarCloudStagingProject.createAnalyzed(workspace);
      var client = SonarCloudStagingTestClient.start(storage, "issues", false)) {
      var issueKey = findOpenIssueKey(client, project);
      Map<String, Object> query = Map.of("projectKeys", List.of(project.projectKey()), "issueKey", List.of(issueKey));
      var transitionsQuery = new HashMap<>(query);
      transitionsQuery.put("includeTransitions", true);
      var issue = client.call("search_sonar_issues_in_projects", transitionsQuery).getAsJsonArray("issues").get(0).getAsJsonObject();
      assumeTrue(issue.has("transitions") && issue.getAsJsonArray("transitions").asList().stream()
        .anyMatch(t -> "defer".equals(t.getAsString())), "Staging organization/settings do not allow deferral of the fixture issue");
      var date = LocalDate.now(ZoneOffset.UTC).plusDays(2);
      if (issue.has("deferralDeadline")) {
        var deadline = LocalDate.parse(issue.get("deferralDeadline").getAsString());
        if (deadline.isBefore(date)) {
          date = deadline;
        }
      }
      assumeTrue(date.isAfter(LocalDate.now(ZoneOffset.UTC)), "Deferral deadline leaves no valid future deferral date");
      var deferralDate = date.toString();
      var result = client.call("change_sonar_issue_status", Map.of("key", issueKey, "status", "defer", "deferralDate", deferralDate));
      assertThat(result.get("issueStatus").getAsString()).isIn("DEFERRED", "ACCEPTED");
      assertThat(result.get("newStatus").getAsString()).isEqualTo("defer");
      assertThat(result.get("deferralDate").getAsString()).startsWith(deferralDate);
      await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
        var deferred = client.call("search_sonar_issues_in_projects", query).getAsJsonArray("issues").get(0).getAsJsonObject();
        assertThat(deferred.get("issueStatus")).isEqualTo(result.get("issueStatus"));
        assertThat(deferred.get("deferralDate").getAsString()).startsWith(deferralDate);
      });

      changeStatusAndVerify(client, project, issueKey, "reopen", "OPEN");
    }
  }

  private static void changeStatusAndVerify(SonarCloudStagingTestClient client, SonarCloudStagingProject project, String issueKey, String action, String status) {
    Map<String, Object> issueQuery = Map.of(
      "projectKeys", List.of(project.projectKey()), "issueKey", List.of(issueKey), "issueStatuses", List.of(status));
    var before = client.call("search_sonar_issues_in_projects", issueQuery);
    assertThat(before.getAsJsonArray("issues")).as("Issue %s in status %s before %s", issueKey, status, action).isEmpty();

    var transition = client.call("change_sonar_issue_status", Map.of("key", issueKey, "status", action));
    assertThat(transition.get("success").getAsBoolean()).isTrue();
    assertThat(transition.get("issueKey").getAsString()).isEqualTo(issueKey);
    assertThat(transition.get("newStatus").getAsString()).isEqualTo(action);

    await().alias("Issue " + issueKey + " reaches status " + status).atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
      var after = client.call("search_sonar_issues_in_projects", issueQuery);
      assertThat(after.getAsJsonArray("issues")).singleElement()
        .satisfies(issue -> assertThat(issue.getAsJsonObject().get("key").getAsString()).isEqualTo(issueKey));
    });
  }

  private static String findOpenIssueKey(SonarCloudStagingTestClient client, SonarCloudStagingProject project) {
    var response = client.call("search_sonar_issues_in_projects", Map.of(
      "files", List.of(project.fileKey()), "issueStatuses", List.of("OPEN")));
    var matchingIssues = response.getAsJsonArray("issues").asList().stream()
      .map(JsonElement::getAsJsonObject)
      .filter(issue -> SonarCloudStagingProject.ISSUE_RULE.equals(issue.get("rule").getAsString()))
      .toList();
    assertThat(matchingIssues).singleElement().satisfies(issue -> {
      assertThat(issue.get("project").getAsString()).isEqualTo(project.projectKey());
      assertThat(issue.get("component").getAsString()).isEqualTo(project.fileKey());
      assertThat(issue.get("key").getAsString()).isNotBlank();
    });
    return matchingIssues.getFirst().get("key").getAsString();
  }

}
