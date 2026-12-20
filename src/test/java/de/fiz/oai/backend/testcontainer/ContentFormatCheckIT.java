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
package de.fiz.oai.backend.testcontainer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.http.HttpStatus;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.mime.MultipartEntityBuilder;
import org.apache.http.entity.mime.content.StringBody;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/**
 * The container tests run with content.formatCheck=reject (fiz-oai-backend-es.properties). This
 * test shows that the mode is in effect, so that the other tests prove what they seem to prove:
 * that the fixtures (format definitions, stylesheets, records) match their formats.
 */
public class ContentFormatCheckIT extends BaseInstance {

    private static final String RADAR_NAMESPACE = "http://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset";

    @Test
    public void aContentThatDoesNotMatchItsFormatIsRefused() throws IOException {
        createFormatIfNotExisting("radar", "https://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/", RADAR_NAMESPACE);
        String template = new String(Files.readAllBytes(Paths.get("src/test/resources/radar-md-template.xml")), StandardCharsets.UTF_8);

        // the record as it is: accepted
        Assertions.assertEquals(HttpStatus.SC_OK, postItem("10.5072/formatcheck_1", template));

        // another namespace of the root element
        String otherNamespace = template.replace("xmlns:ns2=\"" + RADAR_NAMESPACE + "\"", "xmlns:ns2=\"" + RADAR_NAMESPACE + "/\"");
        Assertions.assertNotEquals(template, otherNamespace);
        Assertions.assertEquals(HttpStatus.SC_BAD_REQUEST, postItem("10.5072/formatcheck_2", otherNamespace));

        // no xsi:schemaLocation
        String noSchemaLocation = template.replaceFirst(" xsi:schemaLocation=\"[^\"]*\"", "");
        Assertions.assertNotEquals(template, noSchemaLocation);
        Assertions.assertEquals(HttpStatus.SC_BAD_REQUEST, postItem("10.5072/formatcheck_3", noSchemaLocation));

        // not well-formed: refused in every mode
        Assertions.assertEquals(HttpStatus.SC_BAD_REQUEST, postItem("10.5072/formatcheck_4", "<a>10.5072/formatcheck_4<b></a>"));
    }

    private int postItem(String identifier, String template) throws IOException {
        ObjectNode item = new ObjectMapper().createObjectNode();
        item.put("identifier", identifier);
        item.put("ingestFormat", "radar");
        item.putPOJO("tags", List.of("testtag"));

        MultipartEntityBuilder builder = MultipartEntityBuilder.create();
        builder.addPart("item", new StringBody(item.toString(), ContentType.APPLICATION_JSON));
        builder.addBinaryBody("content", template.replace("@@doi@@", identifier).getBytes(StandardCharsets.UTF_8));

        String url = "http://" + tomcatContainer.getHost() + ":" + tomcatContainer.getMappedPort(8080) + "/oai-backend/item/";
        try (CloseableHttpResponse response = getHttpResponse(new HttpPost(url), builder, HttpClientContext.create(), false)) {
            response.getEntity().getContent().readAllBytes();
            return response.getStatusLine().getStatusCode();
        }
    }

}
