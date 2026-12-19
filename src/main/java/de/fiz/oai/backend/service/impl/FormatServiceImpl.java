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
package de.fiz.oai.backend.service.impl;

import de.fiz.oai.backend.utils.InputValidator;
import java.io.IOException;
import java.util.List;

import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response.Status;

import jakarta.inject.Singleton;
import org.jvnet.hk2.annotations.Service;

import de.fiz.oai.backend.dao.DAOFormat;
import de.fiz.oai.backend.exceptions.AlreadyExistsException;
import de.fiz.oai.backend.models.Format;
import de.fiz.oai.backend.service.FormatService;

@Service
@Singleton
public class FormatServiceImpl implements FormatService {

  @Inject
  private DAOFormat daoFormat;
  
  @Override
  public Format read(String metadataPrefix) throws IOException {
    Format format = daoFormat.read(metadataPrefix);
    
    
    return format;
  }

  @Override
  public Format create(Format format) throws IOException {
    validate(format);
	// Does the Format already exists?
    Format oldFormat = daoFormat.read(format.getMetadataPrefix());
	if (oldFormat != null) {
		throw new AlreadyExistsException("Format with metadataPrefix " + format.getMetadataPrefix() + " already exist.");
	}
		
    Format newFormat = daoFormat.create(format);
    return newFormat;
  }

  @Override
  public Format update(Format format) throws IOException {
    validate(format);
    Format oldFormat = daoFormat.read(format.getMetadataPrefix());

    if (oldFormat == null) {
      throw new WebApplicationException(Status.NOT_FOUND);
    }
    
    //In Cassandra create and update are the same
    Format updatedFormat = daoFormat.create(format);
    return updatedFormat;
  }
  
  /** The provider publishes both values in ListMetadataFormats. */
  private static void validate(Format format) {
    InputValidator.requireAbsoluteUri(format.getSchemaLocation(), "Format schemaLocation");
    InputValidator.requireAbsoluteUri(format.getSchemaNamespace(), "Format schemaNamespace");
  }

  @Override
  public List<Format> readAll() throws IOException {
    List<Format> formatList = daoFormat.readAll();
    return formatList;
  }

  @Override
  public void delete(String metadataPrefix) throws IOException {
    daoFormat.delete(metadataPrefix);
  }

}
