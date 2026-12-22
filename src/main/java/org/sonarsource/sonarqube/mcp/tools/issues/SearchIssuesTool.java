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

import io.modelcontextprotocol.spec.McpSchema;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiProvider;
import org.sonarsource.sonarqube.mcp.serverapi.issues.IssuesApi;
import org.sonarsource.sonarqube.mcp.serverapi.issues.response.SearchResponse;
import org.sonarsource.sonarqube.mcp.tools.BranchPullRequestContext;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;
import org.sonarsource.sonarqube.mcp.tools.ToolParameters;

public class SearchIssuesTool extends Tool {

  public static final String TOOL_NAME = "search_sonar_issues_in_projects";

  public static final String PROJECT_KEYS_PROPERTY = ToolParameters.PROJECT_KEYS;
  public static final String BRANCH_PROPERTY = BranchPullRequestContext.BRANCH_PROPERTY;
  public static final String FILES_PROPERTY = "files";
  public static final String PULL_REQUEST_PROPERTY = BranchPullRequestContext.PULL_REQUEST_PROPERTY;
  public static final String SEVERITIES_PROPERTY = "severities";
  public static final String IMPACT_SOFTWARE_QUALITIES_PROPERTY = "impactSoftwareQualities";
  public static final String ISSUE_STATUSES_PROPERTY = "issueStatuses";
  public static final String TAGS_PROPERTY = "tags";
  public static final String IN_NEW_CODE_PERIOD_PROPERTY = "inNewCodePeriod";
  public static final String ISSUE_KEY_PROPERTY = "issueKey";
  public static final String INCLUDE_TRANSITIONS_PROPERTY = "includeTransitions";
  public static final String PAGE_INDEX_PROPERTY = ToolParameters.PAGE_INDEX;
  public static final String PAGE_SIZE_PROPERTY = ToolParameters.PAGE_SIZE;

  private static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategory(ToolCategory.ISSUES);
  
  private static final String[] VALID_SEVERITIES = {"INFO", "LOW", "MEDIUM", "HIGH", "BLOCKER"};
  private static final String[] VALID_IMPACT_SOFTWARE_QUALITIES = {"MAINTAINABILITY", "RELIABILITY", "SECURITY"};
  private static final String[] SERVER_ISSUE_STATUSES = {"OPEN", "CONFIRMED", "FALSE_POSITIVE", "ACCEPTED", "FIXED", "IN_SANDBOX"};
  private static final String[] CLOUD_ISSUE_STATUSES = {"OPEN", "CONFIRMED", "FALSE_POSITIVE", "ACCEPTED", "FIXED", "DEFERRED"};

  private final ServerApiProvider serverApiProvider;
  private final String[] validIssueStatuses;

  public SearchIssuesTool(ServerApiProvider serverApiProvider, boolean isSonarQubeCloud) {
    super(buildToolDefinition(isSonarQubeCloud),
      REGISTRATION_AVAILABILITY);
    this.serverApiProvider = serverApiProvider;
    this.validIssueStatuses = isSonarQubeCloud ? CLOUD_ISSUE_STATUSES : SERVER_ISSUE_STATUSES;
  }

  private static McpSchema.Tool buildToolDefinition(boolean isSonarQubeCloud) {
    var scope = isSonarQubeCloud ? "my organization's projects" : "my projects";
    var description = "Search for issues (bugs, vulnerabilities, code smells) in " + scope + ". " +
      "Filter by severities=['HIGH','BLOCKER'] for critical issues, impactSoftwareQualities=['SECURITY'] for security, issueStatuses=['OPEN'] to exclude resolved.";
    
    return (isSonarQubeCloud ? ToolDefinitionBuilder.cloudBuilder() : ToolDefinitionBuilder.builder())
      .setName(TOOL_NAME)
      .setTitle("Search SonarQube Issues")
      .setDescription(description)
      .addArrayProperty(PROJECT_KEYS_PROPERTY, "string", "An optional list of SonarQube project keys to look in")
      .addArrayProperty(FILES_PROPERTY, "string", "An optional list of component keys (files, directories, modules) to filter issues")
      .addBranchAndPullRequestProperties()
      .addEnumArrayProperty(SEVERITIES_PROPERTY, VALID_SEVERITIES, "An optional list of severities to filter by")
      .addEnumArrayProperty(IMPACT_SOFTWARE_QUALITIES_PROPERTY, VALID_IMPACT_SOFTWARE_QUALITIES, "An optional list of software qualities to filter by")
      .addEnumArrayProperty(ISSUE_STATUSES_PROPERTY, isSonarQubeCloud ? CLOUD_ISSUE_STATUSES : SERVER_ISSUE_STATUSES, "An optional list of issue statuses to filter by")
      .addArrayProperty(TAGS_PROPERTY, "string", "An optional list of issue tags to filter by. Tags are lowercase, e.g. ['security','convention']")
      .addBooleanProperty(IN_NEW_CODE_PERIOD_PROPERTY, "Only return issues in the new code period. Requires exactly one entry across projectKeys and files")
      .addArrayProperty(ISSUE_KEY_PROPERTY, "string", "An optional list of issue keys to fetch specific issues")
      .addBooleanProperty(INCLUDE_TRANSITIONS_PROPERTY,
        "Set true before deferring to fetch available transitions and the Cloud deferralDeadline. Defaults to false.")
      .addNumberProperty(PAGE_INDEX_PROPERTY, "An optional 1-based page index. Defaults to 1.")
      .addNumberProperty(PAGE_SIZE_PROPERTY, "An optional page size. Must be greater than 0 and less than or equal to 500. Defaults to 100.")
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .build();
  }

