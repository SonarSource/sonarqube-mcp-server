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

import com.google.gson.JsonElement;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sonarsource.sonarqube.mcp.tools.measures.SearchFilesByCoverageTool;
import org.sonarsource.sonarqube.mcp.tools.sources.GetFileCoverageDetailsTool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

class ServerFileCoverageITest {

  @Test
  void should_find_partial_coverage_and_explain_the_uncovered_source(@TempDir Path installation, @TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation);
      var project = ServerProject.createAnalyzed(server, workspace);
      var client = server.newClient(storage, "coverage", true)) {
      var search = call(client, SearchFilesByCoverageTool.TOOL_NAME,
        Map.of(SearchFilesByCoverageTool.PROJECT_KEY_PROPERTY, project.projectKey(), SearchFilesByCoverageTool.MAX_COVERAGE_PROPERTY, 99));
      assertThat(search.get("projectKey").getAsString()).isEqualTo(project.projectKey());
      var matchingFiles = search.getAsJsonArray("files").asList().stream()
        .map(JsonElement::getAsJsonObject)
        .filter(file -> project.fileKey().equals(file.get("key").getAsString()))
        .toList();
      assertThat(matchingFiles).hasSize(1);
      var file = matchingFiles.getFirst();
      var fileKey = file.get("key").getAsString();
      assertThat(fileKey).isEqualTo(project.fileKey());
      assertThat(file.get("path").getAsString()).isEqualTo(ServerProject.FILE_PATH);
      assertThat(file.get("coverage").getAsDouble()).isGreaterThan(0).isLessThan(100);
      var coveredSource = Files.readAllLines(workspace.resolve(ServerProject.FILE_PATH)).stream().map(String::strip).toList();

      var details = call(client, GetFileCoverageDetailsTool.TOOL_NAME, Map.of(GetFileCoverageDetailsTool.KEY_PROPERTY, fileKey));
      assertThat(details.get("fileKey").getAsString()).isEqualTo(fileKey);
      var summary = details.getAsJsonObject("summary");
      assertThat(summary.get("coverableLines").getAsInt()).isEqualTo(file.get("linesToCover").getAsInt());
      assertThat(summary.get("uncoveredLines").getAsInt()).isEqualTo(file.get("uncoveredLines").getAsInt()).isPositive();
      assertThat(summary.get("coveredLines").getAsInt()).isPositive();
      assertThat(details.getAsJsonArray("uncoveredLines")).extracting(entry -> entry.getAsJsonObject().get("lineNumber").getAsInt())
        .contains(lineNumber(coveredSource, "return 9;"))
        .doesNotContain(lineNumber(coveredSource, "return 7;"));
      assertThat(details.getAsJsonArray("partiallyConditionalLines")).singleElement().satisfies(entry -> {
        var line = entry.getAsJsonObject();
        assertThat(line.get("lineNumber").getAsInt()).isEqualTo(lineNumber(coveredSource, "if (preferFirst) {"));
        assertThat(line.get("totalConditions").getAsInt()).isEqualTo(2);
        assertThat(line.get("coveredConditions").getAsInt()).isEqualTo(1);
      });
    }
  }

  private static int lineNumber(List<String> sourceLines, String statement) {
    assertThat(sourceLines).containsOnlyOnce(statement);
    return sourceLines.indexOf(statement) + 1;
  }

}
