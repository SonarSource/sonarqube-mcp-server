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
package org.sonarsource.sonarqube.mcp.tools.architecture;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import jakarta.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.ArchitectureApi;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.response.IntendedArchitecture;
import org.sonarsource.sonarqube.mcp.tools.architecture.ArchitectureSetToolResponse.Diff;

/**
 * Checks and compares intended architectures in the shape {@code architecture_get with target intended} returns: one entry per
 * language, groups keyed by their labels joined with {@code /}.
 */
final class IntendedModels {

  private static final String DESCRIPTION_PROPERTY = "description";
  private static final String HIDDEN_SUBGROUPS_PROPERTY = "hiddenSubgroups";
  private static final String LANGUAGE_PROPERTY = "language";
  private static final String PARTIAL_PROPERTY = "partial";
  private static final String CONSTRAINT_PREFIX = "Constraint ";
  private static final String REVISION_PROPERTY = "revision";
  private static final String LABEL_PROPERTY = "label";
  private static final String MODELS_PROPERTY = "models";
  private static final String GROUPS_PROPERTY = "groups";
  private static final String PATTERNS_PROPERTY = "patterns";
  private static final String PATTERN_ID_PROPERTY = "patternId";
  private static final String DUPLICATE_SUFFIX = " appears more than once.";
  private static final String LANGUAGE_SEPARATOR = "' of ";
  private static final String GROUP_DESCRIPTION = " group ";
  private static final int MAX_REPORTED_PROBLEMS = 10;
  private static final int MAX_DEPTH = 64;
  private static final int MAX_GROUPS = 50_000;
  private static final int MAX_GROUP_DEPTH = 20;
  private static final int MAX_TEXT_LENGTH = 100_000;
  private static final Pattern GROUP_LABEL = Pattern.compile("[a-zA-Z0-9_.-]+");
  private static final Pattern GROUP_PATTERN = Pattern.compile("(?:[^\\s*][^*]*+\\*{0,2}|\\*{1,2})");
  // GROUP_PATTERN has already restricted wildcards to the end, so module prefixes cannot contain them.
  private static final Pattern NAMESPACE_ROOT = Pattern.compile("(?:[a-zA-Z_][\\w.-]*+:)*+(?:[\\w-]*\\*{1,2}|[a-zA-Z_][\\w-]*|<[^>]*>)");
  private static final Pattern NAMESPACE_SUFFIX = Pattern.compile("(?:\\.(?:[a-zA-Z_]\\w*|\\w*\\*+\\w*))*+");
  private static final String NAMESPACE = "namespace";
  private static final Set<String> TYPES = Set.of("file", NAMESPACE);
  private static final Set<String> ENVELOPE_FIELDS = Set.of(MODELS_PROPERTY, "projectKey", "project", REVISION_PROPERTY, "message",
    PARTIAL_PROPERTY, "component", "depth", LANGUAGE_PROPERTY);
  private static final Set<String> PERSPECTIVE_FIELDS = Set.of("type", LANGUAGE_PROPERTY, LABEL_PROPERTY, DESCRIPTION_PROPERTY, GROUPS_PROPERTY, "constraints", PARTIAL_PROPERTY);
  private static final Set<String> GROUP_FIELDS = Set.of(LABEL_PROPERTY, PATTERNS_PROPERTY, GROUPS_PROPERTY, "interface", "interfaceAccess", DESCRIPTION_PROPERTY,
    PATTERN_ID_PROPERTY, HIDDEN_SUBGROUPS_PROPERTY);
  private static final Set<String> CONSTRAINT_FIELDS = Set.of("from", "to");

  private IntendedModels() {
    // static only
  }

