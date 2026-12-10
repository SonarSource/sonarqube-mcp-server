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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

final class HotspotTestSupport {
  private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
  static final String DEPRECATION_NOTICE_JSON = GSON.toJson(HotspotDeprecation.DEPRECATION_NOTICE);
  static final String DEPRECATION_NOTICE_WITHOUT_ISSUES_JSON = GSON.toJson(HotspotDeprecation.DEPRECATION_NOTICE_WITHOUT_ISSUES);
  static final String EMPTY_RESULT_HINT_JSON = GSON.toJson(HotspotDeprecation.EMPTY_RESULT_HINT);
  static final String EMPTY_RESULT_HINT_WITHOUT_ISSUES_JSON = GSON.toJson(HotspotDeprecation.EMPTY_RESULT_HINT_WITHOUT_ISSUES);

  private HotspotTestSupport() {
    // utility class
  }
}
