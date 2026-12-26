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
package de.fiz.oai.backend.utils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import jakarta.ws.rs.BadRequestException;

public class InputValidatorTest {

  @Test
  public void datestampInTheIndexFormatIsAccepted() {
    assertDoesNotThrow(() -> InputValidator.requireDatestamp("2026-12-19T08:15:00Z"));
  }

  @Test
  public void missingDatestampIsAccepted() {
    assertDoesNotThrow(() -> InputValidator.requireDatestamp(null));
    assertDoesNotThrow(() -> InputValidator.requireDatestamp(""));
  }

  @Test
  public void otherDatestampsAreRejected() {
    for (String datestamp : new String[] { "2026-12-19", "2026-12-19T08:15:00.123Z", "2026-13-40T08:15:00Z",
        "2026-12-19T08:15:00Z</datestamp><x/>", "yesterday", " " }) {
      assertThrows(BadRequestException.class, () -> InputValidator.requireDatestamp(datestamp), datestamp);
    }
  }

  @Test
  public void wellFormedXmlIsAccepted() {
    assertDoesNotThrow(() -> InputValidator.requireWellFormedXml(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><a xmlns=\"urn:x\"><b>1 &amp; 2</b></a>", "Content"));
  }

  @Test
  public void malformedXmlIsRejected() {
    for (String xml : new String[] { null, "", "plain text", "<a><b></a>", "<a>1 & 2</a>", "<a/></metadata><x/>",
        "<a/><b/>" }) {
      assertThrows(BadRequestException.class, () -> InputValidator.requireWellFormedXml(xml, "Content"), xml);
    }
  }

  @Test
  public void xmlWithADoctypeIsRejected() {
    assertThrows(BadRequestException.class, () -> InputValidator.requireWellFormedXml(
        "<!DOCTYPE a [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><a>&e;</a>", "Content"));
  }

  @Test
  public void absoluteUrisAreAccepted() {
    assertDoesNotThrow(() -> InputValidator.requireAbsoluteUri("http://www.openarchives.org/OAI/2.0/oai_dc.xsd", "x"));
    assertDoesNotThrow(() -> InputValidator.requireAbsoluteUri("https://example.org/schema?a=1&b=2", "x"));
    assertDoesNotThrow(() -> InputValidator.requireAbsoluteUri("urn:example:ns", "x"));
  }

  @Test
  public void httpUrlsAreAccepted() {
    assertDoesNotThrow(() -> InputValidator.requireHttpUrl("http://www.openarchives.org/OAI/2.0/oai_dc.xsd", "x"));
    assertDoesNotThrow(() -> InputValidator.requireHttpUrl("HTTPS://example.org:8443/schema.xsd?a=1", "x"));
  }

  @Test
  public void otherValuesAreRejectedAsHttpUrl() {
    for (String value : new String[] { null, "", "schema.xsd", "//example.org/schema.xsd", "file:///etc/passwd",
        "ftp://example.org/schema.xsd", "urn:example:ns", "jar:http://example.org/a.jar!/schema.xsd", "http:schema.xsd",
        "http:///schema.xsd", "http://example.org/a b", "http://example.org/\"><x/>", "javascript:alert(1)" }) {
      assertThrows(BadRequestException.class, () -> InputValidator.requireHttpUrl(value, "x"), value);
    }
  }

  @Test
  public void otherValuesAreRejectedAsUri() {
    for (String value : new String[] { null, "", "schema.xsd", "http://example.org/a b",
        "http://example.org/\"><x/>" }) {
      assertThrows(BadRequestException.class, () -> InputValidator.requireAbsoluteUri(value, "x"), value);
    }
  }
}
