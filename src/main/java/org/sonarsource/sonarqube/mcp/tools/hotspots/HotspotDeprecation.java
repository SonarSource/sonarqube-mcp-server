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

import jakarta.annotation.Nullable;
import java.util.function.Predicate;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;

public final class HotspotDeprecation {

  public static final String DEPRECATION_NOTICE =
    "Deprecated: Security Hotspots are being migrated to issues. "
    + "For security findings, prefer search_sonar_issues_in_projects with impactSoftwareQualities=[\"SECURITY\"] "
    + "(migrated hotspots carry tags=[\"former-hotspot\"]); unmigrated servers may still hold remaining hotspots.";

  public static final String DEPRECATION_NOTICE_WITHOUT_ISSUES =
    "Deprecated: Security Hotspots are being migrated to issues. "
    + "Enable the issues toolset to search migrated hotspots as security issues; "
    + "unmigrated servers may still hold remaining hotspots.";

  public static final String TOOLSET_WARNING =
    "The 'security-hotspots' toolset is deprecated: Security Hotspots are being migrated to issues. "
    + "Use the 'issues' toolset instead (search_sonar_issues_in_projects with impactSoftwareQualities=[\"SECURITY\"]).";

  public static final String TOOLSET_INSTRUCTIONS =
    "\nNote: the `security-hotspots` toolset is deprecated. Security Hotspots are being migrated to issues. "
    + "For security findings, prefer `search_sonar_issues_in_projects` with `impactSoftwareQualities=[\"SECURITY\"]` "
    + "(migrated hotspots carry `tags=[\"former-hotspot\"]`); unmigrated servers may still hold remaining hotspots.";

  public static final String TOOLSET_INSTRUCTIONS_WITHOUT_ISSUES =
    "\nNote: the `security-hotspots` toolset is deprecated. Security Hotspots are being migrated to issues. "
    + "Enable the `issues` toolset to search migrated hotspots as security issues; "
    + "unmigrated servers may still hold remaining hotspots.";

  private HotspotDeprecation() {
    // utility class
  }

  public static String toolsetInstructions(Predicate<ToolCategory> isCategoryEnabled) {
    return isCategoryEnabled.test(ToolCategory.ISSUES) ? TOOLSET_INSTRUCTIONS : TOOLSET_INSTRUCTIONS_WITHOUT_ISSUES;
  }

  static String describe(String description, boolean deprecated, boolean issuesEnabled) {
    if (!deprecated) {
      return description;
    }
    var separator = description.contains("\n") ? "\n" : " ";
    return description + separator + notice(true, issuesEnabled);
  }

  @Nullable
  static String notice(boolean deprecated, boolean issuesEnabled) {
    if (!deprecated) {
      return null;
    }
    return issuesEnabled ? DEPRECATION_NOTICE : DEPRECATION_NOTICE_WITHOUT_ISSUES;
  }
}
