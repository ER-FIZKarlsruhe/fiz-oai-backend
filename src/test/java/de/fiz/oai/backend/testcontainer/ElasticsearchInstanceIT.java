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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.fiz.oai.backend.models.Item;
import de.fiz.oai.backend.models.SearchResult;
import org.apache.http.HttpStatus;
import org.apache.http.client.entity.EntityBuilder;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.entity.ContentType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assertions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;


public class ElasticsearchInstanceIT extends BaseInstance {


    @Test
    public void testReindexAll() throws IOException, InterruptedException {
        String template = new String(Files.readAllBytes(Paths.get("src/test/resources/radar-md-template.xml")));

        createFormatIfNotExisting("oai_dc", "http://www.openarchives.org/OAI/2.0/oai_dc.xsd", "http://www.openarchives.org/OAI/2.0/oai_dc/");
        createFormatIfNotExisting("radar", "https://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/", "http://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/");
        createFormatIfNotExisting("datacite", "https://schema.datacite.org/meta/kernel-4.0/metadata.xsd", "http://datacite.org/schema/kernel-4");

        createCrosswalkIfNotExisting("Radar2datacite", "radar", "datacite", "src/test/resources/RadarMD-v9.1-to-DataciteMD-v4_4.xslt");
        createCrosswalkIfNotExisting("Radar2OAI_DC_v09", "radar", "oai_dc", "src/test/resources/Radar2OAI_DC_v9.1.xsl");

        createSet("testset", "testset", "this is a testset", List.of("testtag"), HttpStatus.SC_OK);

        createItem("10.5072/38238", template, "testtag");

        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }

        checkItemsInIndex(1);
        String result = searchItems("radar", null,true, null);
        Assertions.assertTrue(result.contains("\"searchMark\":null"));
        Assertions.assertTrue(result.contains("\"total\":1,\"size\":1"));

        for(int i = 0; i <= 100; i++) {
            createItem("10.5072/38238_" + i, template, "testtag");
        }

        reindexElasticsearch("items2", null,HttpStatus.SC_OK);
        reindexElasticsearch("", "items2",HttpStatus.SC_OK);
        reindexElasticsearch("items3", null,HttpStatus.SC_OK);

        //Wait a bit, that ES has all documents in the index
        try {
            Thread.sleep(5000);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }

        checkItemsInIndex(102);

        int countSearchWithMarks = 1;
        result = searchItems("oai_dc" , null,false, null);
        SearchResult<Item> itemResult = convertStringToSearchResult(result);
        String searchMark = itemResult.getSearchMark();
        Assertions.assertTrue(searchMark != null);
        System.out.println("searchMark " + searchMark);

        while (searchMark != null) {
            countSearchWithMarks++;
            result = searchItems("oai_dc" , null,false, searchMark);
            itemResult = convertStringToSearchResult(result);
            searchMark = itemResult.getSearchMark();
            System.out.println("searchMark " + searchMark);
        }

