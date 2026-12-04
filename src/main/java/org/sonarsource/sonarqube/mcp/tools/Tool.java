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

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import jakarta.annotation.Nullable;
import org.sonarsource.sonarqube.mcp.tools.exception.MissingRequiredArgumentException;

import static org.sonarsource.sonarqube.mcp.tools.ToolAccessMode.READ;
import static org.sonarsource.sonarqube.mcp.tools.ToolAccessMode.WRITE;

public abstract class Tool {
  private final McpSchema.Tool definition;
  private final ToolAvailability availability;

  protected Tool(McpSchema.Tool definition, ToolCategory... categories) {
    this(definition, ToolAvailability.inCategories(categories));
  }

  protected Tool(McpSchema.Tool definition, ToolAvailability availability) {
    this.definition = new McpSchema.Tool(definition.name(), definition.title(), definition.description(), normalizeSchema(definition.inputSchema()),
      definition.outputSchema(), definition.annotations(), definition.meta(), definition.icons());
    this.availability = availability;
  }

  private static Map<String, Object> normalizeSchema(Map<?, ?> schema) {
    var sorted = new TreeMap<String, Object>();
    schema.forEach((key, value) -> {
      if (!(key instanceof String stringKey)) {
        throw new IllegalArgumentException("Tool input schema keys must be strings");
      }
      sorted.put(stringKey, normalizeSchemaValue(value));
    });
    return sorted;
  }

  @Nullable
  private static Object normalizeSchemaValue(@Nullable Object value) {
    if (value instanceof Map<?, ?> map) {
      return normalizeSchema(map);
    }
    if (value instanceof List<?> list) {
      return list.stream().map(Tool::normalizeSchemaValue).toList();
    }
    return value;
  }

  public McpSchema.Tool definition() {
    return definition;
  }

  public ToolAvailability availability() {
    return availability;
  }

  public Set<ToolCategory> getCategories() {
    return availability.categories();
  }

  /**
   * Returns whether this tool should be visible and callable for the given request context.
   * The default implementation always returns {@code true}. Tools that require per-request
   * entitlement checks (e.g. feature-flag gating) can override this method.
   */
  public boolean isEnabledFor(McpTransportContext ctx) {
    return true;
  }

  /** Override when the complete workflow requires access beyond the annotation's default. */
  public ToolAccessMode requiredAccessMode() {
    return definition.annotations() != null && Boolean.TRUE.equals(definition.annotations().readOnlyHint()) ? READ : WRITE;
  }

  public abstract Result execute(Arguments arguments);

  public static String resolveFileContent(@Nullable Path configuredWorkspacePath, Arguments arguments, String filePathProperty,
    String fileContentProperty) throws IOException {
    if (configuredWorkspacePath != null) {
      var workspaceRealPath = configuredWorkspacePath.toRealPath();
      var filePath = arguments.getStringOrThrow(filePathProperty);
      var candidate = workspaceRealPath.resolve(filePath).normalize();
      var realResolved = candidate.toRealPath();
      if (!realResolved.startsWith(workspaceRealPath)) {
        throw new IllegalArgumentException(
          "filePath '" + filePath + "' resolves outside the configured workspace '" + configuredWorkspacePath + "'");
      }
      return Files.readString(realResolved);
    }
    return arguments.getStringOrThrow(fileContentProperty);
  }

  public static class Arguments {
    private final Map<String, Object> argumentsMap;
    @Nullable
    private final Map<String, Object> metaMap;

    public Arguments(Map<String, Object> argumentsMap, @Nullable Map<String, Object> metaMap) {
      this.argumentsMap = argumentsMap;
      this.metaMap = metaMap;
    }

    @Nullable
    public Map<String, Object> getMeta() {
      return metaMap;
    }

    public String getStringOrThrow(String argumentName) {
      if (!argumentsMap.containsKey(argumentName)) {
        throw new MissingRequiredArgumentException(argumentName);
      }
      var arg = argumentsMap.get(argumentName);
      return switch (arg) {
        case String string when !string.isBlank() -> string;
        case String ignored -> throw new MissingRequiredArgumentException(argumentName);
        case null -> throw new MissingRequiredArgumentException(argumentName);
        default -> String.valueOf(arg);
      };
    }

