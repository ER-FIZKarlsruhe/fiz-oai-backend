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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Base64;

/**
 * The resumption token of a set listing: the spec of the last set of the previous page and the
 * position of the next set in the complete list. It holds nothing of the database's paging
 * state, so a token forged by a client can only name a position in the public set list.
 */
public class SetResumptionTokenCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Longer specs than this are not accepted from a token. */
    static final int MAX_SPEC_LENGTH = 1024;

    public static class TokenPayload {

        public final String lastSpec;
        public final int cursor;

        @JsonCreator
        public TokenPayload(@JsonProperty("s") String lastSpec, @JsonProperty("c") int cursor) {
            this.lastSpec = lastSpec;
            this.cursor = cursor;
        }

        @JsonProperty("s")
        public String getLastSpec() {
            return lastSpec;
        }

        @JsonProperty("c")
        public int getCursor() {
            return cursor;
        }
    }

    public static String encode(String lastSpec, int cursor) {
        try {
            byte[] json = MAPPER.writeValueAsBytes(new TokenPayload(lastSpec, cursor));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json);
        } catch (Exception e) {
            throw new RuntimeException("Failed to encode resumption token", e);
        }
    }

    /**
     * @throws IllegalArgumentException if the token is not one that {@link #encode} can have made
     */
    public static TokenPayload decode(String token) {
        TokenPayload payload;
        try {
            byte[] json = Base64.getUrlDecoder().decode(token);
            payload = MAPPER.readValue(json, TokenPayload.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid resumption token");
        }
        if (payload == null || payload.lastSpec == null || payload.lastSpec.isEmpty()
                || payload.lastSpec.length() > MAX_SPEC_LENGTH || payload.cursor < 0) {
            throw new IllegalArgumentException("Invalid resumption token");
        }
        return payload;
    }

}
