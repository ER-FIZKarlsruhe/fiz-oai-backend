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

import java.io.IOException;
import java.io.StringReader;
import java.util.Iterator;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

public class XPathHelper {

  private static Logger LOGGER = LoggerFactory.getLogger(XPathHelper.class);

  /** Stands for the namespace of any prefix while an expression is only checked. */
  private static final String ANY_NAMESPACE = "urn:fiz-oai-backend:xpath-check";

  /** A string literal of XPath 1.0; it has no escapes. */
  private static final Pattern STRING_LITERAL = Pattern.compile("'[^']*'|\"[^\"]*\"");

  /**
   * Check that {@link #isTextValueMatching} can evaluate the expression: it must be valid XPath
   * 1.0 and select nodes. An expression that fails here would fail for every content it is
   * applied to, and with it every write of an item in that format.
   * <p>
   * The expression is compiled and evaluated once on an empty document, in the same way as
   * {@link #isTextValueMatching} does it, so it also finds an expression that is valid but has
   * no node-set as its result (e.g. {@code count(//a)}), an unknown function and a variable.
   * Every namespace prefix is accepted: which prefixes a content declares is not known here.
   *
   * @throws XPathExpressionException if the expression cannot be used
   */
  public static void validate(final String xPathStr) throws XPathExpressionException {
    if (StringUtils.isBlank(xPathStr)) {
      throw new XPathExpressionException("the expression is empty");
    }
    // A variable inside a predicate is only looked up when the predicate is evaluated, which the
    // empty document below never does. Outside of string literals, '$' can only start a variable.
    if (STRING_LITERAL.matcher(xPathStr).replaceAll("").contains("$")) {
      throw new XPathExpressionException("variables are not supported");
    }
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      Document doc = factory.newDocumentBuilder().newDocument();
      doc.appendChild(doc.createElement("x"));

      XPath xpath = XPathFactory.newInstance().newXPath();
      xpath.setNamespaceContext(new NamespaceContext() {
        public String getNamespaceURI(String prefix) {
          if (XMLConstants.XML_NS_PREFIX.equals(prefix)) {
            return XMLConstants.XML_NS_URI;
          }
          return XMLConstants.DEFAULT_NS_PREFIX.equals(prefix) ? XMLConstants.NULL_NS_URI : ANY_NAMESPACE;
        }

        public String getPrefix(String namespaceURI) {
          return null;
        }

        @SuppressWarnings("rawtypes")
        public Iterator getPrefixes(String namespaceURI) {
          return null;
        }
      });
      xpath.compile(xPathStr).evaluate(doc, XPathConstants.NODESET);
    } catch (ParserConfigurationException e) {
      throw new IllegalStateException("Cannot check the XPath expression", e);
    } catch (RuntimeException e) {
      // the XPath implementation reports some errors of an expression as runtime exceptions
      throw new XPathExpressionException(e);
    }
  }

  public static Boolean isTextValueMatching(final String contentStr, final String xPathStr) throws SAXException, XPathExpressionException {

    class NamespaceResolver implements NamespaceContext {
      //Store the source document to search the namespaces
      private Document sourceDocument;

      public NamespaceResolver(Document document) {
        sourceDocument = document;
      }

      //The lookup for the namespace uris is delegated to the stored document.
      public String getNamespaceURI(String prefix) {
        if (prefix.equals(XMLConstants.DEFAULT_NS_PREFIX)) {
          return sourceDocument.lookupNamespaceURI(null);
        }
        if (prefix.equals(XMLConstants.XML_NS_PREFIX)) {
          // always bound, and never declared in a document
          return XMLConstants.XML_NS_URI;
        }
        String namespace = sourceDocument.lookupNamespaceURI(prefix);
        // A content that does not declare the prefix has no node in that namespace: the
        // expression then selects nothing, instead of failing and with it the write of the item.
        return namespace != null ? namespace : ANY_NAMESPACE;
      }

      public String getPrefix(String namespaceURI) {
        return sourceDocument.lookupPrefix(namespaceURI);
      }

      @SuppressWarnings("rawtypes")
      public Iterator getPrefixes(String namespaceURI) {
        return null;
      }
    }

    if (!StringUtils.isBlank(contentStr) && !StringUtils.isBlank(xPathStr)) {
      try {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

        boolean useNamespaces = xPathStr.contains(":");
        factory.setNamespaceAware(useNamespaces);

        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(new InputSource(new StringReader(contentStr)));

        XPathFactory xpathfactory = XPathFactory.newInstance();
        XPath xpath = xpathfactory.newXPath();
        if (useNamespaces) {
          xpath.setNamespaceContext(new NamespaceResolver(doc));
        }

        XPathExpression expr = xpath.compile(xPathStr);
        Object result = expr.evaluate(doc, XPathConstants.NODESET);
        NodeList nodes = (NodeList) result;
        if (nodes.getLength() > 0) {
          return true;
        }

      } catch (ParserConfigurationException | IOException e) {
          LOGGER.error("Error during isTextValueMatching for xpath{}", xPathStr, e);
      }
    }
    return false;
  }

}
