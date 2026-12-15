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

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.fiz.oai.backend.utils.Configuration;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;

/**
 * Limits the size of request bodies (O06). Multipart item uploads were read into memory without
 * any limit, so a few large requests could exhaust the heap.
 * <p>
 * A declared Content-Length above the limit is rejected at once with 413. Every body is also read
 * through a counting stream, so chunked requests without Content-Length cannot exceed the limit
 * either: reading past it throws {@link RequestEntityTooLargeException}, which
 * {@link FizOaiExceptionMapper} turns into 413.
 * <p>
 * The limit is {@value #MAX_BODY_BYTES_PROPERTY} in fiz-oai-backend.properties, in bytes, default
 * {@value #DEFAULT_MAX_BODY_BYTES} (10 MiB).
 */
@Provider
@PreMatching
@Priority(Priorities.AUTHENTICATION + 100)
public class RequestSizeLimitFilter implements ContainerRequestFilter {

  static final String MAX_BODY_BYTES_PROPERTY = "request.maxBodyBytes";
  static final long DEFAULT_MAX_BODY_BYTES = 10_485_760L;

  private static final Logger LOGGER = LoggerFactory.getLogger(RequestSizeLimitFilter.class);

  private final long maxBodyBytes;

  public RequestSizeLimitFilter() {
    this(parseLimit(Configuration.getInstance().getProperty(MAX_BODY_BYTES_PROPERTY)));
  }

  RequestSizeLimitFilter(long maxBodyBytes) {
    this.maxBodyBytes = maxBodyBytes;
  }

  private static long parseLimit(String value) {
    if (value == null || value.isBlank()) {
      return DEFAULT_MAX_BODY_BYTES;
    }
    try {
      long limit = Long.parseLong(value.trim());
      if (limit > 0) {
        return limit;
      }
    } catch (NumberFormatException e) {
      // fall through
    }
    LOGGER.error("Invalid {} '{}', using the default of {} bytes", MAX_BODY_BYTES_PROPERTY, value, DEFAULT_MAX_BODY_BYTES);
    return DEFAULT_MAX_BODY_BYTES;
  }

  @Override
  public void filter(ContainerRequestContext request) {
    String contentLength = request.getHeaderString(HttpHeaders.CONTENT_LENGTH);
    if (contentLength != null) {
      try {
        if (Long.parseLong(contentLength.trim()) > maxBodyBytes) {
          LOGGER.warn("Request body too large: {} {} with Content-Length {}", request.getMethod(),
              request.getUriInfo().getPath(), contentLength);
          request.abortWith(tooLarge(maxBodyBytes));
          return;
        }
      } catch (NumberFormatException e) {
        // an invalid header is left to the container; the stream below still limits the body
      }
    }
    request.setEntityStream(new LimitedInputStream(request.getEntityStream(), maxBodyBytes));
  }

  static Response tooLarge(long maxBodyBytes) {
    return Response.status(Response.Status.REQUEST_ENTITY_TOO_LARGE).type(MediaType.TEXT_PLAIN_TYPE)
        .entity("Request body larger than " + maxBodyBytes + " bytes").build();
  }

  /** Thrown when a request body exceeds the limit while it is read. */
  public static class RequestEntityTooLargeException extends IOException {
    private static final long serialVersionUID = 1L;
    private final long maxBodyBytes;

    RequestEntityTooLargeException(long maxBodyBytes) {
      super("Request body larger than " + maxBodyBytes + " bytes");
      this.maxBodyBytes = maxBodyBytes;
    }

    public long getMaxBodyBytes() {
      return maxBodyBytes;
    }
  }

  static class LimitedInputStream extends FilterInputStream {
    private final long limit;
    private long count;

    LimitedInputStream(InputStream in, long limit) {
      super(in);
      this.limit = limit;
    }

    private void checkLimit() throws RequestEntityTooLargeException {
      if (count > limit) {
        throw new RequestEntityTooLargeException(limit);
      }
    }

    @Override
    public int read() throws IOException {
      int b = super.read();
      if (b >= 0) {
        count++;
        checkLimit();
      }
      return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      int n = super.read(buffer, offset, length);
      if (n > 0) {
        count += n;
        checkLimit();
      }
      return n;
    }

    @Override
    public long skip(long n) throws IOException {
      long skipped = super.skip(n);
      count += skipped;
      checkLimit();
      return skipped;
    }

    @Override
    public boolean markSupported() {
      return false;
    }
  }
}
