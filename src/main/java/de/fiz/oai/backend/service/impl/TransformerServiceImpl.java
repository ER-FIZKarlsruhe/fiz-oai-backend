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
package de.fiz.oai.backend.service.impl;

import java.io.FilterWriter;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;
import javax.xml.XMLConstants;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXTransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import jakarta.inject.Singleton;
import org.jvnet.hk2.annotations.Service;

import de.fiz.oai.backend.dao.DAOCrosswalk;
import de.fiz.oai.backend.exceptions.TransformationLimitException;
import de.fiz.oai.backend.models.Crosswalk;
import de.fiz.oai.backend.service.TransformerService;
import de.fiz.oai.backend.utils.Configuration;
import net.sf.saxon.Controller;
import net.sf.saxon.TransformerFactoryImpl;
import net.sf.saxon.expr.XPathContext;
import net.sf.saxon.jaxp.StreamingTransformerImpl;
import net.sf.saxon.jaxp.TransformerImpl;
import net.sf.saxon.lib.FeatureKeys;
import net.sf.saxon.lib.TraceListener;
import net.sf.saxon.trace.Traceable;
import net.sf.saxon.trace.TimingCodeInjector;

/** Crosswalk transformations. */
@Service
@Singleton
public class TransformerServiceImpl implements TransformerService {

    /** Logger. */
    private static final Log LOGGER = LogFactory.getLog(TransformerServiceImpl.class);

    @Inject
    DAOCrosswalk daoCrosswalk;

    /** TransformerFactory for XSLT transforming. */
    private SAXTransformerFactory saxTransformerFactory;

    /** Compiled stylesheets per crosswalk name. Compiling is the expensive part; creating a Transformer from an
     *  already-compiled Templates via newTransformer() is cheap, so no pooling of Transformer instances is needed. */
    private final ConcurrentMap<String, Templates> templatesCache = new ConcurrentHashMap<>();

    static final String TIMEOUT_PROPERTY = "crosswalk.transformTimeoutMillis";
    static final String MAX_OUTPUT_PROPERTY = "crosswalk.maxOutputChars";
    static final long DEFAULT_TIMEOUT_MILLIS = 10_000;
    static final long DEFAULT_MAX_OUTPUT_CHARS = 10_000_000;

    /** Wall-clock limit for one transformation (O05). */
    private long timeoutMillis;

    /** Maximum number of characters one transformation may produce (O05). */
    private long maxOutputChars;

    public TransformerServiceImpl() {
        LOGGER.info("Initialize TransformerFactory for XSLT 3.0 (Saxon 12) ...");

        setLimits(readLimit(TIMEOUT_PROPERTY, DEFAULT_TIMEOUT_MILLIS), readLimit(MAX_OUTPUT_PROPERTY, DEFAULT_MAX_OUTPUT_CHARS));

        // Create transformerFactory as singleton using explicit Saxon implementation.
        TransformerFactoryImpl tf = new TransformerFactoryImpl();

        // Crosswalk stylesheets come from the database. Wrap every template and function body in
        // a tracer, so a DeadlineTraceListener can stop runaway recursion (O05). Saxon-HE has no
        // other way to interrupt a running transformation. Only component bodies are wrapped,
        // not every instruction, so the overhead is small.
        tf.getConfiguration().getDefaultXsltCompilerInfo().setCodeInjector(new TimingCodeInjector());

        try {
            // Harden against XXE: disable both general and parameter external entities on the
            // underlying SAX parser, and forbid external DTD / stylesheet access via the
            // standard JAXP attributes (same pattern used for SchemaFactory/Validator elsewhere).
            tf.setAttribute(
                    FeatureKeys.XML_PARSER_FEATURE + "http://xml.org/sax/features/external-general-entities", false);
            tf.setAttribute(
                    FeatureKeys.XML_PARSER_FEATURE + "http://xml.org/sax/features/external-parameter-entities", false);
            tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");

            if (tf.getFeature(SAXTransformerFactory.FEATURE)) {
                saxTransformerFactory = (SAXTransformerFactory) tf;
            } else {
                LOGGER.error("Couldn't instantiate a SAXTransformerFactory.");
                throw new RuntimeException("Couldn't instantiate a SAXTransformerFactory.");
            }
        } catch (TransformerConfigurationException e) {
            LOGGER.error(e.getMessage(), e);
            throw new RuntimeException(e);
        }

        assert saxTransformerFactory != null;
    }

    /** Sets the limits for each transformation; also used by tests. */
    void setLimits(long timeoutMillis, long maxOutputChars) {
        this.timeoutMillis = timeoutMillis;
        this.maxOutputChars = maxOutputChars;
    }

