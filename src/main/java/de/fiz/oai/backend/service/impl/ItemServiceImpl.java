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
import java.io.InputStreamReader;
import java.io.StringReader;
import java.net.URL;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response.Status;
import javax.xml.XMLConstants;
import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;
import javax.xml.xpath.XPathExpressionException;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.StringUtils;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import jakarta.ws.rs.BadRequestException;
import jakarta.inject.Singleton;
import org.jvnet.hk2.annotations.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xml.sax.SAXException;

import de.fiz.oai.backend.dao.DAOContent;
import de.fiz.oai.backend.dao.DAOCrosswalk;
import de.fiz.oai.backend.dao.DAOFormat;
import de.fiz.oai.backend.dao.DAOItem;
import de.fiz.oai.backend.dao.DAOSet;
import de.fiz.oai.backend.exceptions.AlreadyExistsException;
import de.fiz.oai.backend.exceptions.FormatValidationException;
import de.fiz.oai.backend.exceptions.NotFoundException;
import de.fiz.oai.backend.exceptions.UnknownFormatException;
import de.fiz.oai.backend.models.Content;
import de.fiz.oai.backend.models.Crosswalk;
import de.fiz.oai.backend.models.Format;
import de.fiz.oai.backend.models.Item;
import de.fiz.oai.backend.models.SearchResult;
import de.fiz.oai.backend.service.ItemService;
import de.fiz.oai.backend.service.SearchService;
import de.fiz.oai.backend.service.TransformerService;
import de.fiz.oai.backend.utils.Configuration;
import de.fiz.oai.backend.utils.ContentFormatChecker;
import de.fiz.oai.backend.utils.XPathHelper;

