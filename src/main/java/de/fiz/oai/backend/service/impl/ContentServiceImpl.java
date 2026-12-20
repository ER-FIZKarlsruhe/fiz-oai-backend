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

import jakarta.inject.Singleton;
import org.jvnet.hk2.annotations.Service;

import de.fiz.oai.backend.utils.ContentFormatChecker;
import de.fiz.oai.backend.dao.DAOContent;
import de.fiz.oai.backend.exceptions.AlreadyExistsException;
import de.fiz.oai.backend.exceptions.NotFoundException;
import de.fiz.oai.backend.models.Content;
import de.fiz.oai.backend.models.Format;
import de.fiz.oai.backend.models.Item;
import de.fiz.oai.backend.service.ContentService;
import de.fiz.oai.backend.service.FormatService;
import de.fiz.oai.backend.service.ItemService;
import de.fiz.oai.backend.service.SearchService;

@Service
@Singleton
public class ContentServiceImpl implements ContentService {

  @Inject
  DAOContent daoContent;
  
  @Inject
  ItemService itemService;
  
  @Inject
  FormatService formatService;
  
  @Inject
  SearchService searchService;



    @Override
  public Content read(String identifier, String format) throws IOException {
    Content content = daoContent.read(identifier, format);
    return content;
  }

  @Override
  public Content create(Content content) throws IOException {
    InputValidator.requireWellFormedXml(content.getContent(), "Content");
	//Does the item (referenced by identifier) exists?
	Item item = itemService.read(content.getIdentifier(), null, false);
	if (item == null) {
		throw new NotFoundException("item " + content.getIdentifier() + " not found.");
	}
	  
	//Does the format (referenced by format) exists?
	Format format = formatService.read(content.getFormat());
	if (format == null) {
		throw new NotFoundException("format " + content.getFormat() + " not found.");
	}
	
	//Does the content already exists?
	Content oldContent = daoContent.read(content.getIdentifier(), content.getFormat());
	if (oldContent != null) {
		throw new AlreadyExistsException("Content for item " + content.getIdentifier() + " with format " + content.getFormat() + " already exist.");
	}
	
	// Namespace and schema location must be the ones of the format (OAI-PMH 3.4)
	ContentFormatChecker.checkClientContent(content, format);

	//Save content
    Content newContent = daoContent.create(content);

    //Reread item and store it in the search index
    item = itemService.read(content.getIdentifier(), null, false);
    itemService.addFormatsAndSets(item);
    searchService.updateDocument(item);
    
    return newContent;
  }

  @Override
  public Content update(Content content) throws IOException {
    InputValidator.requireWellFormedXml(content.getContent(), "Content");
	//Does the item (referenced by identifier) exists?
	Item item = itemService.read(content.getIdentifier(), null, false);
	  
	if (item == null) {
		throw new NotFoundException("item " + content.getIdentifier() + " not found.");
	}

	//Does the format (referenced by format) exists?
	Format format = formatService.read(content.getFormat());
	if (format == null) {
		throw new NotFoundException("format " + content.getFormat() + " not found.");
	}

	// Namespace and schema location must be the ones of the format (OAI-PMH 3.4)
	ContentFormatChecker.checkClientContent(content, format);

	//Update content
	daoContent.delete(item.getIdentifier(), content.getFormat());
    Content newContent = daoContent.create(content);

    //Reread item and store it in the search index
    item = itemService.read(content.getIdentifier(), null, false);
    itemService.addFormatsAndSets(item);
    searchService.updateDocument(item);
    
    return newContent;
  }

  @Override
  public List<Content> readFormats(String identifier) throws IOException {
    List<Content> content = daoContent.readFormats(identifier);
    return content;
  }

  @Override
  public void delete(String identifier, String format) throws IOException {
    boolean existed = daoContent.read(identifier, format) != null;
    daoContent.delete(identifier, format);

    // The record no longer has this format. That is a change of the record (OAI-PMH 2.7.1):
    // the item gets a new datestamp, and the search index must stop listing the format,
    // or harvesters would be offered a record that cannot be delivered.
    if (existed) {
      itemService.touch(identifier);
    }
  }

}
