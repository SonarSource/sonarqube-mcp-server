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
package org.sonarsource.sonarqube.mcp.serverapi.hotspots;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sonarsource.sonarqube.mcp.http.HttpClientProvider;
import org.sonarsource.sonarqube.mcp.serverapi.EndpointParams;
import org.sonarsource.sonarqube.mcp.serverapi.ServerApiHelper;
import org.sonarsource.sonarqube.mcp.serverapi.exception.ClientErrorException;
import org.sonarsource.sonarqube.mcp.serverapi.exception.ForbiddenException;
import org.sonarsource.sonarqube.mcp.serverapi.exception.NotFoundException;
import org.sonarsource.sonarqube.mcp.serverapi.exception.ServerInternalErrorException;
import org.sonarsource.sonarqube.mcp.serverapi.exception.UnauthorizedException;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HotspotsApiTest {

  private static final String HOTSPOT_KEY = "AXJMFm6ERa2AinNL_0fP";
  private static final HotspotsApi.SearchParams SEARCH_PARAMS = new HotspotsApi.SearchParams(
    "my-project", null, null, null, null, null, null, null, null, null, null);

  @RegisterExtension
  static WireMockExtension sonarqubeMock = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  private HttpClientProvider httpClientProvider;
  private HotspotsApi hotspotsApi;

  @BeforeAll
  void init() {
    httpClientProvider = new HttpClientProvider("test");
    var helper = new ServerApiHelper(new EndpointParams(sonarqubeMock.baseUrl(), null, null, false), httpClientProvider.getHttpClient("token"));
    hotspotsApi = new HotspotsApi(helper);
  }

  @AfterAll
  void tearDown() {
    httpClientProvider.shutdown();
  }

  @BeforeEach
  void resetStubs() {
    sonarqubeMock.resetAll();
  }

  @ParameterizedTest
  @ValueSource(ints = {404, 410})
  void it_should_throw_not_available_when_search_returns_not_found_or_gone(int statusCode) {
    sonarqubeMock.stubFor(get(urlPathEqualTo(HotspotsApi.SEARCH_PATH)).willReturn(aResponse().withStatus(statusCode)));
    var exception = assertThrows(HotspotsNotAvailableException.class, () -> hotspotsApi.search(SEARCH_PARAMS));
    assertUnavailableCause(exception, statusCode);
    sonarqubeMock.verify(1, getRequestedFor(urlPathEqualTo(HotspotsApi.SEARCH_PATH)));
  }

  @ParameterizedTest
  @ValueSource(ints = {404, 410})
  void it_should_throw_not_available_when_show_returns_not_found_or_gone(int statusCode) {
    sonarqubeMock.stubFor(get(urlPathEqualTo(HotspotsApi.SHOW_PATH)).willReturn(aResponse().withStatus(statusCode)));
    var exception = assertThrows(HotspotsNotAvailableException.class, () -> hotspotsApi.show(HOTSPOT_KEY));
    assertUnavailableCause(exception, statusCode);
    sonarqubeMock.verify(1, getRequestedFor(urlPathEqualTo(HotspotsApi.SHOW_PATH)));
  }

  @ParameterizedTest
  @ValueSource(ints = {404, 410})
  void it_should_throw_not_available_when_change_status_returns_not_found_or_gone(int statusCode) {
    sonarqubeMock.stubFor(post(urlPathEqualTo(HotspotsApi.CHANGE_STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)));
    var exception = assertThrows(HotspotsNotAvailableException.class, () -> hotspotsApi.changeStatus(HOTSPOT_KEY, "TO_REVIEW", null, null));
    assertUnavailableCause(exception, statusCode);
    sonarqubeMock.verify(1, postRequestedFor(urlPathEqualTo(HotspotsApi.CHANGE_STATUS_PATH)));
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 405, 409, 429})
  void it_should_propagate_other_client_errors_unchanged(int statusCode) {
    sonarqubeMock.stubFor(get(urlPathEqualTo(HotspotsApi.SEARCH_PATH)).willReturn(aResponse().withStatus(statusCode)));
    var exception = assertThrows(ClientErrorException.class, () -> hotspotsApi.search(SEARCH_PARAMS));
    assertThat(exception.status()).isEqualTo(statusCode);
  }

  @Test
  void it_should_propagate_unauthorized_error_unchanged() {
    sonarqubeMock.stubFor(get(urlPathEqualTo(HotspotsApi.SHOW_PATH)).willReturn(aResponse().withStatus(401)));
    assertThrows(UnauthorizedException.class, () -> hotspotsApi.show(HOTSPOT_KEY));
  }

  @Test
  void it_should_propagate_forbidden_error_unchanged() {
    sonarqubeMock.stubFor(post(urlPathEqualTo(HotspotsApi.CHANGE_STATUS_PATH)).willReturn(aResponse().withStatus(403)));
    assertThrows(ForbiddenException.class, () -> hotspotsApi.changeStatus(HOTSPOT_KEY, "TO_REVIEW", null, null));
  }

  @Test
  void it_should_propagate_internal_server_error_unchanged() {
    sonarqubeMock.stubFor(get(urlPathEqualTo(HotspotsApi.SEARCH_PATH)).willReturn(aResponse().withStatus(500)));
    assertThrows(ServerInternalErrorException.class, () -> hotspotsApi.search(SEARCH_PARAMS));
  }

  private static void assertUnavailableCause(HotspotsNotAvailableException exception, int statusCode) {
    if (statusCode == 404) {
      assertThat(exception).hasCauseInstanceOf(NotFoundException.class);
    } else {
      assertThat(exception.getCause()).isInstanceOfSatisfying(ClientErrorException.class, cause -> assertThat(cause.status()).isEqualTo(410));
    }
  }

}
