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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.apache.hc.client5.http.async.methods.SimpleHttpResponse;

class HttpResponse implements HttpClient.Response {

  private final String requestUrl;
  private final SimpleHttpResponse response;

  public HttpResponse(String requestUrl, SimpleHttpResponse response) {
    this.requestUrl = requestUrl;
    this.response = response;
  }

  @Override
  public int code() {
    return response.getCode();
  }

  @Override
  public String bodyAsString() {
    var body = response.getBody();
    var type = response.getContentType();
    // HttpClient defaults to US-ASCII for a byte-backed entity with no charset. JSON uses UTF-8.
    if (body != null && body.isBytes() && type != null && type.getCharset() == null
      && (type.getMimeType().equals("application/json") || type.getMimeType().endsWith("+json"))) {
      return new String(body.getBodyBytes(), StandardCharsets.UTF_8);
    }
    var text = response.getBodyText();
    if (text != null) {
      return text;
    }
    var bytes = response.getBodyBytes();
    if (bytes != null) {
      return new String(bytes, StandardCharsets.UTF_8);
    }
    return null;
  }

  @Override
  public InputStream bodyAsStream() {
    return new ByteArrayInputStream(response.getBodyBytes());
  }

  @Override
  public void close() {
    // nothing to do
  }

  @Override
  public String url() {
    return requestUrl;
  }

}
