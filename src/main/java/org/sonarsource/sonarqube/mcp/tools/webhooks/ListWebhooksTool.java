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
package org.sonarsource.sonarqube.mcp.tools.webhooks;

import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiProvider;
import org.sonarsource.sonarqube.mcp.serverapi.webhooks.response.ListResponse;
import org.sonarsource.sonarqube.mcp.tools.ToolDefinitionBuilder;
import org.sonarsource.sonarqube.mcp.tools.Tool;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;
import org.sonarsource.sonarqube.mcp.tools.ToolAvailability;
import org.sonarsource.sonarqube.mcp.tools.ToolParameters;

public class ListWebhooksTool extends Tool {

  public static final String TOOL_NAME = "list_webhooks";
  public static final String PROJECT_PROPERTY = ToolParameters.PROJECT_KEY;

  private static final ToolAvailability REGISTRATION_AVAILABILITY = ToolAvailability.inCategory(ToolCategory.WEBHOOKS);

  private final ServerApiProvider serverApiProvider;

  public ListWebhooksTool(ServerApiProvider serverApiProvider, boolean isSonarQubeCloud) {
    super(buildToolDefinition(isSonarQubeCloud),
      REGISTRATION_AVAILABILITY);
    this.serverApiProvider = serverApiProvider;
  }

  private static McpSchema.Tool buildToolDefinition(boolean isSonarQubeCloud) {
    var scope = isSonarQubeCloud ? "organization or project" : "instance or project";
    var description = "List all webhooks for the " + scope + ". Requires 'Administer' permission on the specified project, or global 'Administer' permission.";

    return (isSonarQubeCloud ? ToolDefinitionBuilder.cloudBuilder() : ToolDefinitionBuilder.builder())
      .setName(TOOL_NAME)
      .setTitle("List SonarQube Webhooks")
      .setDescription(description)
      .addStringProperty(PROJECT_PROPERTY, "Optional project key to list project-specific webhooks")
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .build();
  }

  @Override
  public Tool.Result execute(Tool.Arguments arguments) {
    var serverApi = serverApiProvider.get(arguments.getOptionalString(ToolParameters.ORGANIZATION));
    serverApi.requireOrganization();
    var project = arguments.getOptionalString(PROJECT_PROPERTY);
    var response = serverApi.webhooksApi().listWebhooks(project);
    var toolResponse = buildStructuredContent(response.webhooks());
    return Tool.Result.success(toolResponse);
  }

  private static ListWebhooksToolResponse buildStructuredContent(List<ListResponse.Webhook> webhooks) {
    var webhooksList = webhooks.stream()
      .map(w -> new ListWebhooksToolResponse.Webhook(w.key(), w.name(), w.url(), w.hasSecret()))
      .toList();

    return new ListWebhooksToolResponse(webhooksList);
  }

}
