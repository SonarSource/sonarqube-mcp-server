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
package org.sonarsource.sonarqube.mcp.tools;

import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jakarta.annotation.Nullable;

public class ToolDefinitionBuilder {

  private static final String DESCRIPTION_KEY_NAME = "description";
  private static final String TYPE_PROPERTY_NAME = "type";
  private static final String ITEMS_PROPERTY_NAME = "items";
  private static final String PROPERTIES_PROPERTY_NAME = "properties";
  private static final String REQUIRED_PROPERTY_NAME = "required";

  private static final String ARRAY_TYPE = "array";
  private static final String BOOLEAN_TYPE = "boolean";
  private static final String INTEGER_TYPE = "integer";
  private static final String NUMBER_TYPE = "number";
  private static final String OBJECT_TYPE = "object";
  private static final String STRING_TYPE = "string";
  private static final String PROJECT_KEY_PROPERTY_DESCRIPTION =
    "The SonarQube project key (e.g. my_project). Use search_my_sonarqube_projects when the key is unknown.";
  private static final String OPTIONAL_PROJECT_KEY_WITH_DEFAULT_DESCRIPTION =
    "Optional SonarQube project key (e.g. my_project). Defaults to the configured project when omitted. "
      + "Use search_my_sonarqube_projects when the key is unknown.";
  private static final String OPTIONAL_PROJECT_KEY_WITHOUT_DEFAULT_DESCRIPTION =
    "Optional SonarQube project key (e.g. my_project). Uses organization default quality profiles when omitted. "
      + "Use search_my_sonarqube_projects when the key is unknown.";

  private final Map<String, Object> properties;
  private final List<String> requiredProperties;
  private String name;
  private String title;
  private String description;
  @Nullable
  private Effect effect;

  private enum Effect {
    READ_ONLY, ADDITIVE_WRITE, DESTRUCTIVE_WRITE
  }

  public ToolDefinitionBuilder() {
    this.properties = new HashMap<>();
    this.requiredProperties = new ArrayList<>();
  }

  public static ToolDefinitionBuilder builder() {
    return new ToolDefinitionBuilder();
  }

  public static ToolDefinitionBuilder cloudBuilder() {
    return builder().addStringProperty(ToolParameters.ORGANIZATION,
      "Organization key. Use only when SONARQUBE_ORG is unset; call list_organizations if ambiguous.");
  }

  public static McpSchema.Tool withoutOrganization(McpSchema.Tool definition) {
    if (!(definition.inputSchema().get(PROPERTIES_PROPERTY_NAME) instanceof Map<?, ?> properties) || !properties.containsKey(ToolParameters.ORGANIZATION)) {
      return definition;
    }
    var inputSchema = new LinkedHashMap<>(definition.inputSchema());
    var remainingProperties = new LinkedHashMap<>(properties);
    remainingProperties.remove(ToolParameters.ORGANIZATION);
    inputSchema.put(PROPERTIES_PROPERTY_NAME, remainingProperties);
    if (inputSchema.get(REQUIRED_PROPERTY_NAME) instanceof List<?> required) {
      inputSchema.put(REQUIRED_PROPERTY_NAME, required.stream().filter(property -> !ToolParameters.ORGANIZATION.equals(property)).toList());
    }
    return new McpSchema.Tool(definition.name(), definition.title(), definition.description(), inputSchema,
      definition.outputSchema(), definition.annotations(), definition.meta(), definition.icons());
  }

  public ToolDefinitionBuilder setName(String name) {
    this.name = name;
    return this;
  }

  public ToolDefinitionBuilder setTitle(String title) {
    this.title = title;
    return this;
  }

  public ToolDefinitionBuilder setDescription(String description) {
    this.description = description;
    return this;
  }

  public ToolDefinitionBuilder addStringProperty(String propertyName, String description) {
    var content = Map.of(TYPE_PROPERTY_NAME, STRING_TYPE, DESCRIPTION_KEY_NAME, description);
    properties.put(propertyName, content);
    return this;
  }

  public ToolDefinitionBuilder addNullableStringProperty(String propertyName, String description) {
    properties.put(propertyName, Map.of(TYPE_PROPERTY_NAME, List.of(STRING_TYPE, "null"), DESCRIPTION_KEY_NAME, description));
    return this;
  }

  public ToolDefinitionBuilder addBranchAndPullRequestProperties() {
    return addStringProperty(BranchPullRequestContext.BRANCH_PROPERTY, BranchPullRequestContext.BRANCH_PROPERTY_DESCRIPTION)
      .addStringProperty(BranchPullRequestContext.PULL_REQUEST_PROPERTY, BranchPullRequestContext.PULL_REQUEST_PROPERTY_DESCRIPTION);
  }

  public ToolDefinitionBuilder addRequiredStringProperty(String propertyName, String description) {
    addStringProperty(propertyName, description);
    requiredProperties.add(propertyName);
    return this;
  }

  public ToolDefinitionBuilder addBooleanProperty(String propertyName, String description) {
    var content = Map.of(TYPE_PROPERTY_NAME, BOOLEAN_TYPE, DESCRIPTION_KEY_NAME, description);
    properties.put(propertyName, content);
    return this;
  }

  public ToolDefinitionBuilder addRequiredBooleanProperty(String propertyName, String description) {
    addBooleanProperty(propertyName, description);
    requiredProperties.add(propertyName);
    return this;
  }

