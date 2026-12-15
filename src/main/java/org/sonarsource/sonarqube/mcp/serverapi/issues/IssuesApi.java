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
package org.sonarsource.sonarqube.mcp.serverapi.issues;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import jakarta.annotation.Nullable;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiHelper;
import org.sonarsource.sonarqube.mcp.serverapi.UrlBuilder;
import org.sonarsource.sonarqube.mcp.serverapi.issues.response.SearchResponse;
import org.sonarsource.sonarqube.mcp.serverapi.issues.response.TransitionResponse;

import static org.sonarsource.sonarlint.core.http.HttpClient.FORM_URL_ENCODED_CONTENT_TYPE;
import static org.sonarsource.sonarlint.core.serverapi.UrlUtils.urlEncode;

public class IssuesApi {

  public static final String SEARCH_PATH = "/api/issues/search";
  public static final String DO_TRANSITION_PATH = "/api/issues/do_transition";
  public static final String ADD_COMMENT_PATH = "/api/issues/add_comment";

  private final ServerApiHelper helper;

  public IssuesApi(ServerApiHelper helper) {
    this.helper = helper;
  }

  public record SearchParams(
    @Nullable List<String> projects,
    @Nullable String branch,
    @Nullable List<String> files,
    @Nullable String pullRequest,
    @Nullable List<String> severities,
    @Nullable List<String> impactSoftwareQualities,
    @Nullable List<String> issueStatuses,
    @Nullable List<String> tags,
    @Nullable Boolean inNewCodePeriod,
    @Nullable List<String> issueKeys,
    @Nullable Integer page,
    @Nullable Integer pageSize,
    boolean includeTransitions
  ) {}

  public SearchResponse search(SearchParams params) {
    try (var response = helper.get(buildIssueSearchPath(params))) {
      var responseStr = response.bodyAsString();
      return new Gson().fromJson(responseStr, SearchResponse.class);
    }
  }

  @Nullable
  public TransitionResponse.Issue doTransition(String issueKey, Transition transition, @Nullable String deferralDate) {
    var body = "issue=" + urlEncode(issueKey) + "&transition=" + urlEncode(transition.getStatus());
    if (deferralDate != null) {
      body += "&deferralDate=" + urlEncode(deferralDate);
    }
    try (var response = helper.post(DO_TRANSITION_PATH, FORM_URL_ENCODED_CONTENT_TYPE, body)) {
      var responseBody = response.bodyAsString();
      var result = new Gson().fromJson(responseBody, TransitionResponse.class);
      return result == null ? null : result.issue();
    }
  }

  public void addComment(String issueKey, String text) {
    var body = "issue=" + urlEncode(issueKey) + "&text=" + urlEncode(text);
    try (var ignored = helper.post(ADD_COMMENT_PATH, FORM_URL_ENCODED_CONTENT_TYPE, body)) {
      // Response is closed automatically
    }
  }

  @Nullable
  private static List<String> mergedComponents(@Nullable List<String> projects, @Nullable List<String> files) {
    if (projects == null && files == null) {
      return null;
    }
    var merged = new ArrayList<String>();
    if (projects != null) {
      merged.addAll(projects);
    }
    if (files != null) {
      merged.addAll(files);
    }
    return merged;
  }

  private String buildIssueSearchPath(SearchParams params) {
    var componentsParamName = helper.isSonarQubeCloud() ? "componentKeys" : "components";
    var newCodePeriodParamName = helper.isSonarQubeCloud() ? "sinceLeakPeriod" : "inNewCodePeriod";
    var builder = new UrlBuilder(SEARCH_PATH)
      .addParam("additionalFields", params.includeTransitions() ? "transitions" : null)
      .addParam(componentsParamName, mergedComponents(params.projects(), params.files()))
      .addParam("branch", params.branch())
      .addParam("pullRequest", params.pullRequest())
      .addParam("impactSeverities", params.severities())
      .addParam("impactSoftwareQualities", params.impactSoftwareQualities())
      .addParam("issueStatuses", params.issueStatuses())
      .addParam("tags", params.tags())
      .addParam(newCodePeriodParamName, params.inNewCodePeriod())
      .addParam("issues", params.issueKeys())
      .addParam("p", params.page())
      .addParam("ps", params.pageSize())
      .addParam("organization", helper.getOrganization());
    return builder.build();
  }

}
