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
package sample;

public class WeeklyReport {

  private WeeklyReport() {
  }

  public static String format(int count, int target, int previous) {
    var report = new StringBuilder();
    report.append("Count: ").append(count).append('\n');
    report.append("Target: ").append(target).append('\n');
    report.append("Previous: ").append(previous).append('\n');
    report.append("Difference: ").append(count - previous).append('\n');
    report.append("Remaining: ").append(target - count).append('\n');
    report.append("Progress: ").append(count * 100L / Math.max(target, 1)).append('\n');
    report.append("Qualified: ").append(count >= target).append('\n');
    report.append("Improved: ").append(count > previous).append('\n');
    report.append("Maximum: ").append(Math.max(count, previous)).append('\n');
    report.append("Minimum: ").append(Math.min(count, previous)).append('\n');
    report.append("Inspected: ").append(count + previous).append('\n');
    return report.toString();
  }

}
