/*
 * Copyright 2026 FIZ Karlsruhe - Leibniz-Institut fuer Informationsinfrastruktur GmbH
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import de.fiz.oai.backend.exceptions.AlreadyExistsException;
import de.fiz.oai.backend.exceptions.NotFoundException;
import de.fiz.oai.backend.exceptions.TransformationLimitException;
import de.fiz.oai.backend.exceptions.UnknownFormatException;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.core.Response;

public class FizOaiExceptionMapperTest {

  private final FizOaiExceptionMapper mapper = new FizOaiExceptionMapper();

  @Test
  public void unexpectedExceptionsDoNotRevealTheirMessage() {
    Throwable t = new RuntimeException("wrapper",
        new IOException("Connection refused: cassandra-internal.example/10.0.1.33:9042"));

    Response response = mapper.toResponse(t);

    assertEquals(500, response.getStatus());
    String body = (String) response.getEntity();
    assertTrue(body.startsWith(FizOaiExceptionMapper.INTERNAL_ERROR_MESSAGE), body);
    assertFalse(body.contains("cassandra"), body);
    assertFalse(body.contains("10.0.1.33"), body);
    assertFalse(body.contains("Exception"), body);
  }

  @Test
  public void everyUnexpectedExceptionGetsItsOwnReference() {
    String first = (String) mapper.toResponse(new IllegalStateException("a")).getEntity();
    String second = (String) mapper.toResponse(new IllegalStateException("a")).getEntity();

    assertFalse(first.equals(second));
  }

  @Test
  public void theBackendsOwnExceptionsKeepTheirMessage() {
    Response notFound = mapper.toResponse(new NotFoundException("Item with id 1 was not found"));
    assertEquals(404, notFound.getStatus());
    assertEquals("Item with id 1 was not found", notFound.getEntity());

    Response conflict = mapper.toResponse(new AlreadyExistsException("item 1 already exists"));
    assertEquals(409, conflict.getStatus());
    assertEquals("item 1 already exists", conflict.getEntity());

    Response unknownFormat = mapper.toResponse(new UnknownFormatException("Cannot find a Format"));
    assertEquals(500, unknownFormat.getStatus());
    assertEquals("Cannot find a Format", unknownFormat.getEntity());

    Response limit = mapper.toResponse(new TransformationLimitException("Crosswalk x: time limit"));
    assertEquals(500, limit.getStatus());
    assertEquals("Crosswalk x: time limit", limit.getEntity());
  }

  @Test
  public void webApplicationExceptionsKeepTheirResponse() {
    assertEquals(400, mapper.toResponse(new BadRequestException("Invalid datestamp")).getStatus());
  }
}
