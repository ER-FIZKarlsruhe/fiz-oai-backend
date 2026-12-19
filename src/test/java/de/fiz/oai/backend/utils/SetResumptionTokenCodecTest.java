/*
 * Copyright 2026 FIZ Karlsruhe - Leibniz-Institut fuer Informationsinfrastruktur GmbH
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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;

public class SetResumptionTokenCodecTest {

  private static String token(String json) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  public void tokenRoundTrips() {
    SetResumptionTokenCodec.TokenPayload payload =
        SetResumptionTokenCodec.decode(SetResumptionTokenCodec.encode("a:b", 200));

    assertEquals("a:b", payload.lastSpec);
    assertEquals(200, payload.cursor);
  }

  @Test
  public void tokenHoldsOnlySpecAndCursor() {
    String json = new String(Base64.getUrlDecoder().decode(SetResumptionTokenCodec.encode("a:b", 200)),
        StandardCharsets.UTF_8);

    assertEquals("{\"s\":\"a:b\",\"c\":200}", json);
  }

  @Test
  public void invalidTokensAreRejected() {
    for (String token : new String[] { "not base64 !", token("not json"), token("{}"), token("{\"s\":\"\",\"c\":0}"),
        token("{\"s\":\"a\",\"c\":-1}"), token("{\"s\":\"" + "a".repeat(2000) + "\",\"c\":0}"),
        // the format of 1.7.4 and earlier, which carried a Cassandra paging state
        token("{\"ps\":\"0a0b\",\"c\":100}") }) {
      assertThrows(IllegalArgumentException.class, () -> SetResumptionTokenCodec.decode(token), token);
    }
  }
}
