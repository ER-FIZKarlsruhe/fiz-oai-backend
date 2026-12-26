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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import de.fiz.oai.backend.dao.DAOContent;
import de.fiz.oai.backend.dao.DAOSet;
import de.fiz.oai.backend.models.Content;
import de.fiz.oai.backend.models.Item;
import de.fiz.oai.backend.models.Set;

/**
 * A set that an earlier version stored with an XPath rule that cannot be evaluated must not make
 * the write or the reindex of an item fail: the rule matches nothing.
 */
public class ItemServiceImplSetRulesTest {

  private static final String ID = "10.5072/1";

  private ItemServiceImpl service;
  private DAOSet daoSet;
  private DAOContent daoContent;

  @BeforeEach
  void setUp() throws IOException {
    service = new ItemServiceImpl();
    daoSet = mock(DAOSet.class);
    daoContent = mock(DAOContent.class);
    service.daoSet = daoSet;
    service.daoContent = daoContent;
    contents(content("oai_dc", "<record xmlns:dc='urn:dc'><type>article</type></record>"));
  }

  private void contents(Content... contents) throws IOException {
    when(daoContent.readFormats(ID)).thenReturn(List.of(contents));
  }

  private static Content content(String format, String xml) {
    Content content = new Content();
    content.setIdentifier(ID);
    content.setFormat(format);
    content.setContent(xml);
    return content;
  }

  private static Set set(String spec, Map<String, String> xPaths, String... tags) {
    Set set = new Set();
    set.setSpec(spec);
    set.setName(spec);
    set.setxPaths(xPaths);
    set.setTags(List.of(tags));
    return set;
  }

  private List<String> setsOfItem(String... tags) throws IOException {
    Item item = new Item();
    item.setIdentifier(ID);
    item.setTags(List.of(tags));
    service.addFormatsAndSets(item);
    return item.getSets();
  }

  @Test
  void failingRulesMatchNothingAndTheOthersStillApply() throws Exception {
    when(daoSet.readAll()).thenReturn(List.of(
        set("articles", Map.of("oai_dc", "/record/type[text()='article']")),
        set("syntax", Map.of("oai_dc", "/record/type[")),
        set("number", Map.of("oai_dc", "count(//type)")),
        set("variable", Map.of("oai_dc", "//type[. = $x]")),
        set("function", Map.of("oai_dc", "//type[unknown-function(.)]")),
        set("books", Map.of("oai_dc", "/record/type[text()='book']"))));

    assertEquals(List.of("articles"), setsOfItem());
    // also the second time, when the rules are not reported again
    assertEquals(List.of("articles"), setsOfItem());
  }

  @Test
  void aSetWithAFailingRuleKeepsItsMembersByTagAndByItsOtherRules() throws Exception {
    contents(content("oai_dc", "<record><type>article</type></record>"), content("marc", "<collection><record/></collection>"));
    when(daoSet.readAll()).thenReturn(List.of(
        set("tagged", Map.of("oai_dc", "/record/type["), "tag1"),
        set("other", Map.of("oai_dc", "/record/type[", "marc", "collection/record")),
        set("none", Map.of("oai_dc", "/record/type["), "tag2")));

    assertEquals(new HashSet<>(List.of("tagged", "other")), new HashSet<>(setsOfItem("tag1")));
  }

  /** Not the rule's fault: the write fails as before, so that the content is noticed. */
  @Test
  void contentThatIsNotWellFormedStillFails() throws Exception {
    contents(content("oai_dc", "<record><type>article</record>"));
    when(daoSet.readAll()).thenReturn(List.of(set("articles", Map.of("oai_dc", "/record/type"))));

    assertThrows(IOException.class, () -> setsOfItem());
  }
}