  static List<IntendedArchitecture> parse(String json) {
    try {
      var element = JsonParser.parseString(json);
      rejectPartialView(element);
      JsonElement models;
      if (element.isJsonObject()) {
        var object = element.getAsJsonObject();
        rejectUnknownFields(object, ENVELOPE_FIELDS, "model envelope");
        if (!object.has(MODELS_PROPERTY)) {
          throw new JsonParseException("expected an array");
        }
        optionalString(object, "message");
        models = object.get(MODELS_PROPERTY);
      } else {
        models = element;
      }
      if (!models.isJsonArray()) {
        throw new JsonParseException("expected an array");
      }
      validateShape(models);
      var parsed = Arrays.asList(new Gson().fromJson(models, IntendedArchitecture[].class));
      if (parsed.contains(null)) {
        throw new JsonParseException("an entry is null");
      }
      return List.copyOf(parsed);
    } catch (JsonParseException e) {
      throw new IllegalArgumentException("model must be a JSON array of intended architecture perspectives, as architecture_get with target intended returns them "
        + "(" + e.getMessage() + "). Nothing was changed.");
    }
  }

  @Nullable
  static String embeddedRevision(String json) {
    var element = JsonParser.parseString(json);
    if (!element.isJsonObject() || !element.getAsJsonObject().has(REVISION_PROPERTY)) {
      return null;
    }
    var revision = element.getAsJsonObject().get(REVISION_PROPERTY);
    if (!revision.isJsonPrimitive() || !revision.getAsJsonPrimitive().isString() || revision.getAsString().isBlank()) {
      throw new IllegalArgumentException("The model's revision must be a nonblank string. Nothing was changed.");
    }
    return revision.getAsString();
  }

  static void checkProject(String json, String projectKey) {
    var element = JsonParser.parseString(json);
    if (!element.isJsonObject()) {
      return;
    }
    for (var property : List.of("projectKey", "project")) {
      var value = element.getAsJsonObject().get(property);
      if (value != null && (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !projectKey.equals(value.getAsString()))) {
        throw new IllegalArgumentException("The intended architecture export belongs to a different project than '" + projectKey + "'. Nothing was changed.");
      }
    }
  }

  private static void rejectPartialView(JsonElement element) {
    var pending = new ArrayDeque<JsonElement>();
    pending.add(element);
    while (!pending.isEmpty()) {
      var next = pending.removeLast();
      if (next.isJsonArray()) {
        pending.addAll(next.getAsJsonArray().asList());
      } else if (next.isJsonObject()) {
        var object = next.getAsJsonObject();
        rejectPartialObject(object);
        object.entrySet().forEach(entry -> pending.add(entry.getValue()));
      }
    }
  }

  private static void rejectPartialObject(JsonObject object) {
    for (var property : List.of("component", "depth", LANGUAGE_PROPERTY)) {
      if (object.has(MODELS_PROPERTY) && object.has(property) && !object.get(property).isJsonNull()) {
        throw partialView();
      }
    }
    var partial = object.get(PARTIAL_PROPERTY);
    if ((partial != null && !partial.isJsonNull()
      && (!partial.isJsonPrimitive() || !partial.getAsJsonPrimitive().isBoolean() || partial.getAsBoolean()))
      || (object.has(HIDDEN_SUBGROUPS_PROPERTY) && !object.get(HIDDEN_SUBGROUPS_PROPERTY).isJsonNull())) {
      throw partialView();
    }
  }

  private static IllegalArgumentException partialView() {
    return new IllegalArgumentException("This is a partial architecture view. "
      + "Read the complete model without component, depth or language before editing it. Nothing was changed.");
  }

  private static void validateShape(JsonElement models) {
    var count = new int[] {0};
    for (var model : models.getAsJsonArray()) {
      requireObject(model);
      var object = model.getAsJsonObject();
      rejectUnknownFields(object, PERSPECTIVE_FIELDS, "perspective");
      requireString(model, "type");
      requireString(model, LANGUAGE_PROPERTY);
      optionalString(object, LABEL_PROPERTY);
      optionalString(object, DESCRIPTION_PROPERTY);
      var groups = requireArray(model, GROUPS_PROPERTY, true);
      validateGroups(groups, 1, count);
      for (var constraint : requireArray(model, "constraints", true).getAsJsonArray()) {
        requireObject(constraint);
        rejectUnknownFields(constraint.getAsJsonObject(), CONSTRAINT_FIELDS, "constraint");
        requireString(constraint, "from");
        requireString(constraint, "to");
      }
    }
  }

