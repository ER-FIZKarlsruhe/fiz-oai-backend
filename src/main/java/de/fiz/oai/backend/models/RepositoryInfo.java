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
package de.fiz.oai.backend.models;

/**
 * What the backend knows about the repository as a whole. The oai-provider announces these
 * values in its Identify response.
 */
public class RepositoryInfo {

    private String deletedRecord;

    private String earliestDatestamp;

    public RepositoryInfo() {
    }

    public RepositoryInfo(String deletedRecord, String earliestDatestamp) {
        this.deletedRecord = deletedRecord;
        this.earliestDatestamp = earliestDatestamp;
    }

    /** How deleted items are treated: no, transient or persistent. */
    public String getDeletedRecord() {
        return deletedRecord;
    }

    public void setDeletedRecord(String deletedRecord) {
        this.deletedRecord = deletedRecord;
    }

    /** The lowest datestamp of all items (yyyy-MM-dd'T'HH:mm:ss'Z'), or null if there is no item. */
    public String getEarliestDatestamp() {
        return earliestDatestamp;
    }

    public void setEarliestDatestamp(String earliestDatestamp) {
        this.earliestDatestamp = earliestDatestamp;
    }

}
