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

import jakarta.annotation.Nullable;
import java.util.List;
import java.util.function.Supplier;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiProvider;
import org.sonarsource.sonarqube.mcp.serverapi.hotspots.HotspotsApi;
import org.sonarsource.sonarqube.mcp.serverapi.hotspots.response.SearchResponse;
import org.sonarsource.sonarqube.mcp.tools.BranchPullRequestContext;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;
import org.sonarsource.sonarqube.mcp.tools.ToolParameters;

public class SearchSecurityHotspotsTool extends Tool {

  public static final String TOOL_NAME = "search_security_hotspots";

  public static final String PROJECT_KEY_PROPERTY = ToolParameters.PROJECT_KEY;
  public static final String HOTSPOT_KEYS_PROPERTY = "hotspotKeys";
  public static final String BRANCH_PROPERTY = BranchPullRequestContext.BRANCH_PROPERTY;
  public static final String PULL_REQUEST_PROPERTY = BranchPullRequestContext.PULL_REQUEST_PROPERTY;
  public static final String FILES_PROPERTY = "files";
  public static final String STATUS_PROPERTY = "status";
  public static final String RESOLUTION_PROPERTY = "resolution";
  public static final String SINCE_LEAK_PERIOD_PROPERTY = "sinceLeakPeriod";
  public static final String ONLY_MINE_PROPERTY = "onlyMine";
  public static final String PAGE_INDEX_PROPERTY = ToolParameters.PAGE_INDEX;
  public static final String PAGE_SIZE_PROPERTY = ToolParameters.PAGE_SIZE;

  private static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategory(ToolCategory.SECURITY_HOTSPOTS);
  
  private static final String[] VALID_STATUSES = {"TO_REVIEW", "REVIEWED"};
  private static final String[] VALID_RESOLUTIONS = {"FIXED", "SAFE", "ACKNOWLEDGED"};
  
  private final ServerApiProvider serverApiProvider;
  private final Supplier<HotspotDeprecation> deprecationSupplier;

  public SearchSecurityHotspotsTool(ServerApiProvider serverApiProvider, HotspotDeprecation startupDeprecation,
    Supplier<HotspotDeprecation> deprecationSupplier) {
    super(ToolDefinitionBuilder.builder()
      .setName(TOOL_NAME)
      .setTitle("Search SonarQube Security Hotspots")
      .setDescription(startupDeprecation.describe("Search for Security Hotspots in a project."))
      .addStringProperty(PROJECT_KEY_PROPERTY, "The key of the project or application to search in. Required unless hotspotKeys is provided.")
      .addArrayProperty(HOTSPOT_KEYS_PROPERTY, "string", "Comma-separated list of specific Security Hotspot keys to retrieve. Required unless projectKey is provided.")
      .addBranchAndPullRequestProperties()
      .addArrayProperty(FILES_PROPERTY, "string", "An optional list of file paths to filter Security Hotspots")
      .addEnumProperty(STATUS_PROPERTY, VALID_STATUSES, "Filter by review status")
      .addEnumProperty(RESOLUTION_PROPERTY, VALID_RESOLUTIONS, "Filter by resolution (when status is REVIEWED)")
      .addBooleanProperty(SINCE_LEAK_PERIOD_PROPERTY, "If true, only Security Hotspots created since the leak period (new code period) are returned")
      .addBooleanProperty(ONLY_MINE_PROPERTY, "If true, only Security Hotspots assigned to the current user are returned")
      .addNumberProperty(PAGE_INDEX_PROPERTY, "An optional 1-based page index. Defaults to 1.")
      .addNumberProperty(PAGE_SIZE_PROPERTY, "An optional page size. Must be greater than 0 and less than or equal to 500. Defaults to 100.")
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .build(),
      REGISTRATION_AVAILABILITY);
    this.serverApiProvider = serverApiProvider;
    this.deprecationSupplier = deprecationSupplier;
  }