  private static void rejectUnknownFields(JsonObject object, Set<String> allowed, String kind) {
    for (var field : object.keySet()) {
      if (!allowed.contains(field)) {
        throw new JsonParseException("unknown " + kind + " field '" + field + "'");
      }
    }
  }

  private static void validateGroups(JsonElement groups, int depth, int[] count) {
    if (depth > MAX_DEPTH && !groups.getAsJsonArray().isEmpty()) {
      throw new JsonParseException("groups exceed the client depth limit of " + MAX_DEPTH);
    }
    for (var group : groups.getAsJsonArray()) {
      count[0]++;
      if (count[0] > MAX_GROUPS) {
        throw new JsonParseException("groups exceed the client count limit of " + MAX_GROUPS);
      }
      validateGroup(group, depth, count);
    }
  }

  private static void validateGroup(JsonElement group, int depth, int[] count) {
    requireObject(group);
    var object = group.getAsJsonObject();
    rejectUnknownFields(object, GROUP_FIELDS, "group");
    requireString(group, LABEL_PROPERTY);
    optionalString(object, DESCRIPTION_PROPERTY);
    validatePatternId(object);
    validatePatterns(group, object);
    validateInterfaceFlags(object);
    if (object.has(GROUPS_PROPERTY) && !object.get(GROUPS_PROPERTY).isJsonNull()) {
      validateGroups(requireArray(group, GROUPS_PROPERTY, false), depth + 1, count);
    }
  }

  private static void validatePatternId(JsonObject object) {
    optionalString(object, PATTERN_ID_PROPERTY);
    if (object.has(PATTERN_ID_PROPERTY) && !object.get(PATTERN_ID_PROPERTY).isJsonNull()) {
      var id = object.get(PATTERN_ID_PROPERTY).getAsString();
      if (!UUID.fromString(id).toString().equalsIgnoreCase(id)) {
        throw new JsonParseException("patternId must be a UUID");
      }
    }
  }

  private static void validatePatterns(JsonElement group, JsonObject object) {
    if (object.has(PATTERNS_PROPERTY) && !object.get(PATTERNS_PROPERTY).isJsonNull()) {
      for (var pattern : requireArray(group, PATTERNS_PROPERTY, false).getAsJsonArray()) {
        if (!pattern.isJsonPrimitive() || !pattern.getAsJsonPrimitive().isString()) {
          throw new JsonParseException("patterns must contain strings");
        }
      }
    }
  }

  private static void validateInterfaceFlags(JsonObject object) {
    for (var property : List.of("interface", "interfaceAccess")) {
      if (object.has(property) && !object.get(property).isJsonNull() && (!object.get(property).isJsonPrimitive() || !object.get(property).getAsJsonPrimitive().isBoolean())) {
        throw new JsonParseException(property + " must be a boolean");
      }
    }
  }

  private static void optionalString(JsonObject object, String property) {
    var value = object.get(property);
    if (value != null && !value.isJsonNull() && (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())) {
      throw new JsonParseException(property + " must be a string");
    }
  }

  private static void requireObject(JsonElement element) {
    if (!element.isJsonObject()) {
      throw new JsonParseException("model entries, groups and constraints must be objects");
    }
  }