        Assertions.assertEquals(2,countSearchWithMarks);

    }


    @Test
    public void testReindexCannotRunTwiceButCanRestart() throws Exception {


        createFormatIfNotExisting("oai_dc", "http://www.openarchives.org/OAI/2.0/oai_dc.xsd", "http://www.openarchives.org/OAI/2.0/oai_dc/");
        createFormatIfNotExisting("radar", "https://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/", "http://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/");
        createFormatIfNotExisting("datacite", "https://schema.datacite.org/meta/kernel-4.0/metadata.xsd", "http://datacite.org/schema/kernel-4");

        createCrosswalkIfNotExisting("Radar2datacite", "radar", "datacite", "src/test/resources/RadarMD-v9.1-to-DataciteMD-v4_4.xslt");
        createCrosswalkIfNotExisting("Radar2OAI_DC_v09", "radar", "oai_dc", "src/test/resources/Radar2OAI_DC_v9.1.xsl");

        createSet("testset", "testset", "this is a testset", List.of("testtag"), HttpStatus.SC_OK);

        // Widened well past the old 6000 so the reindex is still reliably in flight when we
        // check for the 409 conflict below, instead of racing to beat its own completion.
        createItems(20000);

        // start reindex
        Assertions.assertTrue(startReindex(HttpStatus.SC_OK, null));

        // wait until running
        awaitReindexHasStarted();

        // second start must fail
        Assertions.assertFalse(startReindex(HttpStatus.SC_CONFLICT, null));

        // conflict confirmed - stop the still-running reindex rather than waiting out the
        // full run of a now much larger item set. A stopped reindex drops its new index
        stopReindex(HttpStatus.SC_OK);
        awaitReindexFinished();

        // restart after stop
        Assertions.assertTrue(startReindex(HttpStatus.SC_OK, null));

        // wait until running
        awaitReindexHasStarted();

        //  wait until finished + verify
        waitForReindexAndVerifyES("items2");
    }


    @Test
    public void testReindexItem() throws IOException, InterruptedException {
        String template = new String(Files.readAllBytes(Paths.get("src/test/resources/radar-md-template.xml")));

        createFormatIfNotExisting("oai_dc", "http://www.openarchives.org/OAI/2.0/oai_dc.xsd", "http://www.openarchives.org/OAI/2.0/oai_dc/");
        createFormatIfNotExisting("radar", "https://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/", "http://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/");
        createFormatIfNotExisting("datacite", "https://schema.datacite.org/meta/kernel-4.0/metadata.xsd", "http://datacite.org/schema/kernel-4");

        createCrosswalkIfNotExisting("Radar2datacite", "radar", "datacite", "src/test/resources/RadarMD-v9.1-to-DataciteMD-v4_4.xslt");
        createCrosswalkIfNotExisting("Radar2OAI_DC_v09", "radar", "oai_dc", "src/test/resources/Radar2OAI_DC_v9.1.xsl");

        createSet("testset", "testset", "this is a testset", List.of("testtag"), HttpStatus.SC_OK);

        createItem("10.5072/11111", template, "testtag");

        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }

        checkItemsInIndex(1);
        String result = searchItems("radar",null, true, null);
        Assertions.assertTrue(result.contains("\"searchMark\":null"));

        //reindex item okay
        reindexItem("10.5072/11111", HttpStatus.SC_NO_CONTENT);

        //reindex item not found
        reindexItem("10.5072/11111fgdf8", HttpStatus.SC_NOT_FOUND);
    }


    SearchResult<Item> convertStringToSearchResult(String json) {
        ObjectMapper objectMapper = new ObjectMapper();
        JavaType type = objectMapper.getTypeFactory().constructParametricType(SearchResult.class, Item.class);
        SearchResult<Item> itemResult = null;
        try {
            itemResult = objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }

        return itemResult;
    }

    /**
     * O06: only backend indices (items<number>) that exist can be reindex targets. Before, any
     * existing index could be named, and stopping the reindex then deleted it.
     */
    @Test
    public void testReindexTargetMustBeAnExistingBackendIndex() throws Exception {
        Assertions.assertFalse(startReindex(HttpStatus.SC_BAD_REQUEST, "foreign-index"));
        Assertions.assertFalse(startReindex(HttpStatus.SC_BAD_REQUEST, "items"));
        Assertions.assertFalse(startReindex(HttpStatus.SC_BAD_REQUEST, "items999"));
    }

    /**
     * O06: stopping a reindex into an existing index must keep that index. Before, the stop path
     * dropped it, so stopping a reindex into the live index (items1) emptied the OAI interface.
     */
    @Test
    public void testStoppingAReindexIntoTheLiveIndexKeepsIt() throws Exception {
        createFormatIfNotExisting("oai_dc", "http://www.openarchives.org/OAI/2.0/oai_dc.xsd", "http://www.openarchives.org/OAI/2.0/oai_dc/");
        createFormatIfNotExisting("radar", "https://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/", "http://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/");
        createFormatIfNotExisting("datacite", "https://schema.datacite.org/meta/kernel-4.0/metadata.xsd", "http://datacite.org/schema/kernel-4");
        createCrosswalkIfNotExisting("Radar2datacite", "radar", "datacite", "src/test/resources/RadarMD-v9.1-to-DataciteMD-v4_4.xslt");
        createCrosswalkIfNotExisting("Radar2OAI_DC_v09", "radar", "oai_dc", "src/test/resources/Radar2OAI_DC_v9.1.xsl");
        createSet("testset", "testset", "this is a testset", List.of("testtag"), HttpStatus.SC_OK);

        createItems(20000);

        // Empty the live index, so the reindex into it has work to do and is still running
        // when it is stopped
        String esUrl = "http://localhost:" + ElasticsearchTestContainer.container.getMappedPort(9200) + "/";
        HttpPost deleteAll = new HttpPost(esUrl + "items1/_delete_by_query?refresh=true&conflicts=proceed");
        EntityBuilder query = EntityBuilder.create().setText("{\"query\":{\"match_all\":{}}}")
                .setContentType(ContentType.APPLICATION_JSON);
        try (CloseableHttpResponse response = getHttpResponse(deleteAll, query, HttpClientContext.create(), false)) {
            response.getEntity().getContent().readAllBytes();
            Assertions.assertEquals(HttpStatus.SC_OK, response.getStatusLine().getStatusCode());
        }

        Assertions.assertTrue(startReindex(HttpStatus.SC_OK, "items1"));
        awaitReindexHasStarted();
        stopReindex(HttpStatus.SC_OK);
        awaitReindexFinished();

        String indices = esGet(esUrl + "_cat/indices");
        String aliases = esGet(esUrl + "_cat/aliases");
        Assertions.assertTrue(indices.contains("items1"), "live index was dropped: " + indices);
        Assertions.assertTrue(aliases.contains("items items1"), "alias no longer points to items1: " + aliases);
    }

    private String esGet(String url) throws IOException {
        try (CloseableHttpResponse response = getHttpResponse(new HttpGet(url), EntityBuilder.create(), HttpClientContext.create(), false)) {
            return new String(response.getEntity().getContent().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

}
