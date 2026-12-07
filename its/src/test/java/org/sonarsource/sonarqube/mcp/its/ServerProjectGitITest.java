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
import static org.assertj.core.api.Assertions.catchThrowable;

class ServerProjectGitITest {

  @Test
  void it_should_keep_failed_git_output_in_the_test_workspace(@TempDir Path workspace) throws IOException, InterruptedException {
    ServerProject.git(workspace, "init", "--quiet", "--initial-branch=main", "--template=");

    var failure = catchThrowable(() -> ServerProject.git(workspace, "commit", "--quiet", "--no-gpg-sign", "-m", "No changes"));

    try (var files = Files.list(workspace)) {
      var logs = files.filter(file -> file.getFileName().toString().endsWith(".log")).toList();
      assertThat(logs).singleElement().satisfies(log -> {
        var output = Files.readString(log).strip();
        assertThat(output).isNotBlank();
        assertThat(failure).isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("Git commit failed")
          .hasMessageContaining(log.toString())
          .hasMessageNotContaining(output);
      });
    }
  }

  @Test
  void it_should_delete_git_output_after_success(@TempDir Path workspace) throws IOException, InterruptedException {
    ServerProject.git(workspace, "init", "--quiet", "--initial-branch=main", "--template=");

    var branch = ServerProject.git(workspace, "symbolic-ref", "--short", "HEAD");

    assertThat(branch).isEqualTo("main");
    try (var files = Files.list(workspace)) {
      assertThat(files).noneMatch(file -> file.getFileName().toString().endsWith(".log"));
    }
  }

}
