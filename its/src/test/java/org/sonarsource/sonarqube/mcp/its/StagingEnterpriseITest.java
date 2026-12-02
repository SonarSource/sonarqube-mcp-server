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

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class StagingEnterpriseITest {

  @Test
  void should_discover_the_enterprise_and_search_its_portfolios(@TempDir Path storage) {
    try (var client = SonarCloudStagingTestClient.start(storage, "portfolios", true)) {
      var enterprises = client.call("list_enterprises", Map.of()).getAsJsonArray("enterprises");
      assertThat(enterprises).isNotEmpty();
      var enterprise = enterprises.get(0).getAsJsonObject();
      var enterpriseKey = enterprise.get("key").getAsString();
      var enterpriseId = enterprise.get("id").getAsString();
      assertThat(enterpriseKey).isNotBlank();
      assertThat(enterpriseId).isNotBlank();
      assertThat(enterprise.get("name").getAsString()).isNotBlank();

      var selected = client.call("list_enterprises", Map.of("enterpriseKey", enterpriseKey));
      assertThat(selected.getAsJsonArray("enterprises")).singleElement().satisfies(result ->
        assertThat(result.getAsJsonObject().get("id").getAsString()).isEqualTo(enterpriseId));

      var search = client.call("list_portfolios", Map.of(
        "enterpriseId", enterpriseId, "q", UUID.randomUUID().toString(), "pageIndex", 1, "pageSize", 3));
      assertThat(search.getAsJsonArray("portfolios")).isEmpty();
      var paging = search.getAsJsonObject("paging");
      assertThat(paging.get("pageIndex").getAsInt()).isEqualTo(1);
      assertThat(paging.get("pageSize").getAsInt()).isEqualTo(3);
      assertThat(paging.get("total").getAsInt()).isZero();
    }
  }

}