@Service
@Singleton
public class ItemServiceImpl implements ItemService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemServiceImpl.class);

    @Inject
    DAOItem daoItem;

    @Inject
    DAOContent daoContent;

    @Inject
    DAOFormat daoFormat;

    @Inject
    DAOCrosswalk daoCrosswalk;

    @Inject
    DAOSet daoSet;

    @Inject
    SearchService searchService;

    @Inject
    TransformerService transformerService;

    @Override
    public Item read(String identifier, String format, Boolean readContent) throws IOException {
        List<Item> items = read(List.of(identifier), format, readContent);
        if (CollectionUtils.isNotEmpty(items)) {
            return items.getFirst();
        } else {
            LOGGER.warn("Item with identifier {} not found", identifier);
            return null;
        }
    }

    @Override
    public List<Item> read(List<String> identifiers, String format, Boolean readContent) throws IOException {
        List<Item> items = new ArrayList<>();
        if (CollectionUtils.isNotEmpty(identifiers)) {
            Map<String, Item> dbItems = daoItem.read(identifiers);
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("getItems: {}", dbItems);
            }
            for (String identifier : identifiers) {
                if (!dbItems.containsKey(identifier)) {
                    LOGGER.warn("Couldn't find item with id {} in backend.", identifier);
                }
            }

            if (readContent && MapUtils.isNotEmpty(dbItems)) {
                Map<String, String> identifierToFormat = new LinkedHashMap<>();
                for (Item dbItem : dbItems.values()) {
                    identifierToFormat.put(dbItem.getIdentifier(), format != null ? format : dbItem.getIngestFormat());
                }
                Map<String, Content> contents = daoContent.read(identifierToFormat);
                for (Item dbItem : dbItems.values()) {
                    dbItem.setContent(contents.get(dbItem.getIdentifier()));
                }
            }

            if (MapUtils.isNotEmpty(dbItems)) {
                // Retrieve sets and formats from search-server
                List<Map<String, Object>> searchResponse = searchService.readDocuments(dbItems.values());
                for (Map<String, Object> document : searchResponse) {
                    Item item = dbItems.get(document.get("identifier"));
                    if (item != null) {
                        if (document.get("sets") != null) {
                            List<String> sets = document.get("sets") instanceof List<?> ? (List<String>) document.get("sets") : List.of((String) document.get("sets"));
                            item.setSets(sets);
                        }
                        if (document.get("formats") != null) {
                            List<String> formats = document.get("formats") instanceof List<?> ? (List<String>) document.get("formats") : List.of((String) document.get("formats"));
                            item.setFormats(formats);
                        }
                        items.add(item);
                        dbItems.remove(document.get("identifier"));
                    }
                }
                //Log not found items
                for (String identifier :  dbItems.keySet()) {
                    LOGGER.warn("Couldn't find item with id {} in search-index.", identifier);
                }
            }
        }

        return items;
    }

    @Override
    public Item create(Item item) throws IOException {
        validate(item);

        // Check for existing item
        Item oldItem = read(item.getIdentifier(), item.getIngestFormat(), false);
        if (oldItem != null) {
            throw new AlreadyExistsException("item " + oldItem.getIdentifier() + " already exists");
        }

        // IngestFormat exists?
        Format ingestFormat = daoFormat.read(item.getIngestFormat());
        if (ingestFormat == null) {
            throw new UnknownFormatException("Cannot find a Format for the given ingestFormat: " + item.getIngestFormat());
        }

        // Validate xml against xsd
        // validate(ingestFormat.getSchemaLocation(), new
        // String(item.getContent().getContent(), "UTF-8"));

        // Namespace and schema location must be the ones of the format (OAI-PMH 3.4)
        ContentFormatChecker.checkClientContent(item.getContent(), ingestFormat);

        // Checked here, before anything is written; the datestamp itself is set in publish()
        final boolean clientDatestamp = hasClientDatestamp(item);
        item.setDatestamp(datestampForWrite(item));

        // Create Content
        daoContent.create(item.getContent());

        Set<String> itemFormats = Stream.of(item.getIngestFormat()).collect(Collectors.toCollection(HashSet::new));

        // Create Crosswalk content
        createCrosswalks(item, itemFormats);

        // Create Item, and make it searchable
        return publish(item, true, !clientDatestamp);
    }

    @Override
    public Item update(Item item) throws IOException {
        validate(item);
        Item oldItem = read(item.getIdentifier(), null, false);

        if (oldItem == null) {
            throw new WebApplicationException(Status.NOT_FOUND);
        }

        // Format exists?
        Format ingestFormat = daoFormat.read(item.getIngestFormat());
        if (ingestFormat == null) {
            throw new UnknownFormatException("Cannot find a Fomat for the given ingestFormat: " + item.getIngestFormat());
        }

        // Namespace and schema location must be the ones of the format (OAI-PMH 3.4).
        // Checked before the old content is deleted.
        ContentFormatChecker.checkClientContent(item.getContent(), ingestFormat);

        // Checked here, before anything is written; the datestamp itself is set in publish()
        final boolean clientDatestamp = hasClientDatestamp(item);
        item.setDatestamp(datestampForWrite(item));

        //Delete old content
        deleteAllContent(oldItem);

        daoContent.create(item.getContent());

        Set<String> itemFormats = Stream.of(item.getIngestFormat()).collect(Collectors.toCollection(HashSet::new));
        createCrosswalks(item, itemFormats);

        return publish(item, false, !clientDatestamp);
    }

    /**
     * Store an item whose record has changed and make it searchable: the last step of every
     * write that a harvester has to notice.
     * <p>
     * A harvester asks for everything changed since its last visit, and continues from the time
     * of that visit. A record must therefore not get a datestamp that lies before the moment it
     * can be found: a harvest in between does not see it, and the next one starts behind its
     * datestamp (OAI-PMH 2.7.1). So the datestamp is taken here, after the contents and
     * crosswalks are written, and directly before the index is updated. The index write returns
     * when the document is searchable (elasticsearch.refreshOnWrite). If the clock has moved on
     * to another second by then, the item gets that later datestamp, until datestamp and
     * visibility fall into the same second.
     *
     * @param newDocument whether the search index has no document for the item yet
     * @param stamp       whether the item gets the time of the write as its datestamp; false
     *                    keeps the datestamp it has (a client's datestamp, or a tombstone's)
     */
    private Item publish(Item item, boolean newDocument, boolean stamp) throws IOException {
        if (stamp) {
            item.setDatestamp(Configuration.getDateformat().format(new Date()));
        }
        daoItem.create(item);
        Item stored = item;
        addFormatsAndSets(stored);
        if (newDocument) {
            searchService.createDocument(stored);
        } else {
            searchService.updateDocument(stored);
        }

        for (int attempt = 0; stamp && attempt < MAX_RESTAMPS; attempt++) {
            String now = Configuration.getDateformat().format(new Date());
            if (now.equals(stored.getDatestamp())) {
                break;
            }
            LOGGER.debug("Item {} became searchable at {}, after its datestamp {}; using the later one",
                    stored.getIdentifier(), now, stored.getDatestamp());
            stored.setDatestamp(now);
            daoItem.create(stored);
            searchService.updateDocument(stored);
        }
        return stored;
    }

    /** How often publish() moves a datestamp forward; a write that is slower than a second each time stops here. */
    private static final int MAX_RESTAMPS = 3;

    @Override
    public Item touch(String identifier) throws IOException {
        Item item = daoItem.read(identifier);
        if (item == null) {
            return null;
        }
        // The datestamp of a deleted record is the time of its deletion (OAI-PMH 2.5.1)
        boolean deleted = Boolean.TRUE.equals(item.isDeleteFlag());
        return publish(item, false, !deleted);
    }

    /** Rejects values that would make the provider's OAI-PMH responses malformed. */
    private static void validate(Item item) {
        InputValidator.requireDatestamp(item.getDatestamp());
        if (item.getContent() != null) {
            InputValidator.requireWellFormedXml(item.getContent().getContent(), "Item content");
        }
    }

    @Override
    public Item updateTags(String identifier, List<String> tags) throws IOException {
        Item item = read(identifier, null, false);

        if (item == null) {
            throw new WebApplicationException(Status.NOT_FOUND);
        }

        // Tags decide the set membership, which is part of the record header. Changed tags are
        // a change of the record and need a new datestamp; unchanged tags must not cause a
        // re-harvest.
        boolean tagsChanged = !asSet(item.getTags()).equals(asSet(tags));
        item.setTags(tags);

        return publish(item, false, tagsChanged);
    }

    @Override
    public SearchResult<Item> search(Integer rows, String setName, String format, Date from, Date until,
                                     Boolean readContent, String searchMark) throws IOException {
        // TODO make this default setting configurable!
        if (rows == null) {
            rows = 100;
        }

        if (rows > 1000) {
            throw new IOException("rows parameter must NOT be greater than 1000!");
        }

        final SearchResult<String> idResult = searchService.search(rows, setName, format, from, until, searchMark);

        List<Item> itemList = new ArrayList<>();
        List<String> identifiers = new ArrayList<>();

        for (String identifier : idResult.getData()) {
            identifiers.add(identifier);
        }
        List<Item> items = read(identifiers, format, readContent);
        if (CollectionUtils.isNotEmpty(items)) {
            for (Item item : items) {
                itemList.add(item);
            }
        }

        SearchResult<Item> itemResult = new SearchResult<>();
        itemResult.setData(itemList);
        itemResult.setSize(itemList.size());
        itemResult.setTotal(idResult.getTotal());
        itemResult.setSearchMark(idResult.getSearchMark());

        return itemResult;
    }

    @Override
    public void delete(String identifier) throws IOException {

        Item itemToDelete = daoItem.read(identifier);

        if (itemToDelete == null) {
            throw new NotFoundException("Item with id " + identifier + " was not found");
        }

    DeletedRecordType deletedRecord = effectiveDeletedRecord();
    if (DeletedRecordType.NO.equals(deletedRecord)) {
        //Delete completely
        searchService.deleteDocument(itemToDelete);
        daoItem.delete(itemToDelete.getIdentifier());
        deleteAllContent(itemToDelete);
    }
    else {
        //Set delete-flag
        itemToDelete.setDeleteFlag(true);
        publish(itemToDelete, false, true);
    }
  }
  
  public void addFormatsAndSets(Item item) throws IOException {
      try {
          // Add all available formats
          List<Content> allContents = daoContent.readFormats(item.getIdentifier());
          List<String> itemFormats = new ArrayList<>();
          if (allContents != null && !allContents.isEmpty()) {
              for (final Content pickedContent : allContents) {
                  itemFormats.add(pickedContent.getFormat());
              }
          }
          item.setFormats(itemFormats);
    
          // Add all the matching sets
          List<de.fiz.oai.backend.models.Set> allSets = daoSet.readAll();
          Set<String> itemSets = new HashSet<>();
          if (allSets != null && !allSets.isEmpty()) {
    
              for (final de.fiz.oai.backend.models.Set pickedSet : allSets) {
                  // Check set membership via xPath
                  Map<String, String> xPaths = pickedSet.getxPaths();
                  if (allContents != null && !allContents.isEmpty()) {
                      for (final Content pickedContent : allContents) {
                          if (xPaths.containsKey(pickedContent.getFormat())) {
                              final String xPathToCheck = xPaths.get(pickedContent.getFormat());
                              if (XPathHelper.isTextValueMatching(pickedContent.getContent(), xPathToCheck)) {
                                  // the spec identifies the set (setSpec), not its display name
                                  itemSets.add(pickedSet.getSpec());
                              }
                          }
                      }
                  }
    
                  // Check set membership via item tags
                  List<String> setTags = pickedSet.getTags();
    
                  if (setTags != null && !setTags.isEmpty()) {
                      for (String setTag : setTags) {
                          LOGGER.debug("item.getTags() " + item.getTags());
                          if (item.getTags() != null && item.getTags().contains(setTag)) {
                              itemSets.add(pickedSet.getSpec());
                          }
                      }
                  }
              }

              //Expand set hierarchy
              //So if itemSets contained only: ["KIT:IMK:ABC"]
              //after this block it will contain ["KIT", "KIT:IMK", "KIT:IMK:ABC"]
              Set<String> expanded = new HashSet<>();

              for (String spec : itemSets) {
                  String[] parts = spec.split(":");
                  StringBuilder current = new StringBuilder();

                  for (int i = 0; i < parts.length; i++) {
                      if (i > 0) {
                          current.append(":");
                      }
                      current.append(parts[i]);
                      expanded.add(current.toString());
                  }
              }

              itemSets.addAll(expanded);
          }

          item.setSets(itemSets.stream().toList());
      } catch(SAXException| XPathExpressionException e) {
          //Rethrow Exceptions from XPathHelper as IOException
          throw new IOException(e);
      }
  }

    /**
     * Validate xml against an XSD schemaLocation
     *
     * @param schemaLocation
     * @param xml
     * @throws IOException
     */
    private void validate(String schemaLocation, String xml) throws IOException {
        URL schemaLocationUrl = new URL(schemaLocation);
        try {
            Source xsdSource = new StreamSource(new InputStreamReader(schemaLocationUrl.openStream()));
            SchemaFactory schemaFactory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            schemaFactory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            schemaFactory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

            Schema schema = schemaFactory.newSchema(xsdSource);
            Validator validator = schema.newValidator();
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

            Source xmlSource = new StreamSource(new StringReader(xml));
            validator.validate(xmlSource);
        } catch (SAXException e) {
            throw new FormatValidationException(e.getMessage(), e);
        }
    }

    /**
     * How this backend treats deleted items: the property deletedRecord, persistent if it is
     * missing. An unknown value also means persistent, because delete() then keeps the item
     * with its delete flag. The same value is reported on /info/repository, so what the
     * provider announces is what delete() does.
     */
    public static DeletedRecordType effectiveDeletedRecord() {
        String configured = Configuration.getInstance().getProperty("deletedRecord",
                DeletedRecordType.PERSISTENT.getTypeString());
        DeletedRecordType deletedRecord = DeletedRecordType.get(configured == null ? null : configured.trim());
        if (deletedRecord == null) {
            LOGGER.warn("Unknown value of the property deletedRecord: {}. Using {}.", configured,
                    DeletedRecordType.PERSISTENT.getTypeString());
            return DeletedRecordType.PERSISTENT;
        }
        return deletedRecord;
    }

    /** Property that lets a client set the datestamp of an item itself. Default: false. */
    public static final String ACCEPT_CLIENT_DATESTAMP_PROPERTY = "item.acceptClientDatestamp";

    /**
     * The datestamp of an item that is created or updated now.
     * <p>
     * By default it is the time of the write, whatever the client sends (OAI-PMH 2.7.1): a
     * harvester asks for everything changed since its last visit, and an item written now with
     * an older datestamp would be missed for good.
     * <p>
     * With item.acceptClientDatestamp=true the datestamp of the client is kept, so that an
     * import can carry over the datestamps of another repository. An item without a datestamp
     * still gets the time of the write.
     *
     * @throws BadRequestException if the client's datestamp is accepted but not a UTC date in
     *                             the form yyyy-MM-dd'T'HH:mm:ss'Z'
     */
    /** Whether the item keeps the datestamp its client sent (see {@link #datestampForWrite}). */
    private static boolean hasClientDatestamp(Item item) {
        boolean acceptClientDatestamp = Boolean.parseBoolean(
                StringUtils.trim(Configuration.getInstance().getProperty(ACCEPT_CLIENT_DATESTAMP_PROPERTY, "false")));
        return acceptClientDatestamp && StringUtils.isNotBlank(item.getDatestamp());
    }

    private static String datestampForWrite(Item item) {
        boolean acceptClientDatestamp = Boolean.parseBoolean(
                StringUtils.trim(Configuration.getInstance().getProperty(ACCEPT_CLIENT_DATESTAMP_PROPERTY, "false")));
        if (!acceptClientDatestamp || StringUtils.isBlank(item.getDatestamp())) {
            return Configuration.getDateformat().format(new Date());
        }
        String datestamp = item.getDatestamp().trim();
        try {
            // strict: the search index and the provider accept only this form
            LocalDateTime.parse(datestamp, CLIENT_DATESTAMP_FORMAT);
        } catch (DateTimeParseException e) {
            throw new BadRequestException("Invalid datestamp, expected yyyy-MM-dd'T'HH:mm:ss'Z': " + datestamp);
        }
        return datestamp;
    }

    private static final DateTimeFormatter CLIENT_DATESTAMP_FORMAT = DateTimeFormatter
            .ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withResolverStyle(ResolverStyle.STRICT);

    private static Set<String> asSet(List<String> values) {
        return values == null ? new HashSet<>() : new HashSet<>(values);
    }

    private void createCrosswalks(Item item, Set<String> itemFormats) throws IOException {
        List<Crosswalk> crosswalks = daoCrosswalk.readAll();
        for (Crosswalk currentWalk : crosswalks) {
            if (currentWalk.getFormatFrom().equals(item.getIngestFormat())) {
                String newXml = transformerService.transform(item.getContent().getContent(), currentWalk.getName());
                if (StringUtils.isNotBlank(newXml)) {
                    Content crosswalkConten = new Content();
                    crosswalkConten.setContent(newXml);
                    crosswalkConten.setIdentifier(item.getIdentifier());
                    crosswalkConten.setFormat(currentWalk.getFormatTo());
                    if (!ContentFormatChecker.acceptCrosswalkContent(crosswalkConten,
                            daoFormat.read(currentWalk.getFormatTo()), currentWalk.getName())) {
                        continue;
                    }
                    daoContent.create(crosswalkConten);
                    itemFormats.add(currentWalk.getFormatTo());
                } else {
                    LOGGER.warn("XML IS EMPTY: {}, {}", currentWalk.getFormatTo(), item.getIdentifier());
                }
            }
        }
    }


    private void deleteAllContent(Item item) throws IOException {
        List<Content> allContents = daoContent.readFormats(item.getIdentifier());
        if (allContents != null && !allContents.isEmpty()) {
            for (final Content pickedContent : allContents) {
                daoContent.delete(item.getIdentifier(), pickedContent.getFormat());
            }
        }
    }

    public enum DeletedRecordType {
        /** The Record gets completely deleted, there is no marked record kept */
        NO("no"),

        /** The Records just gets marked as deleted and remains in the System */
        PERSISTENT("persistent"),

        /** Its not transparent if Records gets marked or completely deleted */
        TRANSIENT("transient");

        /**
         * DisplayType.
         */
        private String typeString;

        private static final Map<String, DeletedRecordType> ENUM_MAP;

        /**
         * Objekt anlegen
         *
         * @param typeString DeletedRecordType
         */
        private DeletedRecordType(String typeString) {
            this.typeString = typeString;
        }

        /**
         * @return Returns the typeString.
         */
        public String getTypeString() {
            return this.typeString;
        }

        static {
            Map<String, DeletedRecordType> map = new ConcurrentHashMap<String, DeletedRecordType>();
            for (DeletedRecordType instance : DeletedRecordType.values()) {
                map.put(instance.getTypeString().toLowerCase(),instance);
            }
            ENUM_MAP = Collections.unmodifiableMap(map);
        }

        public static DeletedRecordType get(String name) {
            if (StringUtils.isNotBlank(name)) {
                return ENUM_MAP.get(name.toLowerCase());
            }
            else {
                return null;
            }
        }
    }

}
