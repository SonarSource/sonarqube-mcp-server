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
package org.sonarsource.sonarqube.mcp.tools.rules;

import java.util.List;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiProvider;
import org.sonarsource.sonarqube.mcp.serverapi.rules.response.ShowResponse;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;
import org.sonarsource.sonarqube.mcp.tools.ToolParameters;

public class ShowRuleTool extends Tool {

  public static final String TOOL_NAME = "show_rule";
  public static final String KEY_PROPERTY = "key";

  private static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategory(ToolCategory.RULES);

  private final ServerApiProvider serverApiProvider;

  public ShowRuleTool(ServerApiProvider serverApiProvider, boolean isSonarQubeCloud) {
    super((isSonarQubeCloud ? ToolDefinitionBuilder.cloudBuilder() : ToolDefinitionBuilder.builder())
      .setName(TOOL_NAME)
      .setTitle("Show SonarQube Rule Details")
      .setDescription("Shows detailed information about a SonarQube rule.")
      .addRequiredStringProperty(KEY_PROPERTY, "The rule key (e.g. javascript:EmptyBlock)")
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .build(),
      REGISTRATION_AVAILABILITY);
    this.serverApiProvider = serverApiProvider;
  }

  @Override
  public Tool.Result execute(Tool.Arguments arguments) {
    var serverApi = serverApiProvider.get(arguments.getOptionalString(ToolParameters.ORGANIZATION));
    serverApi.requireOrganization();
    var ruleKey = arguments.getStringOrThrow(KEY_PROPERTY);
    var response = serverApi.rulesApi().showRule(ruleKey);
    var toolResponse = buildStructuredContent(response.rule());
    return Tool.Result.success(toolResponse);
  }

  private static ShowRuleToolResponse buildStructuredContent(ShowResponse.Rule rule) {
    var impacts = (rule.impacts() != null && !rule.impacts().isEmpty())
      ? rule.impacts().stream()
          .map(i -> new ShowRuleToolResponse.Impact(i.softwareQuality(), i.severity()))
          .toList()
      : List.<ShowRuleToolResponse.Impact>of();
    
    var sections = (rule.descriptionSections() != null && !rule.descriptionSections().isEmpty())
      ? rule.descriptionSections().stream()
          .map(s -> new ShowRuleToolResponse.DescriptionSection(s.content()))
          .toList()
      : List.<ShowRuleToolResponse.DescriptionSection>of();
    
    return new ShowRuleToolResponse(
      rule.key(), rule.name(), rule.severity(), rule.type(),
      rule.lang(), rule.langName(), rule.htmlDesc(),
      impacts, sections
    );
  }

}
