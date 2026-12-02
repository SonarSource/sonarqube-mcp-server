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

import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

class StagingDependencyRisksITest {

  @Test
  void should_find_the_known_vulnerability_in_the_maven_inventory(@TempDir Path workspace, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var project = SonarCloudStagingProject.createAnalyzedWithDependencyRisks(workspace);
      var client = SonarCloudStagingTestClient.start(storage, "dependency-risks", true)) {
      Map<String, Object> query = Map.of("projectKey", project.projectKey(), "pageIndex", 1, "pageSize", 100);

      // Dependency results are published separately after the Compute Engine task completes.
      await().alias("Dependency finding for " + project.projectKey()).atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofSeconds(5)).untilAsserted(() -> {
        var risks = client.call("search_dependency_risks", query);
        assertThat(risks.getAsJsonObject("paging").get("total").getAsInt()).isPositive();
        assertThat(risks.getAsJsonArray("issuesReleases")).anySatisfy(entry -> {
          var risk = entry.getAsJsonObject();
          assertThat(risk.get("vulnerabilityId")).isIn(new JsonPrimitive("CVE-2025-48924"), new JsonPrimitive("GHSA-j288-q9x7-2f5v"));
          assertThat(risk.get("key").getAsString()).isNotBlank();
          assertThat(risk.get("type").getAsString()).isEqualTo("VULNERABILITY");
          var release = risk.getAsJsonObject("release");
          assertThat(release.get("packageManager").getAsString()).isEqualToIgnoringCase("maven");
          assertThat(release.get("packageName").getAsString()).isEqualTo("org.apache.commons:commons-lang3");
          assertThat(release.get("version").getAsString()).isEqualTo("3.17.0");
          assertThat(release.get("directSummary").getAsBoolean()).isTrue();
        });
      });
    }
  }

}
