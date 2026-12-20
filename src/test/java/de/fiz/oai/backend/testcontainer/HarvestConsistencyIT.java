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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.http.HttpStatus;
import org.apache.http.client.entity.EntityBuilder;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpDelete;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.client.methods.HttpRequestBase;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.mime.MultipartEntityBuilder;
import org.apache.http.entity.mime.content.StringBody;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * An incremental harvester asks for everything changed since its last visit. These tests check
 * the cases in which it used to miss a change for good (OAI-PMH 2.7.1):
 * <ul>
 * <li>a record that has a datestamp but cannot be found yet,</li>
 * <li>a content that is removed without a new datestamp of the item,</li>
 * <li>items written while the search index is rebuilt.</li>
 * </ul>
 */
public class HarvestConsistencyIT extends BaseInstance {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * When a write returns, the item can be found, with the datestamp it has. No refresh of
     * the index and no waiting in between: Elasticsearch on its own shows a document only
     * after up to a second.
     */
    @Test
    public void testAWrittenItemCanBeFoundAtOnce() throws Exception {
        prepareFormatsAndCrosswalks();
        String template = radarTemplate();

        for (int i = 0; i < 5; i++) {
            String identifier = "10.5072/visible_" + i;
            createItemNoVerify(identifier, template, "testtag");

            String datestamp = readItem(identifier).path("datestamp").asText();
            Assertions.assertTrue(search("oai_dc", datestamp).contains(identifier),
                    "created item " + identifier + " is not found from its datestamp " + datestamp);
        }

        // The same for an update and for a deletion
        Thread.sleep(1100);
        updateItem("10.5072/visible_0", template, "testtag");
        String updated = readItem("10.5072/visible_0").path("datestamp").asText();
        Assertions.assertEquals(List.of("10.5072/visible_0"), search("oai_dc", updated));

        Thread.sleep(1100);
        deleteItem("10.5072/visible_1");
        String deleted = readItem("10.5072/visible_1").path("datestamp").asText();
        Assertions.assertTrue(deleted.compareTo(updated) > 0);
        Assertions.assertEquals(List.of("10.5072/visible_1"), search("oai_dc", deleted));
    }

    /**
     * Removing one content of an item changes the record: the item gets a new datestamp, and
     * it is no longer listed for the format that is gone.
     */
    @Test
    public void testDeletingAContentChangesTheItem() throws Exception {
        prepareFormatsAndCrosswalks();
        String identifier = "10.5072/content_delete";
        createItemNoVerify(identifier, radarTemplate(), "testtag");

        String created = readItem(identifier).path("datestamp").asText();
        Assertions.assertTrue(search("oai_dc", created).contains(identifier));
        Assertions.assertTrue(search("radar", created).contains(identifier));

        Thread.sleep(1100);
        deleteContent(identifier, "oai_dc");

        String afterDelete = readItem(identifier).path("datestamp").asText();
        Assertions.assertTrue(afterDelete.compareTo(created) > 0,
                "datestamp " + afterDelete + " is not later than " + created);
        Assertions.assertFalse(search("oai_dc", created).contains(identifier), "still listed for oai_dc");
        Assertions.assertEquals(List.of(identifier), search("radar", afterDelete));
        Assertions.assertEquals(List.of(identifier), search("datacite", afterDelete));

        JsonNode document = indexDocument(identifier);
        Assertions.assertEquals(afterDelete, document.path("_source").path("datestamp").asText());
        Assertions.assertFalse(document.path("_source").path("formats").toString().contains("oai_dc"));

        // Removing what is not there is no change
        Thread.sleep(1100);
        deleteContent(identifier, "oai_dc");
        Assertions.assertEquals(afterDelete, readItem(identifier).path("datestamp").asText());
    }

    /**
     * Items that are created, updated or deleted while the index is rebuilt are in the new
     * index afterwards, in the state of the database.
     */
    @Test
    public void testWritesDuringAReindexAreInTheNewIndex() throws Exception {
        prepareFormatsAndCrosswalks();
        String template = radarTemplate();

        int rounds = 12;
        for (int i = 0; i < rounds; i++) {
            createItemNoVerify("10.5072/reindex_update_" + i, template, "testtag");
            createItemNoVerify("10.5072/reindex_delete_" + i, template, "testtag");
        }
        // Enough items that the reindex is still running while the writes below are made
        createItems(6000);
        // The datestamps below have to differ from those of the creation
        Thread.sleep(1100);

        String indexBefore = indexDocument("10.5072/reindex_update_0").path("_index").asText();

        Assertions.assertTrue(startReindex(HttpStatus.SC_OK, null));
        awaitReindexHasStarted();

        List<String> written = new ArrayList<>();
        int roundsDuringReindex = 0;
        for (int i = 0; i < rounds; i++) {
            if (getReindexStatus().contains("FINISHED")) {
                break;
            }
            createItemNoVerify("10.5072/reindex_new_" + i, template, "testtag");
            updateItem("10.5072/reindex_update_" + i, template, "testtag");
            deleteItem("10.5072/reindex_delete_" + i);
            written.add("10.5072/reindex_new_" + i);
            written.add("10.5072/reindex_update_" + i);
            written.add("10.5072/reindex_delete_" + i);
            if (!getReindexStatus().contains("FINISHED")) {
                roundsDuringReindex++;
            }
            Thread.sleep(200);
        }
        Assertions.assertTrue(roundsDuringReindex > 0, "The reindex was over before anything was written: the test proves nothing");
        LOGGER.info("{} rounds of writes while the reindex was running", roundsDuringReindex);

        awaitReindexFinished();

        for (String identifier : written) {
            JsonNode item = readItem(identifier);
            JsonNode document = indexDocument(identifier);

            Assertions.assertNotEquals(indexBefore, document.path("_index").asText(), "the alias has not moved");
            Assertions.assertEquals(item.path("datestamp").asText(), document.path("_source").path("datestamp").asText(),
                    "datestamp of " + identifier + " in the new index");
            Assertions.assertEquals(identifier.contains("_delete_"), document.path("_source").path("deleteFlag").asBoolean(),
                    "deleteFlag of " + identifier + " in the new index");
        }
        Assertions.assertTrue(getReindexStatus().contains("Failed elements 0"), getReindexStatus());
    }

