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
package de.fiz.oai.backend.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.fiz.oai.backend.dao.DAOCrosswalk;
import de.fiz.oai.backend.exceptions.TransformationLimitException;
import de.fiz.oai.backend.models.Crosswalk;

/**
 * Pins the sandbox of the crosswalk XSLT processor and its time and output limits (O05). The
 * stylesheets come from the database, so a Saxon upgrade or a configuration change must not
 * silently give them file, network or environment access.
 */
public class TransformerServiceImplTest {

  private static final String XML = "<record><title>Fish &amp; Chips</title></record>";

  private TransformerServiceImpl service;
  private DAOCrosswalk dao;

  @TempDir
  Path tempDir;

  @BeforeEach
  void setUp() {
    service = new TransformerServiceImpl();
    dao = mock(DAOCrosswalk.class);
    service.daoCrosswalk = dao;
    service.setLimits(2_000, 100_000);
  }

  private String transform(String templateBody) throws IOException {
    return transformStylesheet("<xsl:stylesheet version='3.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'"
        + " xmlns:xs='http://www.w3.org/2001/XMLSchema' xmlns:f='urn:f'>" + templateBody + "</xsl:stylesheet>");
  }

  private String transformStylesheet(String stylesheet) throws IOException {
    String name = "cw" + System.nanoTime();
    Crosswalk crosswalk = new Crosswalk();
    crosswalk.setName(name);
    crosswalk.setXsltStylesheet(stylesheet);
    when(dao.read(name)).thenReturn(crosswalk);
    return service.transform(XML, name);
  }

  @Test
  void normalStylesheetWorks() throws Exception {
    String out = transform("<xsl:template match='/'><out><xsl:value-of select='record/title'/></out></xsl:template>");
    assertTrue(out.contains(">Fish &amp; Chips</out>"), out);
  }

  @Test
  void shippedRadarCrosswalksWorkWithTheLimitsInPlace() throws Exception {
    String record = resource("10.5072-38238.xml");
    for (String stylesheet : new String[] {"Radar2OAI_DC_v9.1.xsl", "RadarMD-v9.1-to-DataciteMD-v4_4.xslt"}) {
      String name = "radar" + System.nanoTime();
      Crosswalk crosswalk = new Crosswalk();
      crosswalk.setName(name);
      crosswalk.setXsltStylesheet(resource(stylesheet));
      when(dao.read(name)).thenReturn(crosswalk);

      String out = service.transform(record, name);
      assertTrue(out.contains("10.5072/38238") || out.contains("38238"), stylesheet + ": " + out);
    }
  }