    public Boolean getBooleanOrThrow(String argumentName) {
      if (!argumentsMap.containsKey(argumentName)) {
        throw new MissingRequiredArgumentException(argumentName);
      }
      var arg = argumentsMap.get(argumentName);
      return switch (arg) {
        case Boolean bool -> bool;
        case String string -> Boolean.parseBoolean(string);
        case null, default -> throw new MissingRequiredArgumentException(argumentName);
      };
    }

    @Nullable
    public Integer getOptionalInteger(String argumentName) {
      var arg = argumentsMap.get(argumentName);
      return switch (arg) {
        case Integer integer -> integer;
        case String string when !string.isBlank() -> Integer.parseInt(string);
        case Number number -> {
          try {
            yield new BigDecimal(number.toString()).intValueExact();
          } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException(argumentName + " must be a 32-bit integer", e);
          }
        }
        case null, default -> null;
      };
    }

    @Nullable
    public Double getOptionalDouble(String argumentName) {
      var arg = argumentsMap.get(argumentName);
      Double value = switch (arg) {
        case Number number -> number.doubleValue();
        case String string when !string.isBlank() -> Double.parseDouble(string);
        case null, default -> null;
      };
      if (value != null && !Double.isFinite(value)) {
        throw new IllegalArgumentException(argumentName + " must be a finite number");
      }
      return value;
    }

    @Nullable
    public Boolean getOptionalBoolean(String argumentName) {
      var arg = argumentsMap.get(argumentName);
      return switch (arg) {
        case Boolean bool -> bool;
        case String string when !string.isBlank() -> Boolean.parseBoolean(string);
        case null, default -> null;
      };
    }

    @Nullable
    public String getOptionalString(String argumentName) {
      var arg = argumentsMap.get(argumentName);
      if (arg instanceof String string) {
        return string.isBlank() ? null : string;
      }
      return null;
    }

    /**
     * Resolves a project key argument with a fallback to a configured default.
     * If the argument is provided in the tool call, it takes precedence.
     * If not provided and a configured default exists, the default is used.
     * If neither is available, a {@link MissingRequiredArgumentException} is thrown.
     */
    public String getProjectKeyWithFallback(String argumentName, @Nullable String configuredDefault) {
      var resolved = getOptionalProjectKeyWithFallback(argumentName, configuredDefault);
      if (resolved != null) {
        return resolved;
      }
      throw new MissingRequiredArgumentException(argumentName);
    }

    /**
     * Like {@link #getProjectKeyWithFallback}, but returns {@code null} when neither the argument
     * nor a configured default is available.
     */
    @Nullable
    public String getOptionalProjectKeyWithFallback(String argumentName, @Nullable String configuredDefault) {
      var fromArg = getOptionalString(argumentName);
      if (fromArg != null) {
        return fromArg;
      }
      if (configuredDefault != null && !configuredDefault.isBlank()) {
        return configuredDefault;
      }
      return null;
    }

    @Nullable
    public Integer getOptionalPageIndex() {
      return getOptionalInteger(ToolParameters.PAGE_INDEX);
    }

    @Nullable
    public Integer getOptionalPageSize() {
      return getOptionalInteger(ToolParameters.PAGE_SIZE);
    }

    public int getPageIndexOrDefault(int defaultValue) {
      var pageIndex = getOptionalPageIndex();
      return pageIndex != null ? pageIndex : defaultValue;
    }

    public int getPageSizeOrDefault(int defaultValue) {
      var pageSize = getOptionalPageSize();
      return pageSize != null ? pageSize : defaultValue;
    }

    public int getIntOrDefault(String argumentName, int defaultValue) {
      var intArgument = getOptionalInteger(argumentName);
      if (intArgument == null) {
        return defaultValue;
      }
      return intArgument;
    }

    @SuppressWarnings("unchecked")
    public List<String> getStringListOrThrow(String argumentName) {
      if (!argumentsMap.containsKey(argumentName)) {
        throw new MissingRequiredArgumentException(argumentName);
      }
      return (List<String>) argumentsMap.get(argumentName);
    }