    /* ------------------------------------------------- helpers ------------------------------------------------- */

    private String backendUrl() {
        return "http://" + tomcatContainer.getHost() + ":" + tomcatContainer.getMappedPort(8080) + "/oai-backend";
    }

    private String radarTemplate() throws IOException {
        return new String(Files.readAllBytes(Paths.get("src/test/resources/radar-md-template.xml")), StandardCharsets.UTF_8);
    }

    private void prepareFormatsAndCrosswalks() throws IOException {
        createFormatIfNotExisting("oai_dc", "http://www.openarchives.org/OAI/2.0/oai_dc.xsd", "http://www.openarchives.org/OAI/2.0/oai_dc/");
        createFormatIfNotExisting("radar", "https://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/", "http://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset");
        createFormatIfNotExisting("datacite", "https://schema.datacite.org/meta/kernel-4.4/metadata.xsd", "http://datacite.org/schema/kernel-4");

        createCrosswalkIfNotExisting("Radar2datacite", "radar", "datacite", "src/test/resources/RadarMD-v9.1-to-DataciteMD-v4_4.xslt");
        createCrosswalkIfNotExisting("Radar2OAI_DC_v09", "radar", "oai_dc", "src/test/resources/Radar2OAI_DC_v9.1.xsl");

        createSet("testset", "testset", "this is a testset", List.of("testtag"), HttpStatus.SC_OK);
    }

    /** Sends the request and returns the body after checking the status. */
    private String execute(HttpRequestBase request, Object entityBuilder, int expectedStatus) throws IOException {
        try (CloseableHttpResponse response = getHttpResponse(request, entityBuilder, HttpClientContext.create(), false)) {
            String body = response.getEntity() == null ? ""
                    : new String(response.getEntity().getContent().readAllBytes(), StandardCharsets.UTF_8);
            Assertions.assertEquals(expectedStatus, response.getStatusLine().getStatusCode(),
                    request.getMethod() + " " + request.getURI() + ": " + body);
            return body;
        }
    }

    /** The identifiers of the items with this format and a datestamp from the given one on, as a harvester gets them. */
    private List<String> search(String format, String from) throws IOException {
        String url = backendUrl() + "/item?content=false&rows=1000&format=" + format
                + "&from=" + URLEncoder.encode(from, StandardCharsets.UTF_8);
        JsonNode result = MAPPER.readTree(execute(new HttpGet(url), null, HttpStatus.SC_OK));
        List<String> identifiers = new ArrayList<>();
        for (JsonNode item : result.path("data")) {
            identifiers.add(item.path("identifier").asText());
        }
        return identifiers;
    }

    /** The document of the item in the index the alias points to. A document is readable by its id without a refresh. */
    private JsonNode indexDocument(String identifier) throws IOException {
        String url = "http://localhost:" + ElasticsearchTestContainer.container.getMappedPort(9200) + "/items/_doc/"
                + URLEncoder.encode(identifier, StandardCharsets.UTF_8);
        return MAPPER.readTree(execute(new HttpGet(url), EntityBuilder.create(), HttpStatus.SC_OK));
    }

    private JsonNode readItem(String identifier) throws IOException {
        String url = backendUrl() + "/item/" + URLEncoder.encode(identifier, StandardCharsets.UTF_8);
        return MAPPER.readTree(execute(new HttpGet(url), null, HttpStatus.SC_OK));
    }

    private void updateItem(String identifier, String template, String tag) throws IOException {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("identifier", identifier);
        item.put("ingestFormat", "radar");
        item.putPOJO("tags", List.of(tag));

        MultipartEntityBuilder builder = MultipartEntityBuilder.create();
        builder.addPart("item", new StringBody(item.toString(), ContentType.APPLICATION_JSON));
        builder.addBinaryBody("content", template.replace("@@doi@@", identifier).getBytes(StandardCharsets.UTF_8));

        String url = backendUrl() + "/item/" + URLEncoder.encode(identifier, StandardCharsets.UTF_8);
        execute(new HttpPut(url), builder, HttpStatus.SC_OK);
    }

    private void deleteItem(String identifier) throws IOException {
        String url = backendUrl() + "/item/" + URLEncoder.encode(identifier, StandardCharsets.UTF_8);
        execute(new HttpDelete(url), null, HttpStatus.SC_NO_CONTENT);
    }

    private void deleteContent(String identifier, String format) throws IOException {
        String url = backendUrl() + "/content/" + URLEncoder.encode(identifier, StandardCharsets.UTF_8) + "/" + format;
        execute(new HttpDelete(url), null, HttpStatus.SC_NO_CONTENT);
    }

}
