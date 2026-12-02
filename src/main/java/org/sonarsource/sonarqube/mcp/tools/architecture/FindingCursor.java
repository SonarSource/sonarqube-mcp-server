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
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.apache.commons.codec.digest.DigestUtils;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.ArchitectureApi;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.ArchitectureApi.FindingFilters;
import org.sonarsource.sonarqube.mcp.serverapi.architecture.response.ProjectFinding;

/** Stateless navigation only: every continuation rechecks context and reads with the caller's credentials. */
record FindingCursor(int version, String binding, Query query, String fingerprint, int fileOffset, int nodeKeyOffset) {
  private static final Gson GSON = new Gson();
  private static final int CURSOR_VERSION = 1;
  private static final int MAX_CURSOR_LENGTH = 4096;
  private static final String REFRESH = "Invalid or stale finding cursor. Refresh the findings listing.";

  record Query(int pageIndex, int pageSize, FindingFilters filters) {
    Query {
      ArchitectureApi.validateFindingPage(pageIndex, pageSize);
      if (filters == null
        || (filters.category() != null && !ArchitectureApi.FINDING_CATEGORIES.contains(filters.category()))
        || (filters.type() != null && !ArchitectureApi.FINDING_TYPES.contains(filters.type()))
        || (filters.language() != null && !ArchitectureApi.LANGUAGES.contains(filters.language()))) {
        throw invalid();
      }
    }
  }

  FindingCursor {
    if (version != CURSOR_VERSION || binding == null || !binding.matches("[0-9a-f]{64}") || query == null || query.pageSize() == 0
      || fingerprint == null || !fingerprint.matches("[0-9a-f]{64}") || fileOffset < 0 || nodeKeyOffset < 0) {
      throw invalid();
    }
  }

  static String binding(String projectKey, String organizationId, String branchId) {
    return DigestUtils.sha256Hex(GSON.toJson(List.of(projectKey, organizationId, branchId)));
  }

  static String fingerprint(ProjectFinding finding) {
    return DigestUtils.sha256Hex(GSON.toJson(finding));
  }

  static FindingCursor start(String binding, Query query, ProjectFinding finding) {
    return new FindingCursor(CURSOR_VERSION, binding, query, fingerprint(finding), 0, 0);
  }

  String next(int fileOffset, int nodeKeyOffset) {
    return new FindingCursor(version, binding, query, fingerprint, fileOffset, nodeKeyOffset).encode();
  }

  private String encode() {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(GSON.toJson(this).getBytes(StandardCharsets.UTF_8));
  }

  static FindingCursor decode(String encoded) {
    try {
      if (encoded.length() > MAX_CURSOR_LENGTH) {
        throw invalid();
      }
      var json = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
      var cursor = GSON.fromJson(json, FindingCursor.class);
      // Only accept the wire format we emit. Gson otherwise coerces types and supplies missing primitive values.
      if (cursor == null || !cursor.encode().equals(encoded)) {
        throw invalid();
      }
      return cursor;
    } catch (RuntimeException e) {
      throw invalid();
    }
  }

  static IllegalArgumentException invalid() {
    return new IllegalArgumentException(REFRESH);
  }
}
