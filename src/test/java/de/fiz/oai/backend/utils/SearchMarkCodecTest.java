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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;

public class SearchMarkCodecTest {

    @Test
    public void aSearchMarkKeepsTheSortValues() {
        String mark = SearchMarkCodec.encode(1577840461000L, "10.1234/äöü:with=special@@chars");

        SearchMarkCodec.SearchMark decoded = SearchMarkCodec.decode(mark);

        assertEquals(1577840461000L, decoded.datestamp);
        assertEquals("10.1234/äöü:with=special@@chars", decoded.identifier);
    }

    /** The provider separates the parts of its resumption token with '@@' and '='. */
    @Test
    public void aSearchMarkContainsNoSeparatorOfTheResumptionToken() {
        for (String identifier : new String[] { "a", "ab", "abc", "10.1234/x=y@@z" }) {
            String mark = SearchMarkCodec.encode(0L, identifier);
            assertFalse(mark.contains("="), mark);
            assertFalse(mark.contains("@"), mark);
        }
    }

    /** Before 1.8 the searchMark was the identifier of the last item. */
    @Test
    public void anIdentifierIsNotASearchMark() {
        assertThrows(IllegalArgumentException.class, () -> SearchMarkCodec.decode("10.1234/some-item"));
        assertThrows(IllegalArgumentException.class, () -> SearchMarkCodec.decode("item42"));
    }

    @Test
    public void anIncompleteOrDamagedSearchMarkIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> SearchMarkCodec.decode(base64("{\"d\":1}")));
        assertThrows(IllegalArgumentException.class, () -> SearchMarkCodec.decode(base64("{\"i\":\"x\"}")));
        assertThrows(IllegalArgumentException.class, () -> SearchMarkCodec.decode(base64("{\"d\":\"abc\",\"i\":\"x\"}")));
        assertThrows(IllegalArgumentException.class, () -> SearchMarkCodec.decode(base64("{\"d\":1,\"i\":\"\"}")));
        assertThrows(IllegalArgumentException.class, () -> SearchMarkCodec.decode(base64("[1,\"x\"]")));
        assertThrows(IllegalArgumentException.class, () -> SearchMarkCodec.decode(""));
    }

    private static String base64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

}
