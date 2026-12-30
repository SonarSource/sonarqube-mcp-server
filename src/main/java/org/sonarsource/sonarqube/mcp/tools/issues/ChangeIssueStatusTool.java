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
import jakarta.annotation.Nullable;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiProvider;
import org.sonarsource.sonarqube.mcp.serverapi.exception.ForbiddenException;
import org.sonarsource.sonarqube.mcp.serverapi.issues.Transition;
import org.sonarsource.sonarqube.mcp.serverapi.issues.response.TransitionResponse;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;

public class ChangeIssueStatusTool extends Tool {

  public static final String TOOL_NAME = "change_sonar_issue_status";
  public static final String KEY_PROPERTY = "key";
  public static final String STATUS_PROPERTY = "status";
  public static final String COMMENT_PROPERTY = "comment";
  public static final String DEFERRAL_DATE_PROPERTY = "deferralDate";

  private static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategory(ToolCategory.ISSUES);

  private static final String[] SERVER_STATUSES = {"accept", "falsepositive", "reopen"};
  private static final String[] CLOUD_STATUSES = {"accept", "falsepositive", "reopen", "defer"};

  private final ServerApiProvider serverApiProvider;
  private final String[] validStatuses;

  public ChangeIssueStatusTool(ServerApiProvider serverApiProvider, boolean isSonarQubeCloud) {
    super(buildToolDefinition(isSonarQubeCloud), REGISTRATION_AVAILABILITY);
    this.serverApiProvider = serverApiProvider;
    this.validStatuses = isSonarQubeCloud ? CLOUD_STATUSES : SERVER_STATUSES;
  }

  private static McpSchema.Tool buildToolDefinition(boolean cloud) {
    var builder = ToolDefinitionBuilder.builder()
      .setName(TOOL_NAME)
      .setTitle("Change SonarQube Issue Status")
      .setEffect(ToolDefinitionBuilder.Effect.DESTRUCTIVE_WRITE)
      .setDescription((cloud
        ? "Accept, mark false positive, reopen, or defer an issue until a date.\n"
        : "Accept, mark false positive, or reopen an issue.\n") + """
        An example request could be: I would like to accept the issue having the key "AX-HMISMFixnZED"
        You can optionally add a comment to explain your triage decision.""")
      .addRequiredStringProperty(KEY_PROPERTY, "The key of the issue which status should be changed")
      .addRequiredEnumProperty(STATUS_PROPERTY, cloud ? CLOUD_STATUSES : SERVER_STATUSES, "The new status of the issue")
      .addStringProperty(COMMENT_PROPERTY, "An optional comment explaining the status change");
    if (cloud) {
      builder.addStringProperty(DEFERRAL_DATE_PROPERTY, "yyyy-MM-dd. Required only for defer. Must not be after the issue's deferralDeadline when present.");
    }
    return builder.build();
  }

  @Override
  public Tool.Result execute(Tool.Arguments arguments) {
    var key = arguments.getStringOrThrow(KEY_PROPERTY);
    var statusString = arguments.getEnumOrThrow(STATUS_PROPERTY, validStatuses);
    var comment = arguments.getOptionalString(COMMENT_PROPERTY);
    var deferralDate = arguments.getOptionalString(DEFERRAL_DATE_PROPERTY);
    var validationError = validateDeferralDate(statusString, deferralDate);
    if (validationError != null) {
      return Tool.Result.failure(validationError);
    }
    var status = Transition.fromStatus(statusString);
    if (status.isEmpty()) {
      return Tool.Result.failure("Status is unknown: " + statusString);
    }

    var issuesApi = serverApiProvider.get().issuesApi();
    TransitionResponse.Issue applied;
    try {
      applied = issuesApi.doTransition(key, status.get(), deferralDate);
    } catch (ForbiddenException e) {
      // Deferral can be blocked by organization or project settings, so generic token advice may be misleading.
      if (status.get() == Transition.DEFER) {
        return Tool.Result.failure(e.getMessage());
      }
      throw e;
    }

    if (comment != null && !comment.isBlank()) {
      try {
        issuesApi.addComment(key, comment);
      } catch (Exception e) {
        return Tool.Result.failure("The issue status was changed to '" + statusString
          + "', but the comment could not be added: " + e.getMessage());
      }
    }

    var message = "The issue status was successfully changed.";
    var response = new ChangeIssueStatusToolResponse(true, message, key, statusString,
      applied == null ? null : applied.issueStatus(), applied == null ? null : applied.deferralDate());
    return Tool.Result.success(response);
  }

  @Nullable
  private static String validateDeferralDate(String status, @Nullable String date) {
    if (!"defer".equals(status)) {
      return date == null ? null : "deferralDate is only allowed with status=defer";
    }
    if (date == null) {
      return "deferralDate is required with status=defer";
    }
    try {
      if (!date.matches("\\d{4}-\\d{2}-\\d{2}")) {
        return "deferralDate must be a valid date in yyyy-MM-dd format";
      }
      LocalDate.parse(date);
      return null;
    } catch (DateTimeParseException e) {
      return "deferralDate must be a valid date in yyyy-MM-dd format";
    }
  }

}