  @Override
  public Tool.Result execute(Tool.Arguments arguments) {
    var validationError = validateArguments(arguments);
    if (validationError != null) {
      return Tool.Result.failure(validationError);
    }

    var branchPullRequest = BranchPullRequestContext.from(arguments);
    var branchPullRequestError = branchPullRequest.validationError();
    if (branchPullRequestError.isPresent()) {
      return branchPullRequestError.get();
    }

    var searchParams = extractSearchParams(arguments, branchPullRequest);
    var response = serverApiProvider.get().hotspotsApi().search(searchParams);
    var toolResponse = buildStructuredContent(response, deprecationSupplier.get());
    return Tool.Result.success(toolResponse);
  }

  @Nullable
  private static String validateArguments(Tool.Arguments arguments) {
    var projectKey = arguments.getOptionalString(PROJECT_KEY_PROPERTY);
    var hotspotKeys = arguments.getOptionalStringList(HOTSPOT_KEYS_PROPERTY);
    
    boolean hasProjectKey = projectKey != null && !projectKey.isEmpty();
    boolean hasHotspotKeys = hotspotKeys != null && !hotspotKeys.isEmpty();
    
    if (!hasProjectKey && !hasHotspotKeys) {
      return "Either 'projectKey' or 'hotspotKeys' must be provided";
    }
    
    return null;
  }

  private static HotspotsApi.SearchParams extractSearchParams(Tool.Arguments arguments, BranchPullRequestContext.Params branchPullRequest) {
    return new HotspotsApi.SearchParams(
      arguments.getOptionalString(PROJECT_KEY_PROPERTY),
      branchPullRequest.branch(),
      branchPullRequest.pullRequest(),
      arguments.getOptionalStringList(FILES_PROPERTY),
      arguments.getOptionalStringList(HOTSPOT_KEYS_PROPERTY),
      arguments.getOptionalEnumValue(STATUS_PROPERTY, VALID_STATUSES),
      arguments.getOptionalEnumValue(RESOLUTION_PROPERTY, VALID_RESOLUTIONS),
      arguments.getOptionalBoolean(SINCE_LEAK_PERIOD_PROPERTY),
      arguments.getOptionalBoolean(ONLY_MINE_PROPERTY),
      arguments.getOptionalPageIndex(),
      arguments.getOptionalPageSize()
    );
  }

  private static SearchSecurityHotspotsToolResponse buildStructuredContent(SearchResponse response, HotspotDeprecation deprecation) {
    var hotspots = response.hotspots().stream()
      .map(hotspot -> {
        SearchSecurityHotspotsToolResponse.TextRange textRange = null;
        if (hotspot.textRange() != null) {
          textRange = new SearchSecurityHotspotsToolResponse.TextRange(
            hotspot.textRange().startLine(),
            hotspot.textRange().endLine(),
            hotspot.textRange().startOffset(),
            hotspot.textRange().endOffset()
          );
        }
        return new SearchSecurityHotspotsToolResponse.Hotspot(
          hotspot.key(),
          hotspot.component(),
          hotspot.project(),
          hotspot.securityCategory(),
          hotspot.vulnerabilityProbability(),
          hotspot.status(),
          hotspot.resolution(),
          hotspot.line(),
          hotspot.message(),
          hotspot.assignee(),
          hotspot.author(),
          hotspot.creationDate(),
          hotspot.updateDate(),
          textRange,
          hotspot.ruleKey()
        );
      })
      .toList();

    var paging = response.paging();
    var pagingResponse = new SearchSecurityHotspotsToolResponse.Paging(
      paging.pageIndex(),
      paging.pageSize(),
      paging.total()
    );

    var hint = isEmptyResult(hotspots, pagingResponse) ? deprecation.emptyResultHint() : null;
    return new SearchSecurityHotspotsToolResponse(hotspots, pagingResponse, deprecation.notice(), hint);
  }

  private static boolean isEmptyResult(List<SearchSecurityHotspotsToolResponse.Hotspot> hotspots,
    SearchSecurityHotspotsToolResponse.Paging paging) {
    if (!hotspots.isEmpty()) {
      return false;
    }
    if (paging.total() == null) {
      return paging.pageIndex() == null || paging.pageIndex() <= 1;
    }
    return paging.total() == 0;
  }

}
