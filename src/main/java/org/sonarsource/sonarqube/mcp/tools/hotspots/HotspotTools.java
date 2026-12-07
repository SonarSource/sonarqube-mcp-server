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

import java.util.function.Supplier;
import org.sonarsource.sonarqube.mcp.serverapi.hotspots.HotspotsNotAvailableException;
import org.sonarsource.sonarqube.mcp.tools.Tool;

final class HotspotTools {

  static final String HOTSPOTS_NOT_AVAILABLE_MESSAGE =
    "Security Hotspots are no longer available on this server, use the issue tools";

  private HotspotTools() {
    // Utility class
  }

  static Tool.Result execute(Supplier<Tool.Result> action) {
    try {
      return action.get();
    } catch (HotspotsNotAvailableException e) {
      return Tool.Result.failure(HOTSPOTS_NOT_AVAILABLE_MESSAGE);
    }
  }

}