  public ToolDefinitionBuilder addNumberProperty(String propertyName, String description) {
    var content = Map.of(TYPE_PROPERTY_NAME, NUMBER_TYPE, DESCRIPTION_KEY_NAME, description);
    properties.put(propertyName, content);
    return this;
  }

  public ToolDefinitionBuilder addIntegerProperty(String propertyName, String description, @Nullable Integer minimum, @Nullable Integer maximum) {
    var content = new HashMap<String, Object>();
    content.put(TYPE_PROPERTY_NAME, INTEGER_TYPE);
    content.put(DESCRIPTION_KEY_NAME, description);
    if (minimum != null) {
      content.put("minimum", minimum);
    }
    if (maximum != null) {
      content.put("maximum", maximum);
    }
    properties.put(propertyName, Map.copyOf(content));
    return this;
  }

  public ToolDefinitionBuilder addArrayProperty(String propertyName, String itemsType, String description) {
    var content = Map.of(TYPE_PROPERTY_NAME, ARRAY_TYPE, DESCRIPTION_KEY_NAME, description, ITEMS_PROPERTY_NAME, Map.of(TYPE_PROPERTY_NAME, itemsType));
    properties.put(propertyName, content);
    return this;
  }

  public ToolDefinitionBuilder addEnumProperty(String propertyName, String[] items, String description) {
    var content = new HashMap<String, Object>();
    content.put(TYPE_PROPERTY_NAME, STRING_TYPE);
    content.put(DESCRIPTION_KEY_NAME, description);
    content.put("enum", List.of(items));
    properties.put(propertyName, content);
    return this;
  }

  public ToolDefinitionBuilder addEnumArrayProperty(String propertyName, String[] items, String description) {
    var content = new HashMap<String, Object>();
    content.put(TYPE_PROPERTY_NAME, ARRAY_TYPE);
    content.put(DESCRIPTION_KEY_NAME, description);
    content.put(ITEMS_PROPERTY_NAME, Map.of(TYPE_PROPERTY_NAME, STRING_TYPE, "enum", List.of(items)));
    properties.put(propertyName, content);
    return this;
  }

  public ToolDefinitionBuilder addRequiredEnumProperty(String propertyName, String[] items, String description) {
    addEnumProperty(propertyName, items, description);
    requiredProperties.add(propertyName);
    return this;
  }

  /**
   * Adds a project key property only when no default project key is configured.
   * When {@code configuredProjectKey} is non-null, the property is omitted from the schema
   * entirely — the configured default is used automatically at runtime.
   * When {@code null}, the property is added as a required parameter.
   */
  public ToolDefinitionBuilder addProjectKeyProperty(String propertyName, @Nullable String configuredProjectKey) {
    if (configuredProjectKey != null) {
      return this;
    }
    return addRequiredStringProperty(propertyName, PROJECT_KEY_PROPERTY_DESCRIPTION);
  }

  /**
   * Adds an optional project key property, always exposed in the schema.
   * When omitted at call time, a configured default may be applied at runtime; otherwise analysis
   * may proceed without a project-specific quality profile.
   */
  public ToolDefinitionBuilder addOptionalProjectKeyProperty(String propertyName, @Nullable String configuredProjectKey) {
    var projectKeyDescription = configuredProjectKey != null
      ? OPTIONAL_PROJECT_KEY_WITH_DEFAULT_DESCRIPTION
      : OPTIONAL_PROJECT_KEY_WITHOUT_DEFAULT_DESCRIPTION;
    return addStringProperty(propertyName, projectKeyDescription);
  }

  /**
   * Marks this tool as read-only, indicating it only reads data and doesn't modify any state.
   */
  public ToolDefinitionBuilder setReadOnlyHint() {
    return setEffect(Effect.READ_ONLY);
  }

  public ToolDefinitionBuilder setAdditiveWrite() {
    return setEffect(Effect.ADDITIVE_WRITE);
  }

  /**
   * Marks this tool as capable of removing or replacing existing data.
   */
  public ToolDefinitionBuilder setDestructiveHint() {
    return setEffect(Effect.DESTRUCTIVE_WRITE);
  }

  private ToolDefinitionBuilder setEffect(Effect effect) {
    if (this.effect != null) {
      throw new IllegalStateException("Tool effect already set to " + this.effect);
    }
    this.effect = effect;
    return this;
  }

  public McpSchema.Tool build() {
    if (name == null || description == null) {
      throw new IllegalStateException("Name and description must be set before building the tool.");
    }

    if (!properties.keySet().containsAll(requiredProperties)) {
      throw new IllegalStateException("Cannot set a required property that does not exist.");
    }

    if (effect == null) {
      throw new IllegalStateException("Missing effect for tool " + name);
    }

    var inputSchema = new HashMap<String, Object>();
    inputSchema.put(TYPE_PROPERTY_NAME, OBJECT_TYPE);
    inputSchema.put(PROPERTIES_PROPERTY_NAME, properties);
    inputSchema.put(REQUIRED_PROPERTY_NAME, List.copyOf(requiredProperties));
    inputSchema.put("additionalProperties", false);

    var toolAnnotations = new McpSchema.ToolAnnotations(
      null,
      effect == Effect.READ_ONLY,
      effect == Effect.DESTRUCTIVE_WRITE,
      false,
      true,
      null);

    return McpSchema.Tool.builder(name, inputSchema)
      .title(title)
      .description(description)
      .annotations(toolAnnotations)
      .build();
  }
}
