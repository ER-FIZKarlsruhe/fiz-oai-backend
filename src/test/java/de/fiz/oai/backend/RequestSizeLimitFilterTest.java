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

import java.util.Map;

import org.glassfish.jersey.client.ClientConfig;
import org.glassfish.jersey.client.ClientProperties;
import org.glassfish.jersey.client.RequestEntityProcessing;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.glassfish.jersey.media.multipart.MultiPartFeature;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.TestProperties;
import org.glassfish.jersey.test.grizzly.GrizzlyTestContainerFactory;
import org.glassfish.jersey.test.spi.TestContainerFactory;
import org.junit.jupiter.api.Test;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.MediaType;

public class RequestSizeLimitFilterTest extends JerseyTest {

  private static final long LIMIT = 1000;

  @Path("/")
  public static class UploadResource {
    @POST
    @Path("text")
    @Consumes(MediaType.TEXT_PLAIN)
    public String text(String body) {
      return String.valueOf(body.length());
    }

    @POST
    @Path("json")
    @Consumes(MediaType.APPLICATION_JSON)
    public String json(Map<String, Object> body) {
      return String.valueOf(body.size());
    }

    /** Same shape as ItemController's multipart create: the content part is read into a String. */
    @POST
    @Path("multipart")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public String multipart(@FormDataParam("content") String content) {
      return String.valueOf(content.length());
    }
  }

  @Override
  protected Application configure() {
    forceSet(TestProperties.CONTAINER_PORT, "0");
    return new ResourceConfig(UploadResource.class)
        .register(MultiPartFeature.class)
        .register(new RequestSizeLimitFilter(LIMIT))
        .register(FizOaiExceptionMapper.class);
  }

  @Override
  protected void configureClient(ClientConfig config) {
    config.register(MultiPartFeature.class);
  }

  @Override
  protected TestContainerFactory getTestContainerFactory() {
    return new GrizzlyTestContainerFactory();
  }

  private Invocation.Builder request(String path, boolean chunked) {
    Invocation.Builder builder = target(path).request();
    if (chunked) {
      builder.property(ClientProperties.REQUEST_ENTITY_PROCESSING, RequestEntityProcessing.CHUNKED);
    }
    return builder;
  }

  private static Entity<FormDataMultiPart> multipart(int contentLength) {
    FormDataMultiPart form = new FormDataMultiPart();
    form.field("content", "x".repeat(contentLength));
    return Entity.entity(form, form.getMediaType());
  }

  private static Entity<String> json(int valueLength) {
    return Entity.json("{\"a\":\"" + "x".repeat(valueLength) + "\"}");
  }

  @Test
  public void bodiesWithinTheLimitAreAccepted() {
    assertEquals(200, request("text", false).post(Entity.text("x".repeat(900))).getStatus());
    assertEquals(200, request("text", true).post(Entity.text("x".repeat(900))).getStatus());
    assertEquals(200, request("json", true).post(json(500)).getStatus());
    assertEquals(200, request("multipart", true).post(multipart(500)).getStatus());
  }

  @Test
  public void declaredContentLengthAboveTheLimitIsRejected() {
    assertEquals(413, request("text", false).post(Entity.text("x".repeat(5000))).getStatus());
    assertEquals(413, request("multipart", false).post(multipart(5000)).getStatus());
  }

  @Test
  public void chunkedBodiesAboveTheLimitAreRejected() {
    assertEquals(413, request("text", true).post(Entity.text("x".repeat(5000))).getStatus());
    assertEquals(413, request("json", true).post(json(5000)).getStatus());
    assertEquals(413, request("multipart", true).post(multipart(5000)).getStatus());
  }
}
