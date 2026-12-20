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
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * What an OAI-PMH harvest needs from the item search and from /info/repository, against a real
 * Elasticsearch and Cassandra: paging returns every item exactly once (OAI-PMH 3.5), also when
 * the last item of a page changes before the next page is read (3.5.1, finding C-09), and the
 * earliest datestamp is a lower bound of all datestamps (4.2, finding C-12).
 */
public class ItemPagingIT extends BaseInstance {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String ID_PREFIX = "10.5072/paging_";

    /** One page of an item search: the items in the order the backend returned them. */
    private static final class Page {
        final List<String> identifiers = new ArrayList<>();
        final List<String> datestamps = new ArrayList<>();
        long total;
        int size;
        String searchMark;
    }

    @Test
    public void testPagingReturnsEveryItemExactlyOnce() throws Exception {
        prepareFormatsAndCrosswalks();
        String template = radarTemplate();

        // 25 items in pages of 10: two full pages and a last one that is not full
        Set<String> created = new TreeSet<>();
        for (int i = 0; i < 25; i++) {
            String identifier = ID_PREFIX + String.format("%03d", i);
            createItem(identifier, template, "testtag");
            created.add(identifier);
        }
        refreshIndex();

        List<String> harvestedIds = new ArrayList<>();
        List<String> harvestedDatestamps = new ArrayList<>();
        List<Integer> pageSizes = new ArrayList<>();

        String searchMark = null;
        do {
            Page page = searchPage(10, searchMark);
            Assertions.assertEquals(25, page.total, "total of page " + (pageSizes.size() + 1));
            Assertions.assertEquals(page.identifiers.size(), page.size, "size of page " + (pageSizes.size() + 1));
            harvestedIds.addAll(page.identifiers);
            harvestedDatestamps.addAll(page.datestamps);
            pageSizes.add(page.size);
            searchMark = page.searchMark;
            Assertions.assertTrue(pageSizes.size() <= 3, "more pages than expected: " + pageSizes);
        } while (searchMark != null);

        Assertions.assertEquals(List.of(10, 10, 5), pageSizes);
        Assertions.assertEquals(25, harvestedIds.size(), "an item was returned twice or not at all: " + harvestedIds);
        Assertions.assertEquals(created, new TreeSet<>(harvestedIds));

        // The order is datestamp, then identifier. Without the identifier as a tie-breaker, items
        // of the same second could change places between two pages.
        for (int i = 1; i < harvestedIds.size(); i++) {
            int byDatestamp = harvestedDatestamps.get(i - 1).compareTo(harvestedDatestamps.get(i));
            Assertions.assertTrue(byDatestamp <= 0, "datestamps not ascending at position " + i + ": " + harvestedDatestamps);
            if (byDatestamp == 0) {
                Assertions.assertTrue(harvestedIds.get(i - 1).compareTo(harvestedIds.get(i)) < 0,
                        "identifiers of one datestamp not ascending at position " + i + ": " + harvestedIds);
            }
        }
    }

    /**
     * C-09: the searchMark used to be the identifier of the last item, whose current datestamp
     * the backend then looked up. If that item was updated between two requests, the next page
     * started after its new datestamp and all items in between were lost.
     */
    @Test
    public void testPagingSkipsNothingWhenTheLastItemOfAPageIsUpdated() throws Exception {
        prepareFormatsAndCrosswalks();
        String template = radarTemplate();

        Set<String> created = new TreeSet<>();
        for (int i = 0; i < 12; i++) {
            String identifier = ID_PREFIX + String.format("%03d", i);
            createItem(identifier, template, "testtag");
            created.add(identifier);
        }
        refreshIndex();

        Page first = searchPage(5, null);
        Assertions.assertEquals(5, first.size);
        Assertions.assertNotNull(first.searchMark);
        String boundaryItem = first.identifiers.get(4);
        String oldDatestamp = first.datestamps.get(4);

        // Datestamps have a granularity of one second: wait, so that the update gives the item
        // a datestamp after those of all other items
        Thread.sleep(1500);
        updateItem(boundaryItem, template, "testtag");
        refreshIndex();
        String newDatestamp = readItem(boundaryItem).path("datestamp").asText();
        Assertions.assertTrue(newDatestamp.compareTo(oldDatestamp) > 0,
                "the update did not move the datestamp: " + oldDatestamp + " -> " + newDatestamp);

        List<String> harvestedIds = new ArrayList<>(first.identifiers);
        String searchMark = first.searchMark;
        int pages = 1;
        while (searchMark != null) {
            Page page = searchPage(5, searchMark);
            harvestedIds.addAll(page.identifiers);
            searchMark = page.searchMark;
            Assertions.assertTrue(++pages <= 4, "more pages than expected");
        }

        Set<String> missing = new TreeSet<>(created);
        missing.removeAll(harvestedIds);
        Assertions.assertTrue(missing.isEmpty(), "items skipped after the update of " + boundaryItem + ": " + missing);

        // Unchanged items exactly once. The updated item comes a second time, as the last one:
        // it is a changed record with a new datestamp, which a harvester must get again.
        for (String identifier : created) {
            int expected = identifier.equals(boundaryItem) ? 2 : 1;
            Assertions.assertEquals(expected, Collections.frequency(harvestedIds, identifier),
                    "occurrences of " + identifier + " in " + harvestedIds);
        }
        Assertions.assertEquals(boundaryItem, harvestedIds.get(harvestedIds.size() - 1));
    }

