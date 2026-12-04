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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class ToolResultTest {

  @ParameterizedTest
  @CsvSource({"a,a,13", "é,é,14", "😀,😀,16", "\\,\\\\,14"})
  void it_should_enforce_the_inclusive_utf8_byte_limit(String value, String jsonValue, int jsonBytes) {
    record Response(String value) {}
    var response = new Response(value);

    var result = Tool.Result.successIfFits(response, jsonBytes);

    assertThat(result).isNotNull();
    assertThat(result.isError()).isFalse();
    assertThat(result.toCallToolResult().content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
      content -> assertThat(content.text()).isEqualTo("{\"value\":\"" + jsonValue + "\"}"));
    assertThat(Tool.Result.successIfFits(response, jsonBytes - 1)).isNull();
  }
}