  private static String resource(String name) throws IOException {
    try (var in = TransformerServiceImplTest.class.getClassLoader().getResourceAsStream(name)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  // ---- sandbox ------------------------------------------------------------------------------

  @Test
  void localFilesCannotBeRead() throws Exception {
    Path secret = tempDir.resolve("secret.txt");
    Files.writeString(secret, "SECRET-CONTENT", StandardCharsets.UTF_8);
    String uri = secret.toUri().toString();

    for (String expression : new String[] {"unparsed-text('" + uri + "')", "doc('" + uri + "')",
        "document('" + uri + "')", "unparsed-text-lines('" + uri + "')"}) {
      IOException e = assertThrows(IOException.class,
          () -> transform("<xsl:template match='/'><out><xsl:value-of select=\"" + expression + "\"/></out></xsl:template>"),
          expression);
      assertFalse(String.valueOf(e.getMessage()).contains("SECRET-CONTENT"));
    }
  }

  @Test
  void networkCannotBeAccessed() throws Exception {
    AtomicBoolean contacted = new AtomicBoolean();
    try (ServerSocket server = new ServerSocket(0)) {
      // answers every request, so the test fails instead of hanging if access were allowed
      Thread responder = new Thread(() -> {
        while (!server.isClosed()) {
          try (Socket socket = server.accept()) {
            contacted.set(true);
            socket.getOutputStream().write(
                "HTTP/1.0 200 OK\r\nContent-Type: text/plain\r\n\r\nLEAKED".getBytes(StandardCharsets.US_ASCII));
          } catch (IOException e) {
            return;
          }
        }
      });
      responder.setDaemon(true);
      responder.start();

      String url = "http://127.0.0.1:" + server.getLocalPort() + "/";
      for (String expression : new String[] {"unparsed-text('" + url + "')", "doc('" + url + "')"}) {
        assertThrows(IOException.class, () -> transform(
            "<xsl:template match='/'><out><xsl:value-of select=\"" + expression + "\"/></out></xsl:template>"), expression);
      }
    }
    assertFalse(contacted.get(), "the stylesheet reached the network");
  }

  @Test
  void filesCannotBeWritten() throws Exception {
    Path target = tempDir.resolve("written.xml");
    assertThrows(IOException.class, () -> transform("<xsl:template match='/'><xsl:result-document href='"
        + target.toUri() + "'><x/></xsl:result-document><out/></xsl:template>"));
    assertFalse(Files.exists(target));
  }

  @Test
  void externalStylesheetsCannotBeImported() throws Exception {
    Path imported = tempDir.resolve("imported.xsl");
    Files.writeString(imported, "<xsl:stylesheet version='3.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'/>");
    assertThrows(IOException.class, () -> transform("<xsl:import href='" + imported.toUri() + "'/>"
        + "<xsl:template match='/'><out/></xsl:template>"));
  }

  @Test
  void environmentVariablesAreNotVisible() throws Exception {
    String out = transform("<xsl:template match='/'><out><xsl:value-of select=\"environment-variable('PATH')\"/>"
        + "|<xsl:value-of select='count(available-environment-variables())'/></out></xsl:template>");
    assertTrue(out.contains(">|0</out>"), out);
  }

  // ---- limits -------------------------------------------------------------------------------

  @Test
  void infiniteRecursionFailsFast() {
    // The tracer that enables the time limit also disables tail-call optimisation, so infinite
    // recursion ends in Saxon's stack-overflow error instead of looping forever.
    for (String stylesheet : new String[] {
        "<xsl:template match='/'><out><xsl:call-template name='loop'><xsl:with-param name='i' select='0'/>"
            + "</xsl:call-template></out></xsl:template>"
            + "<xsl:template name='loop'><xsl:param name='i' as='xs:integer'/>"
            + "<xsl:call-template name='loop'><xsl:with-param name='i' select='$i + 1'/></xsl:call-template>"
            + "</xsl:template>",
        "<xsl:function name='f:loop' as='xs:integer'><xsl:param name='i' as='xs:integer'/>"
            + "<xsl:sequence select='f:loop($i + 1)'/></xsl:function>"
            + "<xsl:template match='/'><out><xsl:value-of select='f:loop(0)'/></out></xsl:template>"}) {
      long start = System.nanoTime();
      IOException e = assertThrows(IOException.class, () -> transform(stylesheet));
      long millis = (System.nanoTime() - start) / 1_000_000;
      assertTrue(e.getMessage().contains("time limit") || e.getMessage().contains("Too many nested"), e.getMessage());
      assertTrue(millis < 10_000, "took " + millis + " ms");
    }
  }

  @Test
  void exponentialFunctionRecursionIsStoppedByTheTimeLimit() {
    // shallow (depth 60) but 2^60 calls: only the time limit stops it
    long start = System.nanoTime();
    TransformationLimitException e = assertThrows(TransformationLimitException.class, () -> transform(
        "<xsl:function name='f:slow' as='xs:integer'><xsl:param name='n' as='xs:integer'/>"
            + "<xsl:sequence select='if ($n = 0) then 1 else f:slow($n - 1) + f:slow($n - 1)'/></xsl:function>"
            + "<xsl:template match='/'><out><xsl:value-of select='f:slow(60)'/></out></xsl:template>"));
    long millis = (System.nanoTime() - start) / 1_000_000;
    assertTrue(e.getMessage().contains("time limit"), e.getMessage());
    assertTrue(millis < 10_000, "took " + millis + " ms");
  }

  @Test
  void exponentialTemplateRecursionIsStoppedByTheTimeLimit() {
    IOException e = assertThrows(IOException.class, () -> transform(
        "<xsl:template match='/'><out><xsl:call-template name='slow'><xsl:with-param name='n' select='60'/>"
            + "</xsl:call-template></out></xsl:template>"
            + "<xsl:template name='slow'><xsl:param name='n' as='xs:integer'/>"
            + "<xsl:if test='$n &gt; 0'>"
            + "<xsl:call-template name='slow'><xsl:with-param name='n' select='$n - 1'/></xsl:call-template>"
            + "<xsl:call-template name='slow'><xsl:with-param name='n' select='$n - 1'/></xsl:call-template>"
            + "</xsl:if></xsl:template>"));
    assertTrue(e.getMessage().contains("time limit"), e.getMessage());
  }

  @Test
  void hugeOutputIsStoppedByTheOutputLimit() {
    TransformationLimitException e = assertThrows(TransformationLimitException.class, () -> transform(
        "<xsl:template match='/'><out><xsl:for-each select='1 to 100000000'><x/></xsl:for-each></out></xsl:template>"));
    assertTrue(e.getMessage().contains("output exceeded"), e.getMessage());
  }

  @Test
  void slowOutputIsStoppedByTheTimeLimit() {
    // no template or function recursion: only the deadline check on write can stop it
    service.setLimits(500, Long.MAX_VALUE);
    IOException e = assertThrows(IOException.class, () -> transform(
        "<xsl:template match='/'><out><xsl:for-each select='1 to 2000000000'><x/></xsl:for-each></out></xsl:template>"));
    assertTrue(e.getMessage().contains("time limit"), e.getMessage());
  }

  @Test
  void limitsApplyPerTransformation() throws Exception {
    service.setLimits(2_000, 1_000);
    // several small transformations in a row all succeed
    for (int i = 0; i < 20; i++) {
      assertEquals(-1, transform("<xsl:template match='/'><out/></xsl:template>").indexOf("error"));
    }
  }
}