    private long readLimit(String property, long defaultValue) {
        String value = Configuration.getInstance().getProperty(property);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            long limit = Long.parseLong(value.trim());
            if (limit > 0) {
                return limit;
            }
        } catch (NumberFormatException e) {
            // fall through
        }
        LOGGER.error("Invalid " + property + " '" + value + "', using the default " + defaultValue);
        return defaultValue;
    }

    /**
     * Transforms with the crosswalk's stylesheet. The transformation is stopped with an IOException
     * when it runs longer than {@value #TIMEOUT_PROPERTY} or produces more than
     * {@value #MAX_OUTPUT_PROPERTY} characters (O05). The time limit is checked whenever a template
     * or function is entered and whenever output is written, so it catches runaway recursion and
     * runaway output, but not a single long-running XPath expression that does neither.
     */
    @Override
    public String transform(String xml, String name) throws IOException {
        Templates templates = getTemplates(name);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);

        try (StringReader xmlReader = new StringReader(xml);
             StringWriter stringWriter = new StringWriter();
             LimitedWriter writer = new LimitedWriter(stringWriter, maxOutputChars, deadline, timeoutMillis)) {

            Transformer transformer = templates.newTransformer();
            setTraceListener(transformer, new DeadlineTraceListener(deadline, timeoutMillis));
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            transformer.setOutputProperty(OutputKeys.METHOD, "xml");
            transformer.setOutputProperty(OutputKeys.ENCODING, StandardCharsets.UTF_8.name());

            // Standard JAXP indent property (works in Saxon-HE)
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");

            final StreamResult result = new StreamResult(writer);
            final StreamSource source = new StreamSource(xmlReader);
            // do the transformation
            transformer.transform(source, result);
            writer.flush();

            return stringWriter.toString();
        } catch (TransformerException | RuntimeException e) {
            // Saxon may wrap the limit exception in its own exception types
            int index = ExceptionUtils.indexOfType(e, LimitExceeded.class);
            if (index >= 0) {
                String message = "Crosswalk " + name + ": " + ExceptionUtils.getThrowableList(e).get(index).getMessage();
                LOGGER.warn(message);
                throw new TransformationLimitException(message);
            }
            if (e instanceof RuntimeException) {
                throw (RuntimeException) e;
            }
            throw new IOException(e);
        }
    }

    private static void setTraceListener(Transformer transformer, TraceListener listener) {
        Controller controller;
        if (transformer instanceof TransformerImpl) {
            controller = ((TransformerImpl) transformer).getUnderlyingController();
        } else if (transformer instanceof StreamingTransformerImpl) {
            controller = ((StreamingTransformerImpl) transformer).getUnderlyingController();
        } else {
            throw new IllegalStateException("Unexpected Transformer " + transformer.getClass().getName());
        }
        controller.setTraceListener(listener);
    }

    /** Thrown inside Saxon when a limit is exceeded; transform() turns it into a TransformationLimitException. */
    private static final class LimitExceeded extends RuntimeException {
        private static final long serialVersionUID = 1L;

        LimitExceeded(String message) {
            super(message);
        }
    }

    private static void checkDeadline(long deadline, long timeoutMillis) {
        if (System.nanoTime() - deadline > 0) {
            throw new LimitExceeded("transformation exceeded the time limit of " + timeoutMillis + " ms");
        }
    }

    /** Checks the deadline whenever a template or function body is entered (see TimingCodeInjector). */
    private static final class DeadlineTraceListener implements TraceListener {
        private final long deadline;
        private final long timeoutMillis;

        DeadlineTraceListener(long deadline, long timeoutMillis) {
            this.deadline = deadline;
            this.timeoutMillis = timeoutMillis;
        }

        @Override
        public void enter(Traceable instruction, Map<String, Object> properties, XPathContext context) {
            checkDeadline(deadline, timeoutMillis);
        }
    }

    /** Limits the output size and checks the deadline on every write. */
    private static final class LimitedWriter extends FilterWriter {
        private final long maxChars;
        private final long deadline;
        private final long timeoutMillis;
        private long count;

        LimitedWriter(Writer out, long maxChars, long deadline, long timeoutMillis) {
            super(out);
            this.maxChars = maxChars;
            this.deadline = deadline;
            this.timeoutMillis = timeoutMillis;
        }

        private void written(long chars) {
            count += chars;
            if (count > maxChars) {
                throw new LimitExceeded("transformation output exceeded the limit of " + maxChars + " characters");
            }
            checkDeadline(deadline, timeoutMillis);
        }

        @Override
        public void write(int c) throws IOException {
            written(1);
            super.write(c);
        }

        @Override
        public void write(char[] buffer, int offset, int length) throws IOException {
            written(length);
            super.write(buffer, offset, length);
        }

        @Override
        public void write(String str, int offset, int length) throws IOException {
            written(length);
            super.write(str, offset, length);
        }
    }

    /** Returns the compiled stylesheet for the given crosswalk, compiling and caching it on first use. */
    private Templates getTemplates(String name) throws IOException {
        try {
            return templatesCache.computeIfAbsent(name, this::compileTemplates);
        } catch (RuntimeException e) {
            if (e.getCause() instanceof IOException) {
                throw (IOException) e.getCause();
            }
            throw new IOException(e);
        }
    }

    private Templates compileTemplates(String name) {
        try {
            Crosswalk crosswalk = daoCrosswalk.read(name);
            if (crosswalk == null) {
                throw new RuntimeException("Couldn't find crosswalk for name " + name);
            }

            try (StringReader reader = new StringReader(crosswalk.getXsltStylesheet())) {
                StreamSource xslSource = new StreamSource(reader);
                LOGGER.info("Compiling stylesheet for crosswalk " + name);
                return saxTransformerFactory.newTemplates(xslSource);
            }
        } catch (TransformerConfigurationException | IOException e) {
            throw new RuntimeException(e);
        }
    }

    /** ${@inheritDoc} */
    @Override
    public void updateTransformer(String key) throws Exception {
        // Drop the cached compiled stylesheet so a fresh one is compiled on next use
        this.templatesCache.remove(key);
    }

    @Override
    public String info() {
        StringBuilder buf = new StringBuilder("TransformerService\n")
                .append("cached stylesheets: ").append(templatesCache.size()).append("\n");
        for (String key : templatesCache.keySet()) {
            buf.append("  ").append(key).append("\n");
        }

        return buf.toString();
    }
}
