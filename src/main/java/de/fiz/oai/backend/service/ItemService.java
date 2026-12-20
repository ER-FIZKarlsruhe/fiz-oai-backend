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
package de.fiz.oai.backend.service;

import java.io.IOException;
import java.util.Date;
import java.util.List;

import org.jvnet.hk2.annotations.Contract;

import de.fiz.oai.backend.models.Item;
import de.fiz.oai.backend.models.SearchResult;

@Contract
public interface ItemService {

  /**
   * Read an Item.
   *
   * @param identifier the identifier
   * @return the item
   */
  Item read(String identifier, String format, Boolean content) throws IOException;

  /**
   * Read an Item.
   *
   * @param identifiers the identifiers
   * @return the items
   */
  List<Item> read(List<String> identifiers, String format, Boolean content) throws IOException;

  /**
   * Create a new Item.
   *
   * @param item the item
   * @return the item created
   */
  Item create(Item item) throws IOException;

  /**
   * Updates an existing Item.
   *
   * @param item the item
   * @return the item updated
   */
  Item update(Item item) throws IOException;

  /**
   * The record of an item has changed in a way that is not a write of the item itself, for
   * example one of its contents was removed: give the item the datestamp of now, determine
   * its formats and sets again and update the search index. The datestamp of a deleted item
   * is kept, because it is the time of the deletion.
   *
   * @param identifier the identifier of the item
   * @return the item, or null if there is no such item
   */
  Item touch(String identifier) throws IOException;


  /**
   * Updates an existing Item-Metadata.
   *
   * @param identifier identifier of the item
   * @param tags List of Tags
   * @return the item updated
   */
  Item updateTags(String identifier, List<String> tags) throws IOException;


  /**
   * Search for Items.
   *
   * @param rows   the rows
   * @param set
   * @param format
   * @param from
   * @param until
   * @param content
   * @param searchMark
   * @return the items
   */
  SearchResult<Item> search(Integer rows, String set, String format, Date from, Date until, Boolean content, String searchMark) throws IOException;

  /**
   * Delete an Item.
   *
   * @param identifier the identifier
   */
  void delete(String identifier) throws IOException;
  
  /**
   * Fill formats and sets in Item-Object
   * @param item
   * @throws IOException
   */
  void addFormatsAndSets(Item item) throws IOException;
  
}
