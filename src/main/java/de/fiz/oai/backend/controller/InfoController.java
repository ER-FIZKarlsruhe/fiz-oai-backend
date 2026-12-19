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
package de.fiz.oai.backend.controller;

import java.io.IOException;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import de.fiz.oai.backend.models.RepositoryInfo;
import de.fiz.oai.backend.service.SearchService;
import de.fiz.oai.backend.service.TransformerService;
import de.fiz.oai.backend.service.impl.ItemServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.fiz.oai.backend.utils.Configuration;

@Path("/info")
public class InfoController extends AbstractController{

    private static Logger LOGGER = LoggerFactory.getLogger(InfoController.class);

    @Inject
    TransformerService transformerService;

    @Inject
    SearchService searchService;

    @GET
    @Path("/version")
    @Produces(MediaType.TEXT_PLAIN)
    public String getVersion() throws IOException {
        LOGGER.debug("getVersion called");
        return getClass().getPackage().getImplementationVersion();
    }

    @GET
    @Path("/configuration")
    @Produces(MediaType.TEXT_PLAIN)
    public String getConfigInfo() throws IOException {
      StringBuilder builder = new StringBuilder();
      for (Map.Entry<Object, Object> entry : Configuration.getInstance().getProperties().entrySet()) {
          if (Configuration.isSecret(entry.getKey().toString())) {
              builder.append(entry.getKey() + " : ***********\n");
          }
          else {
              builder.append(entry.getKey() + " : " + entry.getValue() + "\n");
          }
      }

      return builder.toString();
    }

    /**
     * What the oai-provider announces in its Identify response: how this backend treats deleted
     * items, and the lowest datestamp of all items. Both are facts of the backend, so the
     * provider reads them here instead of repeating them in its own configuration.
     */
    @GET
    @Path("/repository")
    @Produces(MediaType.APPLICATION_JSON)
    public RepositoryInfo getRepositoryInfo() throws IOException {
        return new RepositoryInfo(ItemServiceImpl.effectiveDeletedRecord().getTypeString(),
                searchService.getEarliestDatestamp());
    }

    @GET
    @Path("/pool")
    @Produces(MediaType.TEXT_PLAIN)
    public String getPoolInfo() {
        return transformerService.info();
    }

}
