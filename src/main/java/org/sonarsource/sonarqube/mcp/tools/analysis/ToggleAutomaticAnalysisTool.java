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
package org.sonarsource.sonarqube.mcp.tools.analysis;

import org.sonarsource.sonarqube.mcp.bridge.SonarQubeIdeBridgeClient;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;

public class ToggleAutomaticAnalysisTool extends Tool {

  public static final String TOOL_NAME = "toggle_automatic_analysis";
  public static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategories(ToolCategory.ANALYSIS, ToolCategory.IDE).stdioOnly().requiresIdeAnalysis();
  public static final String ENABLED_PROPERTY = "enabled";

  private final SonarQubeIdeBridgeClient bridgeClient;

  public ToggleAutomaticAnalysisTool(SonarQubeIdeBridgeClient bridgeClient) {
    super(ToolDefinitionBuilder.builder()
      .setName(TOOL_NAME)
      .setEffect(ToolDefinitionBuilder.Effect.DESTRUCTIVE_WRITE)
      .setTitle("Toggle SonarQube for IDE Automatic Analysis")
      .setDescription("Enable or disable SonarQube for IDE automatic analysis. " +
        "When enabled, SonarQube for IDE will automatically analyze files as they are modified in the working directory. " +
        "When disabled, automatic analysis is turned off.")
      .addBooleanProperty(ENABLED_PROPERTY, "Enable or disable the automatic analysis")
      .build(),
      REGISTRATION_AVAILABILITY);
    this.bridgeClient = bridgeClient;
  }

  @Override
  public Result execute(Arguments arguments) {
    if (!bridgeClient.isAvailable()) {
      return Result.failure("SonarQube for IDE is not available. Please ensure SonarQube for IDE is running.");
    }

    var enabled = arguments.getBooleanOrThrow(ENABLED_PROPERTY);

    var bridgeResponse = bridgeClient.requestToggleAutomaticAnalysis(enabled);
    if (!bridgeResponse.isSuccessful()) {
      var errorMessage = bridgeResponse.errorMessage();
      if (errorMessage == null) {
        errorMessage = "Failed to toggle automatic analysis. Check logs for details.";
      }
      return Result.failure(errorMessage);
    }

    var message = "Successfully toggled automatic analysis to " + enabled + ".";
    var response = new ToggleAutomaticAnalysisToolResponse(true, enabled, message);
    return Result.success(response);
  }

}
