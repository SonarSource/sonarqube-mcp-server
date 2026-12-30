---
title: HTTP Transport and Authentication Architecture
description: How the HTTP and HTTPS transports authenticate requests, propagate tokens and filter tools.
---

# HTTP Transport and Authentication Architecture

## Table of Contents

1. [Overview](#overview)
2. [Architecture Components](components-and-token-propagation.md#architecture-components)
3. [Authentication Flow](authentication-flow.md#authentication-flow)
4. [Token Propagation](components-and-token-propagation.md#token-propagation)
5. [Per-Request Tool Filtering](tool-filtering.md#per-request-tool-filtering)
6. [Security Considerations](security.md#security-considerations)

## Overview

The SonarQube MCP Server supports three transport modes:

- **Stdio Transport** (Recommended for local development): Direct process communication (stdin/stdout)
- **HTTP Transport** (Not recommended): Unencrypted network communication
- **HTTPS Transport** (Recommended for production): Secure network-based communication with TLS encryption

This document focuses on the **HTTP/HTTPS Transport**. Authentication is automatic: existing header tokens are accepted, and complete trusted OAuth settings enable OAuth alongside tokens for SonarQube Cloud. SonarQube Server supports header tokens only; OAuth configuration targeting Server is rejected at startup. OAuth requires a public HTTPS endpoint; HTTP can be used behind a trusted TLS-terminating proxy.

## References

- [MCP Specification - HTTP Transport](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports)
- [MCP Specification - Authorization](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization)
- [Hosted MCP OAuth security design](https://github.com/SonarSource/sonarcloud-authentication/blob/2a4013861688c889d0eac06d16430c56e7589f86/docs/mcp-oauth-security-review-request.md), with the [60-second cache amendment](https://github.com/SonarSource/sonarcloud-authentication/pull/1792)
- [SC-59185](https://sonarsource.atlassian.net/browse/SC-59185)
- [MCP Java SDK Documentation](https://modelcontextprotocol.io/sdk/java/mcp-overview)
- [Jakarta Servlet Specification](https://jakarta.ee/specifications/servlet/)
