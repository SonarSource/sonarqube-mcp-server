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
import org.sonarsource.sonarqube.mcp.tools.ToolCapabilities;
import org.sonarsource.sonarqube.mcp.tools.ToolCategory;

public enum HotspotDeprecation {
  NONE(null, null, null),
  WITH_ISSUES(
    HotspotDeprecation.DEPRECATION_NOTICE,
    HotspotDeprecation.EMPTY_RESULT_HINT,
    HotspotDeprecation.TOOLSET_INSTRUCTIONS),
  WITHOUT_ISSUES(
    HotspotDeprecation.DEPRECATION_NOTICE_WITHOUT_ISSUES,
    HotspotDeprecation.EMPTY_RESULT_HINT_WITHOUT_ISSUES,
    HotspotDeprecation.TOOLSET_INSTRUCTIONS_WITHOUT_ISSUES);

  public static final String DEPRECATION_NOTICE =
    "Deprecated: Security Hotspots are being migrated to issues. "
    + "For security findings, prefer search_sonar_issues_in_projects with impactSoftwareQualities=[\"SECURITY\"] "
    + "(migrated hotspots carry tags=[\"former-hotspot\"]); unmigrated servers may still hold remaining hotspots.";

  public static final String DEPRECATION_NOTICE_WITHOUT_ISSUES =
    "Deprecated: Security Hotspots are being migrated to issues. "
    + "Enable the issues toolset to search migrated hotspots as security issues; "
    + "unmigrated servers may still hold remaining hotspots.";

  public static final String EMPTY_RESULT_HINT =
    HotspotDeprecation.EMPTY_RESULT_HINT_PREFIX
    + "Use search_sonar_issues_in_projects with impactSoftwareQualities=[\"SECURITY\"] "
    + "(or tags=[\"former-hotspot\"] for migrated hotspots) to check for security findings.";

  public static final String EMPTY_RESULT_HINT_WITHOUT_ISSUES =
    HotspotDeprecation.EMPTY_RESULT_HINT_PREFIX
    + "Enable the issues toolset to search migrated hotspots and security findings as issues.";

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

  private static final String EMPTY_RESULT_HINT_PREFIX =
    "No Security Hotspots were found, which does not mean there are no security risks. "
    + "Security Hotspots are being migrated to issues on SonarQube Server 2026.5+, SonarQube Community Build 26.8+, and SonarQube Cloud. ";

  @Nullable
  private final String notice;
  @Nullable
  private final String emptyResultHint;
  @Nullable
  private final String toolsetInstructions;

  HotspotDeprecation(@Nullable String notice, @Nullable String emptyResultHint, @Nullable String toolsetInstructions) {
    this.notice = notice;
    this.emptyResultHint = emptyResultHint;
    this.toolsetInstructions = toolsetInstructions;
  }

  public static HotspotDeprecation resolve(ToolCapabilities capabilities, Predicate<ToolCategory> isCategoryEnabled) {
    if (!capabilities.hotspotsMigratedToIssues()) {
      return NONE;
    }
    return isCategoryEnabled.test(ToolCategory.ISSUES) ? WITH_ISSUES : WITHOUT_ISSUES;
  }

  public String describe(String description) {
    if (notice == null) {
      return description;
    }
    var separator = description.contains("\n") ? "\n" : " ";
    return description + separator + notice;
  }

  @Nullable
  public String notice() {
    return notice;
  }

  @Nullable
  public String emptyResultHint() {
    return emptyResultHint;
  }

  @Nullable
  public String toolsetInstructions() {
    return toolsetInstructions;
  }
}
