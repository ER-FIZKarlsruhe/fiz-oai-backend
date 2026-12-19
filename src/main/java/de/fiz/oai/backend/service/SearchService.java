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
package de.fiz.oai.backend.service;

import java.io.IOException;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.jvnet.hk2.annotations.Contract;

import de.fiz.oai.backend.models.Item;
import de.fiz.oai.backend.models.SearchResult;

@Contract
public interface SearchService {

    /**
     * Creates a new index if not existing
     */
    boolean createIndex(final String indexName, final String mapping) throws IOException;

    /**
     * Drops the index
     */
    void dropIndex(final String indexName) throws IOException;

    /**
     * Reindex all documents
     */
    boolean reindexAll();

    /**
     * Reindex all documents
     */
    boolean reindexAll(String indexName);

    /**
     * Reindex status
     */
    String getReindexStatusVerbose();

    /**
     * Stop reindex all documents process
     */
    boolean stopReindexAll(final int stopAttempts, final int millisecondsAttemptsDelay);

    /**
     * @param item
     */
    void createDocument(Item item) throws IOException;

    /**
     * @param item
     */
    void updateDocument(Item item) throws IOException;

    /**
     * @param item
     */
    void deleteDocument(Item item) throws IOException;

    /**
     * @param items
     */
    List<Map<String, Object>> readDocuments(Collection<Item> items) throws IOException;

    /**
     * The lowest datestamp of all items in the search index, deleted items included.
     *
     * @return the datestamp (yyyy-MM-dd'T'HH:mm:ss'Z'), or null if there is no item
     */
    String getEarliestDatestamp() throws IOException;

    /**
     * @param rows
     * @param set
     * @param format
     * @param fromDate
     * @param untilDate
     * @param searchMark the searchMark of the previous page, or null for the first page
     * @return the identifiers of one page and, if there are more, the searchMark for the next
     * @throws jakarta.ws.rs.BadRequestException if the searchMark was not issued by this backend
     * @throws IOException
     */
    SearchResult<String> search(Integer rows, String set, String format, Date fromDate, Date untilDate, String searchMark)
            throws IOException;

    /**
     * Commit Changes
     */
    void commit() throws IOException;

}
