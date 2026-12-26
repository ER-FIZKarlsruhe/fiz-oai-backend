/*
 * Copyright 2026 FIZ-Karlsruhe (https://www.fiz-karlsruhe.de/)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package de.fiz.oai.backend;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.fiz.oai.backend.utils.Configuration;
import jakarta.annotation.Priority;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.PathSegment;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;
import jakarta.ws.rs.ext.Provider;

/**
 * Requires a static API key in the {@value #HEADER} header on every request (O01).
 *
 * <ul>
 * <li>The <b>API key</b> ({@value #API_KEY_PROPERTY} or env {@value #API_KEY_ENV}) allows every
 * operation. It is meant for the admin scripts.</li>
 * <li>The optional <b>read API key</b> ({@value #READ_API_KEY_PROPERTY} or env
 * {@value #READ_API_KEY_ENV}) allows GET and HEAD only, and not on /info/configuration and /info/pool. It is meant for the provider, so a
 * compromised provider cannot change or delete backend data.</li>
 * </ul>
 *
 * The environment variable takes precedence over the property. Keys shorter than
 * {@value #MIN_KEY_LENGTH} characters are refused. Without any configured key the backend
 * rejects every request (fail closed). Only {@code GET /info/version}, used by the container
 * health check, is open. The filter runs before resource matching, so unauthenticated callers
 * cannot probe which paths or methods exist (no 404 or 405 before authentication).
 */
@Provider
@PreMatching
@Priority(Priorities.AUTHENTICATION)
public class ApiKeyFilter implements ContainerRequestFilter {

  public static final String HEADER = "X-API-Key";

  static final String API_KEY_PROPERTY = "security.apiKey";
  static final String READ_API_KEY_PROPERTY = "security.readApiKey";
  static final String API_KEY_ENV = "OAI_BACKEND_API_KEY";
  static final String READ_API_KEY_ENV = "OAI_BACKEND_READ_API_KEY";
  static final int MIN_KEY_LENGTH = 32;

  private static final Logger LOGGER = LoggerFactory.getLogger(ApiKeyFilter.class);

  private final byte[] apiKey;
  private final byte[] readApiKey;

  @Context
  private HttpServletRequest servletRequest;

  public ApiKeyFilter() {
    this(lookup(API_KEY_ENV, API_KEY_PROPERTY), lookup(READ_API_KEY_ENV, READ_API_KEY_PROPERTY));
  }

  ApiKeyFilter(String apiKey, String readApiKey) {
    this.apiKey = validKey(apiKey, API_KEY_PROPERTY, API_KEY_ENV);
    this.readApiKey = validKey(readApiKey, READ_API_KEY_PROPERTY, READ_API_KEY_ENV);
    if (this.apiKey == null && this.readApiKey == null) {
      LOGGER.error("No backend API key configured ({} / {}): every request except GET /info/version is rejected",
          API_KEY_ENV, API_KEY_PROPERTY);
    }
  }

  private static String lookup(String env, String property) {
    String value = System.getenv(env);
    if (value == null || value.isBlank()) {
      value = Configuration.getInstance().getProperty(property);
    }
    return value;
  }

  private static byte[] validKey(String key, String property, String env) {
    if (key == null || key.isBlank()) {
      return null;
    }
    key = key.trim();
    if (key.length() < MIN_KEY_LENGTH) {
      LOGGER.error("{} / {} is shorter than {} characters and is ignored; generate one with: openssl rand -hex 32",
          env, property, MIN_KEY_LENGTH);
      return null;
    }
    return key.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  public void filter(ContainerRequestContext request) {
    String method = request.getMethod();
    String path = request.getUriInfo().getPath();

    if (HttpMethod.GET.equals(method) && isHealthCheck(path)) {
      return;
    }

    if (apiKey == null && readApiKey == null) {
      abort(request, Status.SERVICE_UNAVAILABLE, "Backend API key not configured");
      return;
    }

    String presented = request.getHeaderString(HEADER);
    if (presented == null || presented.isEmpty()) {
      reject(request, Status.UNAUTHORIZED, "Missing API key", method, path);
      return;
    }

    byte[] presentedBytes = presented.getBytes(StandardCharsets.UTF_8);
    if (matches(apiKey, presentedBytes)) {
      return;
    }
    if (matches(readApiKey, presentedBytes)) {
      if (isAdminInfo(routedPath(request))) {
        reject(request, Status.FORBIDDEN, "Read API key cannot read the backend's configuration", method, path);
        return;
      }
      if (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method)) {
        return;
      }
      reject(request, Status.FORBIDDEN, "Read API key cannot change data", method, path);
      return;
    }
    reject(request, Status.UNAUTHORIZED, "Invalid API key", method, path);
  }

  private static boolean isHealthCheck(String path) {
    String normalized = path.startsWith("/") ? path.substring(1) : path;
    return normalized.equals("info/version");
  }

  /**
   * The path as the resource matching sees it: without matrix parameters and without empty
   * segments. Jersey removes matrix parameters before it matches a resource, so
   * {@code /info;x=1/configuration} reaches /info/configuration; a check on the path as it was
   * sent would not recognise it.
   */
  private static String routedPath(ContainerRequestContext request) {
    StringBuilder routed = new StringBuilder();
    for (PathSegment segment : request.getUriInfo().getPathSegments()) {
      String name = segment.getPath();
      if (name == null || name.isEmpty()) {
        continue;
      }
      if (routed.length() > 0) {
        routed.append('/');
      }
      routed.append(name);
    }
    return routed.toString();
  }

  /**
   * /info/configuration and /info/pool describe the installation; only the full key may read
   * them, and so it is for every other path below /info that is not named here.
   * /info/repository is what the oai-provider announces in its Identify response, so the read
   * key may read it.
   */
  private static boolean isAdminInfo(String path) {
    String normalized = path.startsWith("/") ? path.substring(1) : path;
    if (normalized.equals("info/version") || normalized.equals("info/repository")) {
      return false;
    }
    return normalized.equals("info") || normalized.startsWith("info/");
  }

  /** Constant-time comparison, so response timing does not reveal how much of a key matched. */
  private static boolean matches(byte[] expected, byte[] presented) {
    return expected != null && MessageDigest.isEqual(expected, presented);
  }

  private void reject(ContainerRequestContext request, Status status, String message, String method, String path) {
    String client = servletRequest != null ? servletRequest.getRemoteAddr() : "unknown";
    LOGGER.warn("{}: {} {} from {}", message, method, path, client);
    abort(request, status, message);
  }

  private static void abort(ContainerRequestContext request, Status status, String message) {
    Response.ResponseBuilder response = Response.status(status).type(MediaType.TEXT_PLAIN_TYPE).entity(message);
    if (status == Status.UNAUTHORIZED) {
      response.header("WWW-Authenticate", HEADER);
    }
    request.abortWith(response.build());
  }
}