  private static void requireString(JsonElement element, String property) {
    var value = element.getAsJsonObject().get(property);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
      throw new JsonParseException(property + " must be a string");
    }
  }

  private static JsonElement requireArray(JsonElement element, String property, boolean required) {
    var value = element.getAsJsonObject().get(property);
    if (value == null || !value.isJsonArray()) {
      throw new JsonParseException(property + (required ? " is required and" : "") + " must be an array");
    }
    return value;
  }

  /**
   * Message listing why the models cannot be saved, or null when they can.
   */
  @Nullable
  static String invalidReason(List<IntendedArchitecture> models) {
    var problems = problems(models);
    if (problems.isEmpty()) {
      return null;
    }
    var lines = new ArrayList<String>();
    problems.stream().limit(MAX_REPORTED_PROBLEMS).forEach(problem -> lines.add("- " + problem));
    if (problems.size() > MAX_REPORTED_PROBLEMS) {
      lines.add("- and " + (problems.size() - MAX_REPORTED_PROBLEMS) + " more.");
    }
    return String.join("\n", lines);
  }

  private static List<String> problems(List<IntendedArchitecture> models) {
    var problems = new ArrayList<String>();
    var languages = new HashSet<String>();
    int groupCount = 0;
    for (var model : models) {
      var language = model.language();
      if (language == null || !ArchitectureApi.LANGUAGES.contains(language)) {
        problems.add("Language '" + language + "' is not one of " + String.join(", ", ArchitectureApi.LANGUAGES) + ".");
        continue;
      }
      if (!languages.add(language)) {
        problems.add("Only one perspective is allowed for language '" + language + "'.");
      }
      checkPerspectiveMetadata(model, problems);
      var perspective = new PerspectiveCheck(language, NAMESPACE.equals(model.type()), problems);
      perspective.checkGroups(nullToEmpty(model.groups()), "", 1);
      perspective.checkConstraints(nullToEmpty(model.constraints()));
      groupCount += perspective.groupCount;
    }
    if (models.size() > ArchitectureApi.MAX_PERSPECTIVES) {
      problems.add("The model has more than " + ArchitectureApi.MAX_PERSPECTIVES + " perspectives.");
    }
    if (groupCount > MAX_GROUPS) {
      problems.add("The model has more than " + MAX_GROUPS + " groups.");
    }
    return problems;
  }

  private static void checkPerspectiveMetadata(IntendedArchitecture model, List<String> problems) {
    var language = model.language();
    if (model.type() == null || !TYPES.contains(model.type())) {
      problems.add("Type '" + model.type() + LANGUAGE_SEPARATOR + language + " is not file or namespace.");
    } else if (NAMESPACE.equals(model.type()) && !Set.of("java", "cs").contains(language)) {
      problems.add("Namespace perspectives are supported only for java and cs.");
    }
    checkLength(model.label(), "Perspective label", problems);
    checkLength(model.description(), "Perspective description", problems);
    if (model.label() != null && model.label().contains("/")) {
      problems.add("Perspective label must not contain '/'.");
    }
  }

  private static void checkLength(@Nullable String value, String field, List<String> problems) {
    if (value != null && value.length() > MAX_TEXT_LENGTH) {
      problems.add(field + " exceeds " + MAX_TEXT_LENGTH + " characters.");
    }
  }

  private static final class PerspectiveCheck {
    private final String language;
    private final boolean namespace;
    private final List<String> problems;
    private final Map<String, String> parentByKey = new HashMap<>();
    private final Set<String> patterns = new HashSet<>();
    private int groupCount;

    private PerspectiveCheck(String language, boolean namespace, List<String> problems) {
      this.language = language;
      this.namespace = namespace;
      this.problems = problems;
    }

    private void checkGroups(List<IntendedArchitecture.Group> groups, String parent, int depth) {
      if (!groups.isEmpty() && depth > MAX_GROUP_DEPTH) {
        problems.add("Groups of " + language + " are nested more than " + MAX_GROUP_DEPTH + " levels deep.");
        return;
      }
      for (var group : groups) {
        groupCount++;
        var label = group.label();
        checkLength(label, "Group label", problems);
        checkLength(group.description(), "Group description", problems);
        if (!GROUP_LABEL.matcher(label).matches() || label.endsWith(".") || label.contains("..")) {
          problems.add("Group label '" + label + "' must use letters, digits, '_', '-' or '.', without consecutive or trailing dots.");
        }
        var key = parent.isEmpty() ? label : (parent + "/" + label);
        if (parentByKey.putIfAbsent(key, parent) != null) {
          problems.add("Group '" + key + LANGUAGE_SEPARATOR + language + DUPLICATE_SUFFIX);
        }
        for (var pattern : nullToEmpty(group.patterns())) {
          checkPattern(key, pattern);
        }
        // Older exports may expand imports. Only the import itself is written or addressable by a constraint.
        if (group.patternId() == null) {
          checkGroups(nullToEmpty(group.groups()), key, depth + 1);
        }
      }
    }

    private void checkPattern(String groupKey, String pattern) {
      checkLength(pattern, "Group pattern", problems);
      if (pattern.isBlank() || !GROUP_PATTERN.matcher(pattern).matches() || (namespace && !isNamespacePattern(pattern))) {
        problems.add("Invalid " + (namespace ? "namespace " : "") + "pattern in group '" + groupKey + LANGUAGE_SEPARATOR + language + ".");
      } else if (!patterns.add(pattern)) {
        problems.add("Pattern '" + pattern + LANGUAGE_SEPARATOR + language + DUPLICATE_SUFFIX);
      }
    }

    private static boolean isNamespacePattern(String pattern) {
      var root = NAMESPACE_ROOT.matcher(pattern);
      return root.lookingAt() && NAMESPACE_SUFFIX.matcher(pattern).region(root.end(), pattern.length()).matches();
    }

    private void checkConstraints(List<IntendedArchitecture.Constraint> constraints) {
      var seen = new HashSet<IntendedArchitecture.Constraint>();
      for (var constraint : constraints) {
        var from = parentByKey.get(constraint.from());
        var to = parentByKey.get(constraint.to());
        if (from == null || to == null) {
          var missing = from == null ? constraint.from() : constraint.to();
          problems.add("Constraint endpoint '" + missing + LANGUAGE_SEPARATOR + language + " does not name a unique group.");
        } else if (constraint.from().equals(constraint.to())) {
          problems.add(CONSTRAINT_PREFIX + describe(constraint) + " of " + language + " refers to itself.");
        } else if (!from.equals(to)) {
          problems.add(CONSTRAINT_PREFIX + describe(constraint) + " of " + language + " must connect sibling groups.");
        } else if (!seen.add(constraint)) {
          problems.add(CONSTRAINT_PREFIX + describe(constraint) + " of " + language + DUPLICATE_SUFFIX);
        } else if (seen.contains(new IntendedArchitecture.Constraint(constraint.to(), constraint.from()))) {
          problems.add(CONSTRAINT_PREFIX + describe(constraint) + " of " + language + " forms a direct cycle.");
        }
      }
    }
  }

  /**
   * What applying {@code next} changes in {@code current}, removals first.
   */
  static Diff diff(List<IntendedArchitecture> current, List<IntendedArchitecture> next) {
    var before = index(current);
    var after = index(next);
    var removed = new ArrayList<String>();
    var added = new ArrayList<String>();
    var changed = new ArrayList<String>();
    before.forEach((language, model) -> collectRemoved(perspectiveLabel(language, before, after), model, after.get(language), removed));
    after.forEach((language, model) ->
      collectAddedAndChanged(perspectiveLabel(language, before, after), model, before.get(language), added, changed));
    return new Diff(removed, added, changed);
  }

  private static String perspectiveLabel(List<String> perspective, Map<List<String>, IndexedModel> before,
    Map<List<String>, IndexedModel> after) {
    var qualifiers = Stream.concat(before.keySet().stream(), after.keySet().stream())
      .filter(key -> key.getFirst().equals(perspective.getFirst())).map(key -> key.get(1)).distinct().count();
    return qualifiers > 1 ? String.join("/", perspective) : perspective.getFirst();
  }

  private static void collectRemoved(String language, IndexedModel model, @Nullable IndexedModel other, List<String> removed) {
    if (other == null) {
      removed.add(language + " language");
    }
    model.groups().keySet().stream().filter(key -> other == null || !other.groups().containsKey(key))
      .forEach(key -> removed.add(language + GROUP_DESCRIPTION + String.join("/", key)));
    model.constraints().stream().filter(constraint -> other == null || !other.constraints().contains(constraint))
      .forEach(constraint -> removed.add(language + " constraint " + describe(constraint)));
  }

  private static void collectAddedAndChanged(String language, IndexedModel model, @Nullable IndexedModel other,
    List<String> added, List<String> changed) {
    if (other == null) {
      added.add(language + " language");
    } else if (!other.groups().keySet().stream().filter(model.groups()::containsKey).toList()
      .equals(model.groups().keySet().stream().filter(other.groups()::containsKey).toList())) {
      changed.add(language + " group order");
    }
    if (other != null && !Objects.equals(other.type(), model.type())) {
      changed.add(language + " type " + other.type() + " -> " + model.type());
    }
    if (other != null && (!Objects.equals(other.label(), model.label()) || !Objects.equals(other.description(), model.description()))) {
      changed.add(language + " perspective metadata");
    }
    model.groups().forEach((key, group) -> collectGroupChanges(language, key, group,
      other == null ? null : other.groups().get(key), added, changed));
    model.constraints().stream().filter(constraint -> other == null || !other.constraints().contains(constraint))
      .forEach(constraint -> added.add(language + " constraint " + describe(constraint)));
  }

  private static void collectGroupChanges(String language, List<String> key, GroupSettings group, @Nullable GroupSettings previous,
    List<String> added, List<String> changed) {
    if (previous == null) {
      added.add(language + GROUP_DESCRIPTION + String.join("/", key));
      return;
    }
    if (!previous.patterns().equals(group.patterns()) || previous.isInterface() != group.isInterface()
      || previous.interfaceAccess() != group.interfaceAccess() || !Objects.equals(previous.description(), group.description())
      || !Objects.equals(previous.patternId(), group.patternId())) {
      changed.add(language + GROUP_DESCRIPTION + String.join("/", key) + " " + previous + " -> " + group);
    }
  }

  private record IndexedModel(@Nullable String type, Map<List<String>, GroupSettings> groups, Set<IntendedArchitecture.Constraint> constraints,
    @Nullable String label, @Nullable String description) {
  }

  /**
   * Keeps label segments distinct from path separators, with absent flags read as false and patterns as an unordered set.
   */
  private record GroupSettings(Set<String> patterns, boolean isInterface, boolean interfaceAccess, @Nullable String description, @Nullable String patternId) {
    @Override
    public String toString() {
      return "patterns " + patterns + (isInterface ? ", interface" : "") + (interfaceAccess ? ", interfaceAccess" : "")
        + (description == null ? "" : (", description " + description)) + (patternId == null ? "" : (", patternId " + patternId));
    }
  }

  private static Map<List<String>, IndexedModel> index(List<IntendedArchitecture> models) {
    var indexed = new LinkedHashMap<List<String>, IndexedModel>();
    for (var model : models) {
      var groups = new LinkedHashMap<List<String>, GroupSettings>();
      indexGroups(nullToEmpty(model.groups()), List.of(), groups);
      var constraints = new LinkedHashSet<>(nullToEmpty(model.constraints()));
      indexed.put(Arrays.asList(model.language(), model.type()), new IndexedModel(model.type(), groups, constraints, model.label(), model.description()));
    }
    return indexed;
  }

  private static void indexGroups(List<IntendedArchitecture.Group> groups, List<String> parentPath, Map<List<String>, GroupSettings> index) {
    for (var group : groups) {
      var path = new ArrayList<>(parentPath);
      path.add(group.label());
      index.put(List.copyOf(path), new GroupSettings(new TreeSet<>(nullToEmpty(group.patterns())), Boolean.TRUE.equals(group.isInterface()),
        Boolean.TRUE.equals(group.interfaceAccess()), group.description(), group.patternId() == null ? null : group.patternId().toLowerCase(Locale.ROOT)));
      if (group.patternId() == null) {
        indexGroups(nullToEmpty(group.groups()), path, index);
      }
    }
  }

  private static String describe(IntendedArchitecture.Constraint constraint) {
    return describeEndpoint(constraint.from()) + " -> " + describeEndpoint(constraint.to());
  }

  private static String describeEndpoint(@Nullable String value) {
    return value != null && value.contains(" -> ") ? new JsonPrimitive(value).toString() : String.valueOf(value);
  }

  private static <T> List<T> nullToEmpty(@Nullable List<T> list) {
    return list == null ? List.of() : list;
  }

}
