/*
 * Copyright 2019 FIZ Karlsruhe - Leibniz-Institut fuer Informationsinfrastruktur GmbH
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import de.fiz.oai.backend.models.Content;
import de.fiz.oai.backend.models.Format;
import jakarta.ws.rs.BadRequestException;

public class ContentFormatCheckerTest {

    private static final String DC_NS = "http://www.openarchives.org/OAI/2.0/oai_dc/";

    private static final String DC_XSD = "http://www.openarchives.org/OAI/2.0/oai_dc.xsd";

    @AfterEach
    public void resetMode() {
        Configuration.getInstance().getProperties().remove(ContentFormatChecker.MODE_PROPERTY);
    }

    @Test
    public void aContentThatDeclaresNamespaceAndSchemaOfItsFormatHasNoProblems() {
        assertEquals(List.of(), ContentFormatChecker.findProblems(oaiDc(DC_NS, DC_NS + " " + DC_XSD), oaiDcFormat()));
        // further pairs, line breaks, a declaration and a comment in front do not matter
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!-- generated -->\n"
                + oaiDc(DC_NS, "http://purl.org/dc/elements/1.1/ http://dublincore.org/dc.xsd\n   " + DC_NS + "\n " + DC_XSD);
        assertEquals(List.of(), ContentFormatChecker.findProblems(xml, oaiDcFormat()));
    }

    @Test
    public void anotherRootNamespaceIsAProblem() {
        List<String> problems = ContentFormatChecker.findProblems(
                oaiDc("http://example.org/other/", DC_NS + " " + DC_XSD), oaiDcFormat());

        assertEquals(1, problems.size(), problems.toString());
        assertTrue(problems.get(0).contains("namespace 'http://example.org/other/'"), problems.toString());
    }

    @Test
    public void aMissingOrDifferentSchemaLocationIsAProblem() {
        List<String> missing = ContentFormatChecker.findProblems(
                "<oai_dc:dc xmlns:oai_dc=\"" + DC_NS + "\"/>", oaiDcFormat());
        assertEquals(1, missing.size(), missing.toString());
        assertTrue(missing.get(0).contains("no xsi:schemaLocation"), missing.toString());

        // https instead of http, a relative URL, and the right URL for another namespace
        for (String schemaLocation : new String[] { DC_NS + " https://www.openarchives.org/OAI/2.0/oai_dc.xsd",
            DC_NS + " oai_dc.xsd", "http://example.org/other/ " + DC_XSD, DC_XSD }) {
            List<String> problems = ContentFormatChecker.findProblems(oaiDc(DC_NS, schemaLocation), oaiDcFormat());
            assertEquals(1, problems.size(), schemaLocation + ": " + problems);
            assertTrue(problems.get(0).contains("does not contain"), problems.toString());
        }
    }

    @Test
    public void brokenOrEmptyXmlIsAProblem() {
        assertFalse(ContentFormatChecker.findProblems("<a><b></a>".substring(0, 3) + "<", oaiDcFormat()).isEmpty());
        assertFalse(ContentFormatChecker.findProblems("no xml", oaiDcFormat()).isEmpty());
        assertFalse(ContentFormatChecker.findProblems("", oaiDcFormat()).isEmpty());
        assertFalse(ContentFormatChecker.findProblems(null, oaiDcFormat()).isEmpty());
    }

    @Test
    public void aDoctypeIsNotProcessed() {
        String xml = "<!DOCTYPE dc [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>" + oaiDc(DC_NS, DC_NS + " " + DC_XSD);

        // no exception and no access to the entity: the root element is still found or the content is refused
        assertDoesNotThrow(() -> ContentFormatChecker.findProblems(xml, oaiDcFormat()));
    }

    @Test
    public void aFormatWithoutSchemaValuesIsNotChecked() {
        Format format = new Format();
        format.setMetadataPrefix("free");

        assertEquals(List.of(), ContentFormatChecker.findProblems("<anything/>", format));
    }

    @Test
    public void theCheckIsOffByDefault() {
        assertEquals(ContentFormatChecker.Mode.OFF, ContentFormatChecker.getMode());

        assertDoesNotThrow(() -> ContentFormatChecker.checkClientContent(content("<wrong/>"), oaiDcFormat()));
        assertTrue(ContentFormatChecker.acceptCrosswalkContent(content("<wrong/>"), oaiDcFormat(), "walk"));
    }

    @Test
    public void theModeWarnStoresAContentThatDoesNotMatch() {
        Configuration.getInstance().setProperty(ContentFormatChecker.MODE_PROPERTY, "warn");

        assertDoesNotThrow(() -> ContentFormatChecker.checkClientContent(content("<wrong/>"), oaiDcFormat()));
        assertTrue(ContentFormatChecker.acceptCrosswalkContent(content("<wrong/>"), oaiDcFormat(), "walk"));
    }

    @Test
    public void theModeRejectRefusesAContentThatDoesNotMatch() {
        Configuration.getInstance().setProperty(ContentFormatChecker.MODE_PROPERTY, "reject");

        BadRequestException e = assertThrows(BadRequestException.class,
                () -> ContentFormatChecker.checkClientContent(content("<wrong/>"), oaiDcFormat()));
        assertTrue(e.getMessage().contains("id1") && e.getMessage().contains("oai_dc"), e.getMessage());
        assertFalse(ContentFormatChecker.acceptCrosswalkContent(content("<wrong/>"), oaiDcFormat(), "walk"));

        Content valid = content(oaiDc(DC_NS, DC_NS + " " + DC_XSD));
        assertDoesNotThrow(() -> ContentFormatChecker.checkClientContent(valid, oaiDcFormat()));
        assertTrue(ContentFormatChecker.acceptCrosswalkContent(valid, oaiDcFormat(), "walk"));
        // a crosswalk into a format that is not defined cannot be checked
        assertTrue(ContentFormatChecker.acceptCrosswalkContent(content("<wrong/>"), null, "walk"));
    }

    @Test
    public void theModeOffDoesNotCompareWithTheFormat() {
        Configuration.getInstance().setProperty(ContentFormatChecker.MODE_PROPERTY, "OFF");

        assertDoesNotThrow(() -> ContentFormatChecker.checkClientContent(content("<wrong/>"), oaiDcFormat()));
        assertTrue(ContentFormatChecker.acceptCrosswalkContent(content("<wrong/>"), oaiDcFormat(), "walk"));
    }

    @Test
    public void aCrosswalkResultThatIsNotWellFormedIsRefusedInEveryMode() {
        for (String mode : new String[] { null, "off", "warn", "reject" }) {
            if (mode == null) {
                Configuration.getInstance().getProperties().remove(ContentFormatChecker.MODE_PROPERTY);
            } else {
                Configuration.getInstance().setProperty(ContentFormatChecker.MODE_PROPERTY, mode);
            }
            for (String xml : new String[] { "no xml", "<a><b></a>", "<a/><b/>", "", "  ", null }) {
                assertFalse(ContentFormatChecker.acceptCrosswalkContent(content(xml), oaiDcFormat(), "walk"),
                        "mode " + mode + ", content " + xml);
                // also when the target format is not defined
                assertFalse(ContentFormatChecker.acceptCrosswalkContent(content(xml), null, "walk"),
                        "mode " + mode + ", content " + xml);
            }
        }
    }

    @Test
    public void anUnknownModeIsOff() {
        Configuration.getInstance().setProperty(ContentFormatChecker.MODE_PROPERTY, "strict");

        assertEquals(ContentFormatChecker.Mode.OFF, ContentFormatChecker.getMode());
    }

    private static String oaiDc(String namespace, String schemaLocation) {
        return "<oai_dc:dc xmlns:oai_dc=\"" + namespace + "\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:schemaLocation=\"" + schemaLocation
                + "\"><dc:title>Title</dc:title></oai_dc:dc>";
    }

    private static Format oaiDcFormat() {
        Format format = new Format();
        format.setMetadataPrefix("oai_dc");
        format.setSchemaNamespace(DC_NS);
        format.setSchemaLocation(DC_XSD);
        return format;
    }

    private static Content content(String xml) {
        Content content = new Content();
        content.setIdentifier("id1");
        content.setFormat("oai_dc");
        content.setContent(xml);
        return content;
    }

}