    @Nullable
    public List<String> getOptionalStringList(String argumentName) {
      var arg = argumentsMap.get(argumentName);
      if (!(arg instanceof List<?> list)) {
        return null;
      }
      var values = list.stream()
        .filter(Objects::nonNull)
        .map(String::valueOf)
        .filter(value -> !value.isBlank())
        .toList();
      return values.isEmpty() ? null : values;
    }

    @Nullable
    public String getOptionalEnumValue(String argumentName, String[] validValues) {
      var value = resolveEnumArgumentValue(argumentName);
      if (value == null) {
        return null;
      }
      if (!isValidEnumValue(value, validValues)) {
        throw new IllegalArgumentException("Invalid " + argumentName + ": " + value + ". Possible values: " + String.join(", ", validValues));
      }
      return value;
    }

    public String getEnumOrThrow(String argumentName, String[] validValues) {
      var value = resolveEnumArgumentValue(argumentName);
      if (value == null) {
        throw new MissingRequiredArgumentException(argumentName);
      }
      if (!isValidEnumValue(value, validValues)) {
        throw new IllegalArgumentException("Invalid " + argumentName + ": " + value + ". Possible values: " + String.join(", ", validValues));
      }
      return value;
    }

    public String getEnumOrDefault(String argumentName, String[] validValues, String defaultValue) {
      var value = getOptionalEnumValue(argumentName, validValues);
      return value != null ? value : defaultValue;
    }

    @Nullable
    public List<String> getOptionalEnumList(String argumentName, String[] validValues) {
      var values = getOptionalStringList(argumentName);
      if (values != null) {
        for (var value : values) {
          if (!isValidEnumValue(value, validValues)) {
            throw new IllegalArgumentException("Invalid " + argumentName + ": " + value + ". Possible values: " + String.join(", ", validValues));
          }
        }
      }
      return values;
    }
    

    @Nullable
    private String resolveEnumArgumentValue(String argumentName) {
      var arg = argumentsMap.get(argumentName);
      if (arg == null) {
        return null;
      }
      var value = switch (arg) {
        case String string -> string;
        case List<?> list when !list.isEmpty() -> String.valueOf(list.getFirst());
        case List<?> ignored -> null;
        default -> String.valueOf(arg);
      };
      return value != null && value.isBlank() ? null : value;
    }

    private static boolean isValidEnumValue(String value, String[] validValues) {
      for (var validValue : validValues) {
        if (validValue.equals(value)) {
          return true;
        }
      }
      return false;
    }
    
    /**
     * Get the underlying map of arguments.
     * Used for forwarding arguments to proxied MCP servers.
     */
    public Map<String, Object> toMap() {
      // create a new HashMap to preserve null values
      return new HashMap<>(argumentsMap);
    }
  }

  public static class Result {
    /**
     * Create a successful result from a response object, returned once as JSON text.
     */
    public static Result success(Record responseObject) {
      return successJson(ToolResponseUtils.toJsonString(responseObject));
    }

    @Nullable
    public static Result successIfFits(Record responseObject, int maxBytes) {
      var json = ToolResponseUtils.toJsonString(responseObject);
      return json.length() <= maxBytes && json.getBytes(StandardCharsets.UTF_8).length <= maxBytes ? successJson(json) : null;
    }

    private static Result successJson(String json) {
      return new Result(McpSchema.CallToolResult.builder()
        .isError(false)
        .addTextContent(json)
        .build());
    }

    public static Result failure(String errorMessage) {
      return new Result(McpSchema.CallToolResult.builder().isError(true).addTextContent(errorMessage).build());
    }

    private final McpSchema.CallToolResult callToolResult;

    public Result(McpSchema.CallToolResult callToolResult) {
      this.callToolResult = callToolResult;
    }

    public McpSchema.CallToolResult toCallToolResult() {
      return callToolResult;
    }

    public boolean isError() {
      return Boolean.TRUE.equals(callToolResult.isError());
    }
  }
}
