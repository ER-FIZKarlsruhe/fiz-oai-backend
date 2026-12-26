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
package de.fiz.oai.backend.service.impl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import de.fiz.oai.backend.dao.DAOSet;
import de.fiz.oai.backend.models.Set;
import de.fiz.oai.backend.utils.XPathHelper;
import jakarta.ws.rs.BadRequestException;

/**
 * A set with an XPath rule that cannot be evaluated must not be stored: the rule is applied to
 * the content of every item that is written, and would make each of these writes fail.
 */
public class SetServiceImplTest {

  /** Expressions {@link XPathHelper#isTextValueMatching} cannot evaluate. */
  static final String[] UNUSABLE = { "//record[", "/record/type[text()='article'", "][", "//a/@", "count(//a)",
      "'text'", "1 + 1", "//a = 'b'", "unknown-function(//a)", "//a[unknown-function(.)]", "//a[$variable]",
      "//a[b = $variable]", "", "   ", "for $x in //a return $x" };

  static final String[] USABLE = { "/record/type[text()='article']", "qualifieddc[dc:type='magazine']",
      "collection/record[contains(leader, 'nam')]", "//marc:record/marc:leader", "//*[@xml:lang='de']",
      "/article/front/article-meta/contrib-group/contrib/name[normalize-space(surname)='Blume']",
      "//a | //b", "//a[count(b) > 1]", "//price[. = '$5']", "//price[contains(., \"US$\")]",
      "//undeclared:a" };

  private SetServiceImpl service;
  private DAOSet dao;

  @BeforeEach
  void setUp() {
    service = new SetServiceImpl();
    dao = mock(DAOSet.class);
    service.daoSet = dao;
  }

  private static Set set(Map<String, String> xPaths) {
    Set set = new Set();
    set.setSpec("articles");
    set.setName("Articles");
    set.setxPaths(xPaths);
    return set;
  }

  @Test
  void usableXPathsAreAccepted() throws Exception {
    for (String xPath : USABLE) {
      assertDoesNotThrow(() -> XPathHelper.validate(xPath), xPath);
    }
    Map<String, String> xPaths = new HashMap<>();
    for (int i = 0; i < USABLE.length; i++) {
      xPaths.put("format" + i, USABLE[i]);
    }
    service.create(set(xPaths));
    verify(dao).create(any());
  }

  @Test
  void setWithoutXPathsIsAccepted() throws Exception {
    service.create(set(null));
    service.create(set(new HashMap<>()));
  }

  @Test
  void unusableXPathIsRejectedOnCreate() throws Exception {
    for (String xPath : UNUSABLE) {
      Map<String, String> xPaths = new HashMap<>();
      xPaths.put("oai_dc", "/record/type");
      xPaths.put("marc", xPath);
      BadRequestException e = assertThrows(BadRequestException.class, () -> service.create(set(xPaths)), xPath);
      assertTrue(e.getMessage().contains("marc"), e.getMessage());
    }
    verify(dao, never()).create(any());
  }

  @Test
  void unusableXPathIsRejectedOnUpdate() throws Exception {
    when(dao.read("articles")).thenReturn(set(null));
    for (String xPath : UNUSABLE) {
      assertThrows(BadRequestException.class, () -> service.update(set(Map.of("oai_dc", xPath))), xPath);
    }
    verify(dao, never()).create(any());

    service.update(set(Map.of("oai_dc", "/record/type")));
    verify(dao).create(any());
  }

  @Test
  void nullXPathAndEmptyFormatAreRejected() {
    Map<String, String> nullXPath = new HashMap<>();
    nullXPath.put("oai_dc", null);
    assertThrows(BadRequestException.class, () -> service.create(set(nullXPath)));
    assertThrows(BadRequestException.class, () -> service.create(set(Map.of(" ", "/record"))));
  }

  /** What the check accepts must be what the evaluation can do, and the other way round. */
  @Test
  void validationAgreesWithTheEvaluation() throws Exception {
    // with an element "a", so that predicates on it are evaluated
    String content = "<record xmlns:dc='urn:dc' xmlns:marc='urn:marc'><type>article</type><a><b/></a></record>";
    for (String xPath : USABLE) {
      assertDoesNotThrow(() -> XPathHelper.isTextValueMatching(content, xPath), xPath);
    }
    for (String xPath : UNUSABLE) {
      if (xPath.isBlank()) {
        // the evaluation treats an empty expression as "no match"; it is still refused in a set
        assertFalse(XPathHelper.isTextValueMatching(content, xPath));
        continue;
      }
      assertThrows(Exception.class, () -> XPathHelper.isTextValueMatching(content, xPath), xPath);
    }
  }
}
