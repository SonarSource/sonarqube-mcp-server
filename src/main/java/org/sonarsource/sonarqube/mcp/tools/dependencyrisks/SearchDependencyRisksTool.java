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
package org.sonarsource.sonarqube.mcp.tools.dependencyrisks;

import jakarta.annotation.Nullable;
import org.sonarsource.sonarqube.mcp.SonarQubeVersionChecker;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiProvider;
import org.sonarsource.sonarqube.mcp.serverapi.features.Feature;
import org.sonarsource.sonarqube.mcp.serverapi.sca.response.DependencyRisksResponse;
import org.sonarsource.sonarqube.mcp.tools.BranchPullRequestContext;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolCapabilities;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;
import org.sonarsource.sonarqube.mcp.tools.ToolParameters;

public class SearchDependencyRisksTool extends Tool {

  public static final String TOOL_NAME = "search_dependency_risks";
  public static final String PROJECT_KEY_PROPERTY = ToolParameters.PROJECT_KEY;
  public static final String BRANCH_PROPERTY = BranchPullRequestContext.BRANCH_PROPERTY;
  public static final String PULL_REQUEST_PROPERTY = BranchPullRequestContext.PULL_REQUEST_PROPERTY;
  public static final String PAGE_INDEX_PROPERTY = ToolParameters.PAGE_INDEX;
  public static final String PAGE_SIZE_PROPERTY = ToolParameters.PAGE_SIZE;

  private static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategory(ToolCategory.DEPENDENCY_RISKS).requires(ToolCapabilities::dependencyRisks);

  private final ServerApiProvider serverApiProvider;
  private final SonarQubeVersionChecker sonarQubeVersionChecker;
  @Nullable
  private final String configuredProjectKey;

  public SearchDependencyRisksTool(ServerApiProvider serverApiProvider, SonarQubeVersionChecker sonarQubeVersionChecker,
    @Nullable String configuredProjectKey, boolean isSonarQubeCloud) {
    super((isSonarQubeCloud ? ToolDefinitionBuilder.cloudBuilder() : ToolDefinitionBuilder.builder())
      .setName(TOOL_NAME)
      .setTitle("Search SonarQube Dependency Risks")
      .setDescription("Search for software composition analysis issues (dependency risks) of a project, " +
        "paired with releases that appear in the analyzed project, application, or portfolio.")
      .addProjectKeyProperty(PROJECT_KEY_PROPERTY, configuredProjectKey)
      .addBranchAndPullRequestProperties()
      .addNumberProperty(PAGE_INDEX_PROPERTY, "An optional page index (1-based). Defaults to 1.")
      .addNumberProperty(PAGE_SIZE_PROPERTY, "An optional page size. Must be greater than 0 and less than or equal to 500. Defaults to 100.")
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .build(),
      REGISTRATION_AVAILABILITY);
    this.serverApiProvider = serverApiProvider;
    this.sonarQubeVersionChecker = sonarQubeVersionChecker;
    this.configuredProjectKey = configuredProjectKey;
  }

  @Override
  public Tool.Result execute(Tool.Arguments arguments) {
    var provider = serverApiProvider.get(arguments.getOptionalString(ToolParameters.ORGANIZATION));
    provider.requireOrganization();
    if (!provider.isSonarQubeCloud() && !sonarQubeVersionChecker.isSonarQubeServerVersionHigherOrEqualsThan("2025.4")) {
      return Tool.Result.failure("Search Dependency Risks tool is not available because it requires SonarQube Server 2025.4 Enterprise or higher.");
    }
    if (provider.isSonarQubeCloud() && !provider.scaApi().isScaEnabled()) {
      return Tool.Result.failure("Search Dependency Risks tool is not available in your SonarQube Cloud organization because Advanced Security is not enabled.");
    }
    if (!provider.isSonarQubeCloud() && !provider.featuresApi().listFeatures().contains(Feature.SCA)) {
      return Tool.Result.failure("Search Dependency Risks tool is not available for SonarQube Server because Advanced Security is not enabled.");
    }
    var projectKey = arguments.getProjectKeyWithFallback(PROJECT_KEY_PROPERTY, configuredProjectKey);
    var branchPullRequest = BranchPullRequestContext.from(arguments);
    var pageIndex = arguments.getOptionalInteger(PAGE_INDEX_PROPERTY);
    var pageSize = arguments.getOptionalInteger(PAGE_SIZE_PROPERTY);

    var validationError = branchPullRequest.validationError();
    if (validationError.isPresent()) {
      return validationError.get();
    }

    var response = provider.scaApi().getDependencyRisks(
      projectKey, branchPullRequest.branch(), branchPullRequest.pullRequest(), pageIndex, pageSize);
    var toolResponse = buildStructuredContent(response);
    return Tool.Result.success(toolResponse);
  }

  private static SearchDependencyRisksToolResponse buildStructuredContent(DependencyRisksResponse response) {
    var issuesReleases = response.issuesReleases().stream()
      .map(ir -> {
        SearchDependencyRisksToolResponse.Release release = null;
        if (ir.release() != null) {
          var r = ir.release();
          release = new SearchDependencyRisksToolResponse.Release(
            r.packageName(), r.version(), r.packageManager(),
            r.newlyIntroduced(), r.directSummary()
          );
        }
        
        SearchDependencyRisksToolResponse.Assignee assignee = null;
        if (ir.assignee() != null) {
          assignee = new SearchDependencyRisksToolResponse.Assignee(ir.assignee().name());
        }
        
        return new SearchDependencyRisksToolResponse.IssueRelease(
          ir.key(), ir.severity(), ir.type(), ir.quality(), ir.status(), ir.createdAt(),
          ir.vulnerabilityId(), ir.cvssScore(), release, assignee
        );
      })
      .toList();

    var page = response.page();
    var paging = new SearchDependencyRisksToolResponse.Paging(page.pageIndex(), page.pageSize(), page.total());

    return new SearchDependencyRisksToolResponse(issuesReleases, paging);
  }

}
