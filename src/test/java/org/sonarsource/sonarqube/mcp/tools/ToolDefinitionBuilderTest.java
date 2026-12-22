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

import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;

class ToolDefinitionBuilderTest {

  @Test
  void it_should_reject_repeated_effects() {
    var builder = ToolDefinitionBuilder.builder().setEffect(ToolDefinitionBuilder.Effect.READ_ONLY);
    assertThatIllegalStateException().isThrownBy(() -> builder.setEffect(ToolDefinitionBuilder.Effect.DESTRUCTIVE_WRITE)).withMessageContaining("already set");
    assertThatIllegalStateException().isThrownBy(() -> builder.setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)).withMessageContaining("already set");
  }

  @Test
  void it_should_mark_additive_writes_as_non_destructive() {
    var annotations = ToolDefinitionBuilder.builder().setName("standard_tool").setDescription("Standard tool").build().annotations();

    assertThat(annotations.readOnlyHint()).isFalse();
    assertThat(annotations.destructiveHint()).isFalse();
    assertThat(annotations.openWorldHint()).isTrue();
  }

  @Test
  void it_should_preserve_destructive_annotation_without_organization() {
    var definition = ToolDefinitionBuilder.cloudBuilder().setName("destructive_tool").setDescription("Destructive tool")
      .setEffect(ToolDefinitionBuilder.Effect.DESTRUCTIVE_WRITE).build();

    var fixed = ToolDefinitionBuilder.withoutOrganization(definition);

    assertThat(fixed.annotations()).isEqualTo(definition.annotations());
    assertThat(fixed.annotations().destructiveHint()).isTrue();
    assertThat(fixed.annotations().readOnlyHint()).isFalse();
  }

  @Test
  void it_should_exclude_organization_from_standard_tool_schemas() {
    var definition = ToolDefinitionBuilder.builder()
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .setName("standard_tool")
      .setDescription("Standard tool")
      .addRequiredStringProperty(ToolParameters.PROJECT_KEY, "Project key")
      .build();

    assertThat(definition.inputSchema().get("properties")).asInstanceOf(MAP)
      .containsKey(ToolParameters.PROJECT_KEY)
      .doesNotContainKey(ToolParameters.ORGANIZATION);
    assertThat(definition.inputSchema().get("required")).asInstanceOf(LIST).containsExactly(ToolParameters.PROJECT_KEY);
  }

  @Test
  void it_should_include_optional_organization_in_cloud_tool_schemas() {
    var definition = ToolDefinitionBuilder.cloudBuilder()
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .setName("cloud_tool")
      .setDescription("Cloud tool")
      .addRequiredStringProperty(ToolParameters.PROJECT_KEY, "Project key")
      .build();

    assertThat(definition.inputSchema().get("properties")).asInstanceOf(MAP)
      .containsKey(ToolParameters.PROJECT_KEY)
      .containsEntry(ToolParameters.ORGANIZATION, Map.of(
        "type", "string",
        "description", "Organization key. Use only when SONARQUBE_ORG is unset; call list_organizations if ambiguous."));
    assertThat(definition.inputSchema().get("required")).asInstanceOf(LIST).containsExactly(ToolParameters.PROJECT_KEY);
  }

  @Test
  void it_should_remove_organization_without_mutating_the_original_definition() {
    var definition = ToolDefinitionBuilder.cloudBuilder()
      .setName("cloud_tool")
      .setTitle("Cloud tool")
      .setDescription("Cloud tool description")
      .addRequiredStringProperty(ToolParameters.PROJECT_KEY, "Project key")
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .build();

    var fixed = ToolDefinitionBuilder.withoutOrganization(definition);

    assertThat(fixed).usingRecursiveComparison().ignoringFields("inputSchema").isEqualTo(definition);
    assertThat(fixed.inputSchema().get("properties")).asInstanceOf(MAP)
      .containsKey(ToolParameters.PROJECT_KEY).doesNotContainKey(ToolParameters.ORGANIZATION);
    assertThat(fixed.inputSchema().get("required")).asInstanceOf(LIST).containsExactly(ToolParameters.PROJECT_KEY);
    assertThat(fixed.inputSchema()).containsEntry("additionalProperties", false);
    assertThat(definition.inputSchema().get("properties")).asInstanceOf(MAP).containsKey(ToolParameters.ORGANIZATION);
    assertThat(ToolDefinitionBuilder.withoutOrganization(fixed)).isSameAs(fixed);
  }

  @Test
  void it_should_advertise_integer_bounds_when_provided() {
    var definition = ToolDefinitionBuilder.builder()
      .setEffect(ToolDefinitionBuilder.Effect.READ_ONLY)
      .setName("bounded_tool")
      .setDescription("Bounded tool")
      .addIntegerProperty("depth", "Levels", 1, 64)
      .addIntegerProperty("pageIndex", "Page", 1, null)
      .build();

    assertThat(definition.inputSchema().get("properties")).asInstanceOf(MAP)
      .containsEntry("depth", Map.of("type", "integer", "description", "Levels", "minimum", 1, "maximum", 64))
      .containsEntry("pageIndex", Map.of("type", "integer", "description", "Page", "minimum", 1));
  }
}
