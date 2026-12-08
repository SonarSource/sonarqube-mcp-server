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

public record ShowSecurityHotspotToolResponse(
  String key,
  String component,
  String project,
  String securityCategory,
  String vulnerabilityProbability,
  String status,
  @Nullable String resolution,
  @Nullable Integer line,
  String message,
  @Nullable String assignee,
  @Nullable String author,
  String creationDate,
  String updateDate,
  @Nullable TextRange textRange,
  List<Flow> flows,
  List<Comment> comments,
  Rule rule,
  boolean canChangeStatus,
  @Nullable String deprecationNotice
) {

  public record TextRange(
    Integer startLine,
    Integer endLine,
    Integer startOffset,
    Integer endOffset
  ) {}

  public record Flow(
    List<Location> locations
  ) {}

  public record Location(
    String component,
    TextRange textRange,
    String msg
  ) {}

  public record Comment(
    String key,
    String login,
    String htmlText,
    String markdown,
    boolean updatable,
    String createdAt
  ) {}

  public record Rule(
    String key,
    String name,
    String securityCategory,
    String vulnerabilityProbability,
    @Nullable String riskDescription,
    @Nullable String vulnerabilityDescription,
    @Nullable String fixRecommendations
  ) {}

}
