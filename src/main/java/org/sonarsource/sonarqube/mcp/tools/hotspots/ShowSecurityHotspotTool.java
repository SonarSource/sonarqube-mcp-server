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
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiProvider;
import org.sonarsource.sonarqube.mcp.serverapi.hotspots.response.ShowResponse;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;

public class ShowSecurityHotspotTool extends Tool {

  public static final String TOOL_NAME = "show_security_hotspot";
  public static final String HOTSPOT_KEY_PROPERTY = "hotspotKey";

  private static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategory(ToolCategory.SECURITY_HOTSPOTS);

  private final ServerApiProvider serverApiProvider;
  private final Supplier<HotspotDeprecation> deprecationSupplier;

  public ShowSecurityHotspotTool(ServerApiProvider serverApiProvider, HotspotDeprecation startupDeprecation,
    Supplier<HotspotDeprecation> deprecationSupplier) {
    super(ToolDefinitionBuilder.builder()
      .setName(TOOL_NAME)
      .setTitle("Show SonarQube Security Hotspot Details")
      .setDescription(startupDeprecation.describe(
        "Get detailed information about a specific Security Hotspot, including rule details, code context, flows, and comments."))
      .addRequiredStringProperty(HOTSPOT_KEY_PROPERTY, "The key of the Security Hotspot to retrieve")
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .build(),
      REGISTRATION_AVAILABILITY);
    this.serverApiProvider = serverApiProvider;
    this.deprecationSupplier = deprecationSupplier;
  }

  @Override
  public Tool.Result execute(Tool.Arguments arguments) {
    var hotspotKey = arguments.getStringOrThrow(HOTSPOT_KEY_PROPERTY);
    var response = serverApiProvider.get().hotspotsApi().show(hotspotKey);
    var toolResponse = buildStructuredContent(response, deprecationSupplier.get().notice());
    return Tool.Result.success(toolResponse);
  }

  private static ShowSecurityHotspotToolResponse buildStructuredContent(ShowResponse response, @Nullable String deprecationNotice) {
    ShowSecurityHotspotToolResponse.TextRange textRange = null;
    if (response.textRange() != null) {
      textRange = new ShowSecurityHotspotToolResponse.TextRange(
        response.textRange().startLine(),
        response.textRange().endLine(),
        response.textRange().startOffset(),
        response.textRange().endOffset()
      );
    }

    List<ShowSecurityHotspotToolResponse.Flow> flows = response.flows() != null ? response.flows().stream()
      .map(flow -> {
        var locations = flow.locations().stream()
          .map(loc -> new ShowSecurityHotspotToolResponse.Location(
            loc.component(),
            new ShowSecurityHotspotToolResponse.TextRange(
              loc.textRange().startLine(),
              loc.textRange().endLine(),
              loc.textRange().startOffset(),
              loc.textRange().endOffset()
            ),
            loc.msg()
          ))
          .toList();
        return new ShowSecurityHotspotToolResponse.Flow(locations);
      })
      .toList() : Collections.emptyList();

    List<ShowSecurityHotspotToolResponse.Comment> comments = response.comments() != null ? response.comments().stream()
      .map(comment -> new ShowSecurityHotspotToolResponse.Comment(
        comment.key(),
        comment.login(),
        comment.htmlText(),
        comment.markdown(),
        comment.updatable(),
        comment.createdAt()
      ))
      .toList() : Collections.emptyList();

    var rule = new ShowSecurityHotspotToolResponse.Rule(
      response.rule().key(),
      response.rule().name(),
      response.rule().securityCategory(),
      response.rule().vulnerabilityProbability(),
      response.rule().riskDescription(),
      response.rule().vulnerabilityDescription(),
      response.rule().fixRecommendations()
    );

    return new ShowSecurityHotspotToolResponse(
      response.key(),
      response.component().key(),
      response.project().key(),
      response.securityCategory() != null ? response.securityCategory() : response.rule().securityCategory(),
      response.vulnerabilityProbability() != null ? response.vulnerabilityProbability() : response.rule().vulnerabilityProbability(),
      response.status(),
      response.resolution(),
      response.line(),
      response.message(),
      response.assignee(),
      response.author(),
      response.creationDate(),
      response.updateDate(),
      textRange,
      flows,
      comments,
      rule,
      response.canChangeStatus(),
      deprecationNotice
    );
  }

}
