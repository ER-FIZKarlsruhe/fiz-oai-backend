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
package de.fiz.oai.backend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.glassfish.hk2.utilities.binding.AbstractBinder;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.TestProperties;
import org.glassfish.jersey.test.grizzly.GrizzlyTestContainerFactory;
import org.glassfish.jersey.test.spi.TestContainerFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.fiz.oai.backend.FizOaiExceptionMapper;
import de.fiz.oai.backend.controller.InfoController;
import de.fiz.oai.backend.service.SearchService;
import de.fiz.oai.backend.service.TransformerService;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;


public class InfoControllerIT extends JerseyTest {

  @Mock
  private TransformerService transformerService;

  @Mock
  private SearchService searchService;
  
  private Logger LOGGER = LoggerFactory.getLogger(InfoControllerIT.class);

  @Override
  protected Application configure() {
    MockitoAnnotations.initMocks(this);
    enable(TestProperties.LOG_TRAFFIC);
    ResourceConfig config = new ResourceConfig(InfoController.class);
    config.register(new AbstractBinder() {

      @Override
      protected void configure() {
        bind(transformerService).to(TransformerService.class);
        bind(searchService).to(SearchService.class);
      }
    });
    config.register(FizOaiExceptionMapper.class);
    return config;
  }
  
  @Override
  protected TestContainerFactory getTestContainerFactory() {
      return new GrizzlyTestContainerFactory();
  }
  
  @Test
  public void testVersion() throws Exception {
    LOGGER.info("testVersion");
    Response response = target("/info/version").request().get();
    
    //During test this method will return a 204, as the MANIFEST file containing the real version ist not available!
    assertEquals(Status.NO_CONTENT.getStatusCode(), response.getStatus());
  }

  @Test
  public void testRepositoryInfo() throws Exception {
    org.mockito.Mockito.when(searchService.getEarliestDatestamp()).thenReturn("2019-05-01T10:00:00Z");

    Response response = target("/info/repository").request().get();

    assertEquals(Status.OK.getStatusCode(), response.getStatus());
    String json = response.readEntity(String.class);
    org.junit.jupiter.api.Assertions.assertTrue(json.contains("\"earliestDatestamp\":\"2019-05-01T10:00:00Z\""), json);
    org.junit.jupiter.api.Assertions.assertTrue(json.matches(".*\"deletedRecord\":\"(no|transient|persistent)\".*"), json);
  }

  @Test
  public void testRepositoryInfoWithoutItems() throws Exception {
    org.mockito.Mockito.when(searchService.getEarliestDatestamp()).thenReturn(null);

    Response response = target("/info/repository").request().get();

    assertEquals(Status.OK.getStatusCode(), response.getStatus());
    String json = response.readEntity(String.class);
    org.junit.jupiter.api.Assertions.assertTrue(json.contains("\"earliestDatestamp\":null"), json);
  }

  @Test
  public void testRepositoryInfoFailsIfTheSearchIndexFails() throws Exception {
    org.mockito.Mockito.when(searchService.getEarliestDatestamp()).thenThrow(new java.io.IOException("index down"));

    Response response = target("/info/repository").request().get();

    assertEquals(Status.INTERNAL_SERVER_ERROR.getStatusCode(), response.getStatus());
  }
  
}
