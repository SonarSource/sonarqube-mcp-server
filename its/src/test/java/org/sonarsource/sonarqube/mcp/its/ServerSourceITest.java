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
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerSourceITest {

  @Test
  void should_read_source_and_git_revisions(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation);
      var project = ServerProject.createAnalyzed(server, workspace);
      var client = server.newClient(storage, "sources", true)) {
      var expectedSource = Files.readString(workspace.resolve(ServerProject.FILE_PATH)).replace("\r\n", "\n");
      var source = call(client, "get_raw_source", Map.of("key", project.fileKey()));
      assertThat(source.get("fileKey").getAsString()).isEqualTo(project.fileKey());
      assertThat(source.get("sourceCode").getAsString().replace("\r\n", "\n")).isIn(expectedSource, expectedSource + "\n");

      var scm = call(client, "get_scm_info", Map.of("key", project.fileKey(), "commits_by_line", true, "from", 2, "to", 3));
      assertThat(scm.getAsJsonArray("scmLines")).extracting(
        entry -> entry.getAsJsonObject().get("lineNumber").getAsInt(),
        entry -> entry.getAsJsonObject().get("revision").getAsString())
        .containsExactly(tuple(2, project.revision()), tuple(3, project.revision()));
    }
  }

}