    @Test
    public void testRepositoryInfoReportsTheEarliestDatestamp() throws Exception {
        // Empty index: no datestamp, and the deleted-record policy of the test configuration
        JsonNode info = repositoryInfo();
        Assertions.assertEquals("persistent", info.path("deletedRecord").asText());
        Assertions.assertTrue(info.path("earliestDatestamp").isNull() || info.path("earliestDatestamp").isMissingNode(),
                "earliestDatestamp of an empty repository: " + info);

        prepareFormatsAndCrosswalks();
        String template = radarTemplate();

        String firstItem = ID_PREFIX + "first";
        String secondItem = ID_PREFIX + "second";
        createItem(firstItem, template, "testtag");
        Thread.sleep(1500);
        createItem(secondItem, template, "testtag");
        refreshIndex();

        String firstDatestamp = readItem(firstItem).path("datestamp").asText();
        String secondDatestamp = readItem(secondItem).path("datestamp").asText();
        Assertions.assertTrue(firstDatestamp.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z"), firstDatestamp);
        Assertions.assertTrue(firstDatestamp.compareTo(secondDatestamp) < 0);

        Assertions.assertEquals(firstDatestamp, repositoryInfo().path("earliestDatestamp").asText());

        // A deleted item stays as a tombstone with the time of the deletion as its datestamp,
        // so the second item now has the lowest one
        Thread.sleep(1500);
        deleteItem(firstItem);
        refreshIndex();

        JsonNode tombstone = readItem(firstItem);
        Assertions.assertTrue(tombstone.path("deleteFlag").asBoolean(), "not a tombstone: " + tombstone);
        Assertions.assertTrue(tombstone.path("datestamp").asText().compareTo(secondDatestamp) > 0);
        Assertions.assertEquals(secondDatestamp, repositoryInfo().path("earliestDatestamp").asText());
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
        createFormatIfNotExisting("radar", "https://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/", "http://radar-service.eu/schemas/descriptive/radar/v09/radar-dataset/");
        createFormatIfNotExisting("datacite", "https://schema.datacite.org/meta/kernel-4.0/metadata.xsd", "http://datacite.org/schema/kernel-4");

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

    /** Makes everything written so far visible to searches; Elasticsearch refreshes only once a second. */
    private void refreshIndex() throws IOException {
        String esUrl = "http://localhost:" + ElasticsearchTestContainer.container.getMappedPort(9200);
        execute(new HttpPost(esUrl + "/items/_refresh"), EntityBuilder.create().setText(""), HttpStatus.SC_OK);
    }

    private Page searchPage(int rows, String searchMark) throws IOException {
        String url = backendUrl() + "/item?format=oai_dc&content=false&rows=" + rows;
        if (searchMark != null) {
            url += "&searchMark=" + URLEncoder.encode(searchMark, StandardCharsets.UTF_8);
        }
        JsonNode result = MAPPER.readTree(execute(new HttpGet(url), null, HttpStatus.SC_OK));

        Page page = new Page();
        page.total = result.path("total").asLong();
        page.size = result.path("size").asInt();
        page.searchMark = result.path("searchMark").isNull() || result.path("searchMark").isMissingNode()
                ? null : result.path("searchMark").asText();
        for (JsonNode item : result.path("data")) {
            page.identifiers.add(item.path("identifier").asText());
            page.datestamps.add(item.path("datestamp").asText());
        }
        Assertions.assertEquals(new HashSet<>(page.identifiers).size(), page.identifiers.size(),
                "an item twice in one page: " + page.identifiers);
        return page;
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

    private JsonNode repositoryInfo() throws IOException {
        return MAPPER.readTree(execute(new HttpGet(backendUrl() + "/info/repository"), null, HttpStatus.SC_OK));
    }

}
