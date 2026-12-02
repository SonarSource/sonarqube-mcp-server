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

import jakarta.annotation.Nullable;
import java.math.BigDecimal;
import java.util.List;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.response.ProjectFinding.AssertionDetails;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.response.ProjectFinding.ComponentDetails;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.response.ProjectFinding.Finding;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.response.ProjectFinding.RelationshipDetails;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.response.ProjectFinding.StructuralDetails;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.response.ProjectFinding.TangleDetails;

/** Bounds both collection previews and per-finding continuations without dropping their remaining entries. */
record FindingResponses(Finding<?> finding, FindingCursor cursor) {
  static final int MAX_LISTED = 10;
  static final int MAX_DETAIL = 100;

  static FindingResponses resume(List<Finding<?>> findings, FindingCursor cursor) {
    var found = findings.stream().filter(row -> FindingCursor.fingerprint(row).equals(cursor.fingerprint())).findFirst().orElseThrow(FindingCursor::invalid);
    var fileCount = found.files().size();
    var keyCount = keys(found).size();
    if (cursor.fileOffset() > fileCount || cursor.nodeKeyOffset() > keyCount || (cursor.fileOffset() == fileCount && cursor.nodeKeyOffset() == keyCount)) {
      throw FindingCursor.invalid();
    }
    return new FindingResponses(found, cursor);
  }

  Record preview(int limit) {
    if (finding.files().size() <= limit && keys(finding).size() <= limit) {
      return finding;
    }
    return chunk(limit);
  }

  static boolean truncated(Record finding) {
    return finding instanceof Chunk chunk && chunk.nextCursor() != null;
  }

  Record chunk(int limit) {
    var files = finding.files();
    var keys = keys(finding);
    var fileOffset = cursor.fileOffset();
    var keyOffset = cursor.nodeKeyOffset();
    var fileEnd = fileOffset + Math.min(limit, files.size() - fileOffset);
    var keyEnd = keyOffset + Math.min(limit, keys.size() - keyOffset);
    var moreFiles = fileEnd < files.size();
    var moreKeys = keyEnd < keys.size();
    Object details = finding.details() instanceof TangleDetails tangle
      ? new TangleChunk(keys.subList(keyOffset, keyEnd), tangle.nodeCount(), keys.size(), keyOffset, moreKeys)
      : finding.details();
    return new Chunk(finding.type(), finding.category(), finding.language(), details, files.subList(fileOffset, fileEnd), files.size(), fileOffset, moreFiles,
      moreFiles || moreKeys ? cursor.next(fileEnd, keyEnd) : null);
  }

  private static List<String> keys(Finding<?> found) {
    return found.details() instanceof TangleDetails tangle ? tangle.nodeKeys() : List.of();
  }

  static boolean matches(Finding<?> finding, @Nullable String component, @Nullable String from, @Nullable String to) {
    if (component == null && from == null) {
      return true;
    }
    return switch (finding.details()) {
      case StructuralDetails details -> component != null && component.equals(details.nodeKey());
      case ComponentDetails details -> component != null && component.equals(details.nodeKey());
      case RelationshipDetails details -> matchesEndpoints(component, from, to, details.fromNodeKey(), details.toNodeKey());
      case AssertionDetails details -> matchesEndpoints(component, from, to, details.fromNodeKey(), details.toNodeKey());
      case TangleDetails details -> component != null && details.nodeKeys().contains(component);
    };
  }

  private static boolean matchesEndpoints(@Nullable String component, @Nullable String from, @Nullable String to, String source, String destination) {
    if (component != null) {
      return component.equals(source) || component.equals(destination);
    }
    return source.equals(from) && destination.equals(to);
  }

  private record Chunk(String type, String category, String language, Object details, List<String> files, int fileCount, int fileOffset,
    boolean filesTruncated, @Nullable String nextCursor) {
  }

  private record TangleChunk(List<String> nodeKeys, BigDecimal nodeCount, int nodeKeyCount, int nodeKeyOffset, boolean nodeKeysTruncated) {
  }
}
