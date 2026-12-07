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
package org.sonarsource.sonarqube.mcp.its;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class ServerAnalysisDiagnosticsITest {

  @Test
  void it_should_keep_the_scanner_output_in_the_workspace_without_publishing_it(@TempDir Path directory) throws IOException {
    var workspace = Files.createDirectory(directory.resolve("project"));
    var output = "Scanner authentication failed for synthetic-scanner-token";
    var log = Files.writeString(directory.resolve("scanner.log"), output);

    var failure = ServerAnalysis.failedAnalysis("Scanner exited with code 1", workspace, log);

    try (var savedLogs = Files.list(workspace.resolve("target/mcp-it-diagnostics"))) {
      assertThat(savedLogs.toList()).singleElement().satisfies(savedLog -> {
        assertThat(savedLog).hasContent(output);
        assertThat(failure).hasMessage("Scanner exited with code 1. Scanner log: " + savedLog);
      });
    }
    assertThat(log).doesNotExist();
  }

  @Test
  void it_should_keep_the_process_failure_when_the_log_cannot_be_retained(@TempDir Path directory) {
    var failure = ServerAnalysis.failedAnalysis("Scanner timed out", directory, directory.resolve("missing.log"));

    assertThat(failure).hasMessage("Scanner timed out. Could not retain the scanner log");
  }

}
