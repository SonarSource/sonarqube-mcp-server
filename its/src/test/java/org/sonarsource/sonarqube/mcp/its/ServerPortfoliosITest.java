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

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarsource.sonarqube.mcp.its.LocalSonarQubeServer.call;

@EnabledIfSystemProperty(named = "sonarqube.it.serverVersion", matches = ".+")
class ServerPortfoliosITest {

  private static final String ALPHA_KEY = "mcp-portfolio-alpha";
  private static final String ALPHA_NAME = "MCP Portfolio Alpha";
  private static final String BETA_KEY = "mcp-portfolio-beta";
  private static final String BETA_NAME = "MCP Portfolio Beta";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

  @Test
  void should_search_paginate_and_filter_favorite_portfolios(@TempDir Path installation, @TempDir Path storage)
    throws IOException, InterruptedException {
    try (var server = LocalSonarQubeServer.start(installation)) {
      createPortfolios(server);

      try (var client = server.newClient(storage, "portfolios", true)) {
        var first = call(client, "list_portfolios", Map.of("q", "MCP Portfolio", "pageIndex", 1, "pageSize", 1));
        assertPortfolio(first, ALPHA_KEY, ALPHA_NAME, true);
        assertPaging(first, 1, 1, 2);

        var second = call(client, "list_portfolios", Map.of("q", "MCP Portfolio", "pageIndex", 2, "pageSize", 1));
        assertPortfolio(second, BETA_KEY, BETA_NAME, false);
        assertPaging(second, 2, 1, 2);

        var favorites = call(client, "list_portfolios", Map.of("favorite", true, "pageIndex", 1, "pageSize", 2));
        assertPortfolio(favorites, ALPHA_KEY, ALPHA_NAME, true);
        assertPaging(favorites, 1, 2, 1);

        var noMatch = call(client, "list_portfolios", Map.of("q", "unmatched-term", "pageIndex", 1, "pageSize", 2));
        assertThat(noMatch.getAsJsonArray("portfolios")).isEmpty();
        assertPaging(noMatch, 1, 2, 0);
      }
    }
  }

  private static void assertPortfolio(JsonObject response, String key, String name, boolean favorite) {
    assertThat(response.getAsJsonArray("portfolios")).singleElement().satisfies(entry -> {
      var portfolio = entry.getAsJsonObject();
      assertThat(portfolio.get("key").getAsString()).isEqualTo(key);
      assertThat(portfolio.get("name").getAsString()).isEqualTo(name);
      assertThat(portfolio.get("qualifier").getAsString()).isEqualTo("VW");
      assertThat(portfolio.get("visibility").getAsString()).isEqualTo("private");
      assertThat(portfolio.get("isFavorite").getAsBoolean()).isEqualTo(favorite);
    });
  }

  private static void assertPaging(JsonObject response, int pageIndex, int pageSize, int total) {
    var paging = response.getAsJsonObject("paging");
    assertThat(paging.get("pageIndex").getAsInt()).isEqualTo(pageIndex);
    assertThat(paging.get("pageSize").getAsInt()).isEqualTo(pageSize);
    assertThat(paging.get("total").getAsInt()).isEqualTo(total);
  }

  private static void createPortfolios(LocalSonarQubeServer server) throws IOException, InterruptedException {
    try (var http = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
      post(http, server, "/api/views/create", Map.of("name", ALPHA_NAME, "key", ALPHA_KEY, "visibility", "private"));
      post(http, server, "/api/views/create", Map.of("name", BETA_NAME, "key", BETA_KEY, "visibility", "private"));
      post(http, server, "/api/favorites/add", Map.of("component", ALPHA_KEY));
    }
  }

  private static void post(HttpClient http, LocalSonarQubeServer server, String path, Map<String, String> form)
    throws IOException, InterruptedException {
    var body = form.entrySet().stream()
      .map(field -> field.getKey() + "=" + URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8))
      .collect(Collectors.joining("&"));
    var request = HttpRequest.newBuilder(URI.create(server.url() + path)).timeout(REQUEST_TIMEOUT)
      .header("Authorization", "Bearer " + server.token())
      .header("Content-Type", "application/x-www-form-urlencoded")
      .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    var response = http.send(request, HttpResponse.BodyHandlers.discarding());
    assertThat(response.statusCode()).as("POST %s", path).isBetween(200, 299);
  }

}
