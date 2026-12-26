/*
 * Copyright 2026 FIZ-Karlsruhe (https://www.fiz-karlsruhe.de/)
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
package de.fiz.oai.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.TestProperties;
import org.glassfish.jersey.test.grizzly.GrizzlyTestContainerFactory;
import org.glassfish.jersey.test.spi.TestContainerFactory;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import de.fiz.oai.backend.utils.Configuration;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.Response;

public class ApiKeyFilterTest {

  static final String API_KEY = "a".repeat(64);
  static final String READ_API_KEY = "r".repeat(64);

  @Path("/")
  public static class DummyResource {
    @GET
    @Path("info/version")
    public String version() {
      return "1.0";
    }

    /** Stands for a path below /info that only the full key may read. */
    @GET
    @Path("info/secret")
    public String secret() {
      return "secret";
    }

    @GET
    @Path("item")
    public String getItem() {
      return "item";
    }

    @POST
    @Path("item")
    public String createItem(String body) {
      return "created";
    }

    @DELETE
    @Path("item")
    public String deleteItem() {
      return "deleted";
    }
  }

  abstract static class FilterTest extends JerseyTest {
    abstract ApiKeyFilter filter();

    @Override
    protected Application configure() {
      forceSet(TestProperties.CONTAINER_PORT, "0");
      return new ResourceConfig(DummyResource.class).register(filter());
    }

    @Override
    protected TestContainerFactory getTestContainerFactory() {
      return new GrizzlyTestContainerFactory();
    }

    int get(String path, String key) {
      return target(path).request().header(ApiKeyFilter.HEADER, key).get().getStatus();
    }

    int post(String path, String key) {
      return target(path).request().header(ApiKeyFilter.HEADER, key).post(Entity.text("x")).getStatus();
    }

    int delete(String path, String key) {
      return target(path).request().header(ApiKeyFilter.HEADER, key).delete().getStatus();
    }
  }

  @Nested
  class WithBothKeys extends FilterTest {
    @Override
    ApiKeyFilter filter() {
      return new ApiKeyFilter(API_KEY, READ_API_KEY);
    }

    @Test
    void healthCheckNeedsNoKey() {
      assertEquals(200, get("info/version", null));
    }

    @Test
    void missingKeyIsRejected() {
      Response response = target("item").request().get();
      assertEquals(401, response.getStatus());
      assertEquals(ApiKeyFilter.HEADER, response.getHeaderString("WWW-Authenticate"));
      assertEquals(401, post("item", null));
    }

    @Test
    void wrongKeyIsRejected() {
      assertEquals(401, get("item", "wrong"));
      assertEquals(401, get("item", API_KEY + "x"));
      assertEquals(401, get("item", API_KEY.substring(1)));
    }

    @Test
    void apiKeyAllowsEverything() {
      assertEquals(200, get("item", API_KEY));
      assertEquals(200, post("item", API_KEY));
      assertEquals(200, delete("item", API_KEY));
    }

    @Test
    void readApiKeyAllowsReadsOnly() {
      assertEquals(200, get("item", READ_API_KEY));
      assertEquals(403, post("item", READ_API_KEY));
      assertEquals(403, delete("item", READ_API_KEY));
    }

    @Test
    void readApiKeyCannotReadTheConfiguration() {
      // only the full key gets past the filter (404: the dummy resource has no such path)
      for (String path : new String[] { "info/configuration", "info/pool", "info" }) {
        assertEquals(403, get(path, READ_API_KEY), path);
        assertEquals(404, get(path, API_KEY), path);
      }
      assertEquals(200, get("info/version", READ_API_KEY));
    }

    /**
     * Jersey removes matrix parameters before it matches a resource, so these paths reach
     * /info/secret. The read key must be refused for them as for the plain path.
     */
    @Test
    void readApiKeyCannotReadTheConfigurationWithMatrixParameters() {
      assertEquals(403, get("info/secret", READ_API_KEY));
      for (String path : new String[] { "info;x=1/secret", "info;/secret", "info/secret;x=1", "info;a=1;b=2/secret;c",
          "info;x=1/configuration", "info;/pool", "info;x=1" }) {
        assertEquals(403, get(path, READ_API_KEY), path);
        assertEquals(401, get(path, null), path);
      }
      // the paths do reach the resource: the full key gets its answer
      for (String path : new String[] { "info;x=1/secret", "info;/secret", "info/secret;x=1", "info;a=1;b=2/secret;c" }) {
        assertEquals(200, get(path, API_KEY), path);
      }
    }

    @Test
    void readApiKeyCannotReadTheConfigurationWithEmptySegments() {
      for (String path : new String[] { "/info/secret", "info//secret", "info/secret/" }) {
        assertEquals(403, get(path, READ_API_KEY), path);
      }
    }

    @Test
    void matrixParametersDoNotOpenOtherPaths() {
      // the health check stays open for its exact path only
      assertEquals(401, get("info/version;x=1", null));
      assertEquals(401, get("item;x=1", null));
      // what the read key may read, it may read with matrix parameters too
      assertEquals(200, get("item;x=1", READ_API_KEY));
      assertEquals(200, get("info/version;x=1", READ_API_KEY));
      assertEquals(404, get("info;x=1/repository", READ_API_KEY));
      assertEquals(403, post("item;x=1", READ_API_KEY));
    }

    /** The oai-provider has the read key and needs /info/repository for its Identify response. */
    @Test
    void readApiKeyCanReadTheRepositoryInfo() {
      // 404: past the filter, the dummy resource has no such path
      assertEquals(404, get("info/repository", READ_API_KEY));
      assertEquals(401, get("info/repository", null));
      // other paths below it stay with the full key
      assertEquals(403, get("info/repository/x", READ_API_KEY));
      assertEquals(403, target("info/repository").request().header(ApiKeyFilter.HEADER, READ_API_KEY)
          .post(Entity.text("x")).getStatus());
    }

    @Test
    void writesToTheHealthCheckPathStillNeedAKey() {
      assertEquals(401, target("info/version").request().post(Entity.text("x")).getStatus());
    }

    @Test
    void routesCannotBeProbedWithoutKey() {
      // authentication runs before resource matching: no 404/405 that reveals what exists
      assertEquals(401, get("does-not-exist", null));
      assertEquals(404, get("does-not-exist", API_KEY));
    }
  }

  @Nested
  class WithoutKeys extends FilterTest {
    @Override
    ApiKeyFilter filter() {
      return new ApiKeyFilter(null, " ");
    }

    @Test
    void everythingButTheHealthCheckIsRejected() {
      assertEquals(200, get("info/version", null));
      assertEquals(503, get("item", null));
      assertEquals(503, get("item", "anything"));
    }
  }

  @Nested
  class WithTooShortKey extends FilterTest {
    @Override
    ApiKeyFilter filter() {
      return new ApiKeyFilter("short", null);
    }

    @Test
    void shortKeyIsIgnored() {
      assertEquals(503, get("item", "short"));
    }
  }

  @Test
  void apiKeysAreTreatedAsSecrets() {
    assertTrue(Configuration.isSecret(ApiKeyFilter.API_KEY_PROPERTY));
    assertTrue(Configuration.isSecret(ApiKeyFilter.READ_API_KEY_PROPERTY));
    assertTrue(Configuration.isSecret("cassandra.password"));
    assertFalse(Configuration.isSecret("cassandra.keyspace"));
  }
}
