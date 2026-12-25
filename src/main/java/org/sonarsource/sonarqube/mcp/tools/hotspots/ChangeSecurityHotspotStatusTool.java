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

import java.util.function.Supplier;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiProvider;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;

public class ChangeSecurityHotspotStatusTool extends Tool {

  public static final String TOOL_NAME = "change_security_hotspot_status";
  public static final String HOTSPOT_KEY_PROPERTY = "hotspotKey";
  public static final String STATUS_PROPERTY = "status";
  public static final String RESOLUTION_PROPERTY = "resolution";
  public static final String COMMENT_PROPERTY = "comment";

  private static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategory(ToolCategory.SECURITY_HOTSPOTS);
  
  private static final String[] VALID_STATUSES = {"TO_REVIEW", "REVIEWED"};
  private static final String[] VALID_RESOLUTIONS = {"FIXED", "SAFE", "ACKNOWLEDGED"};

  private final ServerApiProvider serverApiProvider;
  private final Supplier<HotspotDeprecation> deprecationSupplier;

  public ChangeSecurityHotspotStatusTool(ServerApiProvider serverApiProvider, HotspotDeprecation startupDeprecation,
    Supplier<HotspotDeprecation> deprecationSupplier) {
    super(ToolDefinitionBuilder.builder()
      .setName(TOOL_NAME)
      .setTitle("Change SonarQube Security Hotspot Status")
      .setEffect(ToolDefinitionBuilder.Effect.DESTRUCTIVE_WRITE)
      .setDescription(startupDeprecation.describe("""
        Change the status of a Security Hotspot to review it. When marking as REVIEWED, you must specify a resolution.
        - TO_REVIEW: Mark the Security Hotspot as needing review
        - REVIEWED: Mark the Security Hotspot as reviewed with one of these resolutions:
          * FIXED: A fix has been implemented
          * SAFE: Reviewed and determined to be safe
          * ACKNOWLEDGED: Acknowledged as a risk but accepted
        You can optionally add a comment to explain your review decision."""))
      .addRequiredStringProperty(HOTSPOT_KEY_PROPERTY, "The key of the Security Hotspot to update")
      .addRequiredEnumProperty(STATUS_PROPERTY, VALID_STATUSES, "The new status of the Security Hotspot")
      .addEnumProperty(RESOLUTION_PROPERTY, VALID_RESOLUTIONS, "The resolution when status is REVIEWED. Required if status is REVIEWED")
      .addStringProperty(COMMENT_PROPERTY, "An optional comment explaining the review decision")
      .build(),
      REGISTRATION_AVAILABILITY);
    this.serverApiProvider = serverApiProvider;
    this.deprecationSupplier = deprecationSupplier;
  }

  @Override
  public Tool.Result execute(Tool.Arguments arguments) {
    var hotspotKey = arguments.getStringOrThrow(HOTSPOT_KEY_PROPERTY);
    var status = arguments.getEnumOrThrow(STATUS_PROPERTY, VALID_STATUSES);
    var comment = arguments.getOptionalString(COMMENT_PROPERTY);
    
    var resolution = arguments.getOptionalEnumValue(RESOLUTION_PROPERTY, VALID_RESOLUTIONS);

    // Validate that resolution is provided when status is REVIEWED
    if ("REVIEWED".equals(status) && (resolution == null || resolution.isEmpty())) {
      return Tool.Result.failure("Resolution is required when status is REVIEWED. Valid resolutions: " + String.join(", ", VALID_RESOLUTIONS));
    }

    // Validate that resolution is not provided when status is TO_REVIEW
    if ("TO_REVIEW".equals(status) && resolution != null && !resolution.isEmpty()) {
      return Tool.Result.failure("Resolution should not be provided when status is TO_REVIEW");
    }

    serverApiProvider.get().hotspotsApi().changeStatus(hotspotKey, status, resolution, comment);

    var message = "The Security Hotspot status was successfully changed.";
    var response = new ChangeSecurityHotspotStatusToolResponse(true, message, hotspotKey, status, resolution, deprecationSupplier.get().notice());
    return Tool.Result.success(response);
  }

}
