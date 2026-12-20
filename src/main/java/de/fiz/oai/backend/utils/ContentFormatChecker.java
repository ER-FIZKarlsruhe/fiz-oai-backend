/*
 * Copyright 2025 FIZ Karlsruhe - Leibniz-Institut fuer Informationsinfrastruktur GmbH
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

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.fiz.oai.backend.models.Content;
import de.fiz.oai.backend.models.Format;
import jakarta.ws.rs.BadRequestException;

/**
 * Checks that a content is what its format announces.
 * <p>
 * OAI-PMH 3.4: the root element of the metadata part of a record declares the namespace of the
 * format, and an xsi:schemaLocation that names the schema announced in ListMetadataFormats.
 * The oai-provider delivers a content as it is stored, so this is the place to check it: when
 * a client sends it, and when a crosswalk has produced it.
 * <p>
 * The check is opt-in. The property {@value #MODE_PROPERTY} decides what happens with a content
 * that does not match:
 * <ul>
 * <li>{@code off} (default): namespace and schema location are not checked.</li>
 * <li>{@code warn}: it is stored, and the log names the problem.</li>
 * <li>{@code reject}: a content of a client is answered with 400, the result of a crosswalk is
 * not stored.</li>
 * </ul>
 * Independent of the property, a content must be well-formed XML: the services refuse such a
 * content of a client with {@link InputValidator#requireWellFormedXml}, and
 * {@link #acceptCrosswalkContent} refuses such a result of a crosswalk.
 */
public final class ContentFormatChecker {

    private static final Logger LOGGER = LoggerFactory.getLogger(ContentFormatChecker.class);

    public static final String MODE_PROPERTY = "content.formatCheck";

    public enum Mode {
        OFF, WARN, REJECT
    }

    private static final XMLInputFactory XML_INPUT_FACTORY = newXmlInputFactory();

    private ContentFormatChecker() {
    }

    private static XMLInputFactory newXmlInputFactory() {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        // content comes from clients: no DTDs, no external entities
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return factory;
    }

    /** The configured mode; off if the property is missing or holds an unknown value. */
    public static Mode getMode() {
        String configured = Configuration.getInstance().getProperty(MODE_PROPERTY, "off");
        if (configured != null) {
            for (Mode mode : Mode.values()) {
                if (mode.name().equalsIgnoreCase(configured.trim())) {
                    return mode;
                }
            }
        }
        LOGGER.warn("Unknown value of the property {}: {}. Using off.", MODE_PROPERTY, configured);
        return Mode.OFF;
    }

    /**
     * Check a content that a client sent against its format. That it is well-formed XML is
     * checked before, by the services, in every mode.
     *
     * @throws BadRequestException in mode reject, if the content does not match its format
     */
    public static void checkClientContent(Content content, Format format) {
        Mode mode = getMode();
        if (mode == Mode.OFF || content == null) {
            return;
        }
        List<String> problems = findProblems(content.getContent(), format);
        if (problems.isEmpty()) {
            return;
        }
        String message = describe(content, problems);
        if (mode == Mode.REJECT) {
            throw new BadRequestException(message);
        }
        LOGGER.warn(message);
    }

    /**
     * Check a content that a crosswalk produced. In every mode it must be well-formed XML; in the
     * modes warn and reject it is also compared with its format.
     *
     * @param format the target format of the crosswalk, or null if it is not defined
     * @return false if the content must not be stored (it is not well-formed XML, or mode reject
     *         and it does not match)
     */
    public static boolean acceptCrosswalkContent(Content content, Format format, String crosswalkName) {
        try {
            InputValidator.requireWellFormedXml(content.getContent(), "The result");
        } catch (BadRequestException e) {
            LOGGER.error("Result of the crosswalk {} for item {}, format {}: {} It is not stored.", crosswalkName,
                    content.getIdentifier(), content.getFormat(), e.getMessage());
            return false;
        }
        Mode mode = getMode();
        if (mode == Mode.OFF) {
            return true;
        }
        if (format == null) {
            LOGGER.warn("The target format {} of the crosswalk {} is not defined, so its result cannot be checked",
                    content.getFormat(), crosswalkName);
            return true;
        }
        List<String> problems = findProblems(content.getContent(), format);
        if (problems.isEmpty()) {
            return true;
        }
        String message = "Result of the crosswalk " + crosswalkName + ": " + describe(content, problems);
        if (mode == Mode.REJECT) {
            LOGGER.error("{} It is not stored.", message);
            return false;
        }
        LOGGER.warn(message);
        return true;
    }

    private static String describe(Content content, List<String> problems) {
        return "The content of item " + content.getIdentifier() + " does not match the format " + content.getFormat()
                + ": " + String.join("; ", problems) + ".";
    }

    /**
     * Compare the root element of a content with its format.
     *
     * @return what does not match, empty if the content is as the format announces it
     */
    public static List<String> findProblems(String xml, Format format) {
        List<String> problems = new ArrayList<>();
        if (StringUtils.isBlank(xml)) {
            problems.add("the content is empty");
            return problems;
        }

        String rootNamespace;
        String schemaLocation;
        XMLStreamReader reader = null;
        try {
            // XMLInputFactory is not guaranteed to be thread-safe while it creates a reader
            synchronized (XML_INPUT_FACTORY) {
                reader = XML_INPUT_FACTORY.createXMLStreamReader(new StringReader(xml));
            }
            while (reader.next() != XMLStreamConstants.START_ELEMENT) {
                // skip comments and processing instructions before the root element
            }
            rootNamespace = StringUtils.defaultString(reader.getNamespaceURI());
            schemaLocation = reader.getAttributeValue(XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI, "schemaLocation");
        } catch (XMLStreamException | RuntimeException e) {
            problems.add("the content is not well-formed XML (" + StringUtils.substringBefore(e.getMessage(), "\n") + ")");
            return problems;
        } finally {
            close(reader);
        }

        String expectedNamespace = StringUtils.trimToNull(format.getSchemaNamespace());
        String expectedSchema = StringUtils.trimToNull(format.getSchemaLocation());

        if (expectedNamespace != null && !expectedNamespace.equals(rootNamespace)) {
            problems.add("the root element has the namespace '" + rootNamespace + "' instead of '" + expectedNamespace + "'");
        }
        if (expectedNamespace != null && expectedSchema != null) {
            if (schemaLocation == null) {
                problems.add("the root element has no xsi:schemaLocation, expected '" + expectedNamespace + " "
                        + expectedSchema + "'");
            } else if (!namesSchema(schemaLocation, expectedNamespace, expectedSchema)) {
                problems.add("xsi:schemaLocation is '" + schemaLocation.trim() + "' and does not contain '"
                        + expectedNamespace + " " + expectedSchema + "'");
            }
        }
        return problems;
    }

    /** xsi:schemaLocation is a list of pairs: namespace, schema URL. */
    private static boolean namesSchema(String schemaLocation, String namespace, String schema) {
        String[] tokens = schemaLocation.trim().split("\\s+");
        for (int i = 0; i + 1 < tokens.length; i += 2) {
            if (namespace.equals(tokens[i]) && schema.equals(tokens[i + 1])) {
                return true;
            }
        }
        return false;
    }

    private static void close(XMLStreamReader reader) {
        if (reader != null) {
            try {
                reader.close();
            } catch (XMLStreamException e) {
                // nothing to release
            }
        }
    }

}
