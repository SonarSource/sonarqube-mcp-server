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
package org.sonarsource.sonarqube.mcp.http;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.apache.hc.client5.http.async.methods.SimpleHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class HttpResponseTests {

  private static final String REQUEST_URL = "http://example.com/api";
  private static final String UNICODE_JSON = "{\"message\":\"café 中文 😀\",\"flows\":[{\"message\":\"variable ‘target’\"}]}";

  @ParameterizedTest
  @ValueSource(strings = {"application/json", "text/plain", "application/octet-stream"})
  void it_should_decode_utf8_when_charset_is_absent(String mimeType) {
    var response = SimpleHttpResponse.create(200);
    response.setBody(UNICODE_JSON.getBytes(StandardCharsets.UTF_8), ContentType.create(mimeType));

    assertThat(new HttpResponse(REQUEST_URL, response).bodyAsString()).isEqualTo(UNICODE_JSON);
  }

  @ParameterizedTest
  @ValueSource(strings = {"UTF-8", "UTF-16LE"})
  void it_should_honor_explicit_charset(String charsetName) {
    var charset = Charset.forName(charsetName);
    var response = SimpleHttpResponse.create(200);
    response.setBody(UNICODE_JSON.getBytes(charset), ContentType.create("application/json", charset));

    assertThat(new HttpResponse(REQUEST_URL, response).bodyAsString()).isEqualTo(UNICODE_JSON);
  }

  @Test
  void it_should_honor_explicit_latin1_charset() {
    var response = SimpleHttpResponse.create(200);
    response.setBody("café".getBytes(StandardCharsets.ISO_8859_1), ContentType.create("text/plain", StandardCharsets.ISO_8859_1));

    assertThat(new HttpResponse(REQUEST_URL, response).bodyAsString()).isEqualTo("café");
  }

  @Test
  void it_should_decode_utf8_without_content_type() {
    var response = SimpleHttpResponse.create(200);
    response.setBody(UNICODE_JSON.getBytes(StandardCharsets.UTF_8), null);

    assertThat(new HttpResponse(REQUEST_URL, response).bodyAsString()).isEqualTo(UNICODE_JSON);
  }

  @Test
  void it_should_preserve_text_backed_body() {
    var response = SimpleHttpResponse.create(200);
    var longUnicode = UNICODE_JSON.repeat(40);
    response.setBody(longUnicode, ContentType.create("application/json"));
    assertThat(response.getBody().isText()).isTrue();

    assertThat(new HttpResponse(REQUEST_URL, response).bodyAsString()).isEqualTo(longUnicode);
  }

  @Test
  void it_should_preserve_empty_body() {
    var response = SimpleHttpResponse.create(200);
    response.setBody(new byte[0], ContentType.create("application/json"));

    assertThat(new HttpResponse(REQUEST_URL, response).bodyAsString()).isEmpty();
  }

  @Test
  void it_should_preserve_absent_body() {
    var response = SimpleHttpResponse.create(204);

    assertThat(new HttpResponse(REQUEST_URL, response).bodyAsString()).isNull();
  }
}
