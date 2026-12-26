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

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.text.ParseException;
import java.text.SimpleDateFormat;

import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import jakarta.ws.rs.BadRequestException;

/**
 * Checks for values that the oai-provider later writes into OAI-PMH responses. A value that
 * fails a check is rejected with HTTP 400 before anything is stored, so that one bad value
 * cannot make a whole response page malformed for harvesters.
 */
public final class InputValidator {

  private static final SAXParserFactory SAX_PARSER_FACTORY = createSaxParserFactory();

  private InputValidator() {
  }

  private static SAXParserFactory createSaxParserFactory() {
    try {
      SAXParserFactory factory = SAXParserFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      // The content is embedded in the provider's response, where a DOCTYPE is not allowed
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
      factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
      return factory;
    } catch (ParserConfigurationException | SAXException e) {
      throw new IllegalStateException("Cannot configure the XML parser", e);
    }
  }

  /**
   * A datestamp must have the format the search index and the provider use
   * ({@code yyyy-MM-dd'T'HH:mm:ss'Z'}). Null or empty is allowed: the backend then sets the
   * current time.
   */
  public static void requireDatestamp(String datestamp) {
    if (datestamp == null || datestamp.isEmpty()) {
      return;
    }
    SimpleDateFormat format = Configuration.getDateformat();
    format.setLenient(false);
    try {
      if (datestamp.equals(format.format(format.parse(datestamp)))) {
        return;
      }
    } catch (ParseException e) {
      // rejected below
    }
    throw new BadRequestException("Invalid datestamp, expected yyyy-MM-ddTHH:mm:ssZ");
  }

  /** The value must be well-formed XML without a DOCTYPE. */
  public static void requireWellFormedXml(String xml, String what) {
    if (xml == null || xml.isBlank()) {
      throw new BadRequestException(what + " cannot be empty!");
    }
    try {
      SAXParser parser;
      synchronized (SAX_PARSER_FACTORY) {
        parser = SAX_PARSER_FACTORY.newSAXParser();
      }
      parser.parse(new InputSource(new StringReader(xml)), new DefaultHandler());
    } catch (SAXException e) {
      throw new BadRequestException(what + " is not well-formed XML: " + e.getMessage());
    } catch (ParserConfigurationException | IOException e) {
      throw new IllegalStateException("Cannot check " + what, e);
    }
  }

  /** The value must be an absolute URI, e.g. a schema location or a namespace. */
  public static void requireAbsoluteUri(String value, String what) {
    try {
      if (value != null && new URI(value).isAbsolute()) {
        return;
      }
    } catch (URISyntaxException e) {
      // rejected below
    }
    throw new BadRequestException(what + " must be an absolute URI");
  }

  /**
   * The value must be an http or https URL with a host, e.g. the location of a schema. Harvesters
   * fetch that location; a file: URL or another scheme has no place there.
   */
  public static void requireHttpUrl(String value, String what) {
    try {
      if (value != null) {
        URI uri = new URI(value);
        String scheme = uri.getScheme();
        if (("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) && uri.getHost() != null
            && !uri.getHost().isEmpty()) {
          return;
        }
      }
    } catch (URISyntaxException e) {
      // rejected below
    }
    throw new BadRequestException(what + " must be an http or https URL");
  }
}
