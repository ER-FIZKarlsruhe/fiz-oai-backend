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

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The searchMark of an item search: the position after the last item of a page.
 * <p>
 * It holds the sort values of that item (datestamp and identifier), which is all the search
 * index needs to continue. The next page therefore does not depend on the item still being
 * there, or on it still having the same datestamp: a harvest goes on correctly when the item
 * was changed or deleted in the meantime.
 * <p>
 * The mark is URL-safe Base64 without padding, so it contains neither '=' nor '@', which the
 * provider uses as separators in its resumption token.
 */
public final class SearchMarkCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES, true)
            .configure(DeserializationFeature.ACCEPT_FLOAT_AS_INT, false);

    private SearchMarkCodec() {
    }

    public static final class SearchMark {

        /** The datestamp of the last item, in milliseconds since the epoch (the index sort value). */
        public final long datestamp;

        public final String identifier;

        @JsonCreator
        public SearchMark(@JsonProperty(value = "d", required = true) Long datestamp,
                          @JsonProperty(value = "i", required = true) String identifier) {
            if (datestamp == null || identifier == null || identifier.isEmpty()) {
                throw new IllegalArgumentException("Incomplete searchMark");
            }
            this.datestamp = datestamp;
            this.identifier = identifier;
        }

        @JsonProperty("d")
        public long getDatestamp() {
            return datestamp;
        }

        @JsonProperty("i")
        public String getIdentifier() {
            return identifier;
        }
    }

    public static String encode(long datestamp, String identifier) {
        try {
            byte[] json = MAPPER.writeValueAsBytes(new SearchMark(datestamp, identifier));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to encode searchMark", e);
        }
    }

    /**
     * @throws IllegalArgumentException if the value is not a searchMark this backend issued
     */
    public static SearchMark decode(String searchMark) {
        try {
            byte[] json = Base64.getUrlDecoder().decode(searchMark.getBytes(StandardCharsets.US_ASCII));
            return MAPPER.readValue(json, SearchMark.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid searchMark", e);
        }
    }

}