  @Override
  public Tool.Result execute(Tool.Arguments arguments) {
    var serverApi = serverApiProvider.get(arguments.getOptionalString(ToolParameters.ORGANIZATION));
    serverApi.requireOrganization();
    var branchPullRequest = BranchPullRequestContext.from(arguments);
    var validationError = branchPullRequest.validationError();
    if (validationError.isPresent()) {
      return validationError.get();
    }

    var inNewCodePeriod = arguments.getOptionalBoolean(IN_NEW_CODE_PERIOD_PROPERTY);
    if (Boolean.TRUE.equals(inNewCodePeriod) && componentCount(arguments) != 1) {
      return Tool.Result.failure("'inNewCodePeriod' requires exactly one project key or file");
    }

    var searchParams = extractSearchParams(arguments, branchPullRequest);
    var response = serverApi.issuesApi().search(searchParams);
    var toolResponse = buildStructuredContent(response);
    return Tool.Result.success(toolResponse);
  }

  private static int componentCount(Tool.Arguments arguments) {
    var projectKeys = arguments.getOptionalStringList(PROJECT_KEYS_PROPERTY);
    var files = arguments.getOptionalStringList(FILES_PROPERTY);
    return (projectKeys != null ? projectKeys.size() : 0) + (files != null ? files.size() : 0);
  }

  private IssuesApi.SearchParams extractSearchParams(Tool.Arguments arguments, BranchPullRequestContext.Params branchPullRequest) {
    return new IssuesApi.SearchParams(
      arguments.getOptionalStringList(PROJECT_KEYS_PROPERTY),
      branchPullRequest.branch(),
      arguments.getOptionalStringList(FILES_PROPERTY),
      branchPullRequest.pullRequest(),
      arguments.getOptionalEnumList(SEVERITIES_PROPERTY, VALID_SEVERITIES),
      arguments.getOptionalEnumList(IMPACT_SOFTWARE_QUALITIES_PROPERTY, VALID_IMPACT_SOFTWARE_QUALITIES),
      arguments.getOptionalEnumList(ISSUE_STATUSES_PROPERTY, validIssueStatuses),
      arguments.getOptionalStringList(TAGS_PROPERTY),
      arguments.getOptionalBoolean(IN_NEW_CODE_PERIOD_PROPERTY),
      arguments.getOptionalStringList(ISSUE_KEY_PROPERTY),
      arguments.getOptionalPageIndex(),
      arguments.getOptionalPageSize(),
      Boolean.TRUE.equals(arguments.getOptionalBoolean(INCLUDE_TRANSITIONS_PROPERTY))
    );
  }

  private static SearchIssuesToolResponse buildStructuredContent(SearchResponse response) {
    var issues = response.issues().stream()
      .map(issue -> {
        SearchIssuesToolResponse.TextRange textRange = null;
        if (issue.textRange() != null) {
          textRange = new SearchIssuesToolResponse.TextRange(
            issue.textRange().startLine(),
            issue.textRange().endLine()
          );
        }
        
        return new SearchIssuesToolResponse.Issue(
          issue.key(),
          issue.rule(),
          issue.project(),
          issue.component(),
          issue.severity(),
          issue.status(),
          issue.message(),
          issue.cleanCodeAttribute(),
          issue.cleanCodeAttributeCategory(),
          issue.author(),
          issue.creationDate(),
          textRange,
          issue.issueStatus(),
          issue.deferralDate(),
          issue.deferralDeadline(),
          issue.transitions()
        );
      })
      .toList();

    var paging = response.paging();
    var pagingResponse = new SearchIssuesToolResponse.Paging(
      paging.pageIndex(),
      paging.pageSize(),
      paging.total()
    );

    return new SearchIssuesToolResponse(issues, pagingResponse);
  }

}
