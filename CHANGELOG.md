# Changelog

All notable changes to this project will be documented in this file.

## [1.8.1] – 2026-12-26

### Upgrade notes

* `POST /set` and `PUT /set/{setSpec}` answer 400 if an XPath rule of the set (`xPaths`) is not a valid XPath 1.0 expression that selects nodes, or uses a variable. Before, such a set was stored, and every write of an item in that format then failed with 500. A set that is already stored with such a rule no longer makes these writes fail: the rule matches nothing, and the log names it once as an error ("cannot be evaluated and matches nothing"). Correct it with `PUT /set/{setSpec}` and rebuild the search index.
* Refreshing the search index is `POST /reindex/commit`; `GET /reindex/commit` is answered with 405. It changes the state of the index, so it needs the full API key. Change scripts that call it.
* The `schemaLocation` of a format must be an http or https URL; `POST /format` and `PUT /format/{metadataPrefix}` answer 400 for anything else (e.g. `file:` or `urn:`). The `schemaNamespace` can still be any absolute URI. Formats that are already stored are not checked.

* `POST /set/migrateOaiSets` is removed. It was the one-time migration of the set table for the upgrade to 1.6.0, and it dropped and rebuilt the table on every call. An installation that is still older than 1.6.0 has to be upgraded to a version from 1.6.0 to 1.8.0 first and migrated there.
* The configuration file is read from the configuration folder (`oai.backend.conf.folder`, or `conf` of Tomcat) or from the classpath. A `fiz-oai-backend.properties` in the working directory of the server is no longer read.
* The Docker image runs Tomcat without a shutdown port (8005). Stop the container with `docker stop`.

### Fixed

* The read API key can no longer read `/info/configuration` and `/info/pool` by adding matrix parameters to the path (`/info;x=1/configuration`).
* An XPath rule with a namespace prefix that a content does not declare on its root element does not match that content. Before, the write of the item failed with 500.
* An XPath rule can use the prefix `xml` (e.g. `@xml:lang`).

## [1.8.0] – 2026-12-21

Changes for OAI-PMH 2.0 conformance

### Upgrade notes

* The result of a crosswalk is stored only if it is well-formed XML without a DOCTYPE, as was already required of the content a client sends. Otherwise the log names the crosswalk and the item ("It is not stored."), and the item does not get that format. This cannot be switched off.
* A content can be compared with its format when it is written: the root element must have the format's `schemaNamespace`, and its `xsi:schemaLocation` must contain the pair `schemaNamespace schemaLocation`. This applies to the content a client sends and to the result of every crosswalk. The check is opt-in through the new property `content.formatCheck`:
  * `off` (default): no check of namespace and schema location. Nothing changes after the upgrade.
  * `warn`: the content is stored and the log names the problem. Nothing changes for clients. Look for "does not match the format" in the log.
  * `reject`: a client's content is answered with 400, and the result of a crosswalk is not stored, so the item does not get that format. Switch to it once the log is clean in mode `warn`; only then is every delivered record conformant (OAI-PMH 3.4).
* The datestamp of an item is the time of the write. `POST /item` and `PUT /item/{identifier}` ignore a `datestamp` in the item JSON by default. A client that has to set its own datestamps, for example to keep them during a migration, needs the new property `item.acceptClientDatestamp=true`. The datestamp must then have the form `yyyy-MM-dd'T'HH:mm:ss'Z'` (UTC, seconds); anything else is answered with 400. Switch the property off again after the import: an item written with a datestamp in the past is missed by every harvester that has already harvested beyond that date.
* The `searchMark` of `GET /item` is an opaque value that only this backend can produce. Pass it on unchanged. A `searchMark` from an earlier version (the identifier of the last item) is answered with 400, so a harvest that is running during the upgrade has to start again.
* Items that got into a set through an XPath rule are indexed under the set's name instead of its spec (see Fixed). Rebuild the search index once after the upgrade (`POST /reindex/start`) to correct them.
* The property `class.impl.search` is no longer read and can be removed from `fiz-oai-backend.properties`. Elasticsearch is the only search backend.
* A write of an item returns when the item can be found by a search; before, it could take another second. Each write therefore refreshes the search index, which costs Elasticsearch more during a mass import. The new property `elasticsearch.refreshOnWrite` changes that: `true` (default), `wait_for` (wait for the regular refresh, about a second per write, less load), `false` (as before; only for an import into a repository that is not harvested meanwhile).

### Added

* `GET /info/repository` returns the `deletedRecord` setting and the earliest datestamp of all items as JSON. The oai-provider uses both for its Identify response.

### Fixed

* An item is not given a datestamp that lies before the moment it can be found. The datestamp is taken after the crosswalks have run, directly before the search index is updated, and the write waits until the index shows the item (see `elasticsearch.refreshOnWrite`). Before, an item had its datestamp up to several seconds before a search returned it; a harvester that came in between never got that record (OAI-PMH 2.7.1).
* `DELETE /content/{identifier}/{format}` gives the item a new datestamp and updates the search index. Before, the item was still listed for the format it no longer had, with its old datestamp.
* Rebuilding the search index (`POST /reindex/start`) no longer loses what is written meanwhile. Every write during the run is repeated on the new index. Before, an item created during the run was missing after the switch, and a changed or deleted one was back in its old state, until it was written again.
* An item that cannot be indexed during a rebuild keeps the document it had, instead of vanishing from the repository. The reindex status shows the number of such items ("Failed elements"); the log names them.
* Updating a content of an item or in a format that does not exist is answered with 404. Before, a missing item gave 500, and a missing format was not noticed.
* Paging through `GET /item` no longer depends on the last item of a page. The `searchMark` holds the sort values of that item, so the next page is correct when the item was changed or deleted in the meantime. Before, a changed item could make the search skip or repeat items, and a deleted one (with `deletedRecord=no`) ended the request with 500.
* An invalid `searchMark` is answered with 400 instead of 500.
* Set membership through an XPath rule stores the set's spec. It stored the set's name, so such items were missing when the set was requested by its spec, and their record headers showed the name as `setSpec`.
* `PUT /item/tags/{identifier}` gives the item a new datestamp if the tags change, because tags decide the set membership. A request with the same tags leaves the datestamp alone.
* An unknown value of the `deletedRecord` property is logged and treated as `persistent`.

## [1.7.5] – 2026-12-19

Security hardening release.

### Upgrade notes

* `POST`/`PUT /item` and `POST`/`PUT /content` answer 400 if the content is not well-formed XML or contains a DOCTYPE, and `POST`/`PUT /item` if a given `datestamp` does not have the format `yyyy-MM-ddTHH:mm:ssZ`.
* `POST /format` and `PUT /format/{metadataPrefix}` answer 400 if `schemaLocation` or `schemaNamespace` is not an absolute URI.
* The resumption token of `GET /set/search` has a new format. Tokens issued by an earlier version are answered with 400; a harvester that is in the middle of a `ListSets` sequence during the update has to start it again.
* The read-only API key no longer gets `/info/configuration` and `/info/pool` (403); use the full key. `GET /info/version` still needs no key.
* A 500 answer for an unexpected error now contains only `Internal server error (reference <id>)`. The details are in the backend log under that reference. 404 and 409 answers contain the backend's message without the exception class name in front.

### Security

* The values above are now checked before they are stored, because the oai-provider publishes them in its OAI-PMH responses.
* The resumption token of `GET /set/search` no longer carries a Cassandra paging state. It now names the last set of the previous page, and an invalid token is answered with 400 instead of 500.
* CR and LF in log messages are encoded, so request values (e.g. the path of a rejected request) cannot forge log lines.
* The log file now also rolls over at 100 MB, and rolled files are deleted after 40 days or once they exceed 5 GB in total, so a flood of requests cannot fill the log volume.
* Error answers no longer contain the root-cause message of unexpected exceptions (driver messages, host names).
* Tomcat's own error pages show neither a stack trace nor the server version.

## [1.7.4] – 2026-12-14

Security hardening release. **Breaking:** the REST API now requires an API key (see Upgrade notes). Use it together with oai-provider 1.7.4 or later.

### Upgrade notes

* Every request needs an `X-API-Key` header, except `GET /info/version` (health check).
  * `OAI_BACKEND_API_KEY` (property `security.apiKey`): full access. Give it to administration clients and scripts only.
  * `OAI_BACKEND_READ_API_KEY` (property `security.readApiKey`), optional: GET and HEAD only. Give it to the oai-provider.
  * Keys must be at least 32 characters long, for example `openssl rand -hex 32`. Without a valid key the backend answers every request with 503.
  * The example scripts in fiz-oai-docker send the key from the environment variable `OAI_BACKEND_API_KEY`.
* `POST /reindex/start` accepts only the name of an existing backend index (`items<N>`) as `indexName`, and answers anything else with 400. Without `indexName` a new index is created, as before.
* Request bodies are limited to 10 MiB (property `request.maxBodyBytes`); larger requests get 413.
* Crosswalk transformations are limited to 10 seconds (property `crosswalk.transformTimeoutMillis`) and 10,000,000 characters of output (property `crosswalk.maxOutputChars`). Crosswalk processing stops after 10 items exceeded a limit.

### Security

* Added API-key authentication with a full and a read-only key.
* Reindexing no longer drops indices it did not create; stopping a reindex into an existing index keeps that index.
* Added the request size limit and the crosswalk transformation limits described above.
* Properties containing `password`, `apikey` or `secret` are masked in `/info/configuration` and in the log.
* Container image: the base image is pinned by digest, the WAR is unpacked at build time, and Tomcat runs read-only with `autoDeploy` and `unpackWARs` disabled.

### Changed

* Replaced `commons-collections` 3.2.2 with `commons-collections4` 4.5.0.
* `httpmime` is now test-scoped.
* Cleaned up `.trivyignore`.
* Pinned `maven-surefire-plugin` to 3.5.2, so that nested JUnit 5 tests run.
* Integration tests deploy the WAR unpacked, like the container image.

## [1.7.3] – 2026-11-21

### Changed

* Trigger build with new JRE
* Add CycloneDX

## [1.7.2] – 2026-10-22

### Changed

* Bumped Jackson to 2.22.4.

## [1.7.1] – 2026-09-15

### Changed

* Bumped Jackson to 2.22.2.
* Bumped Saxon to 13.0.
* Bumped Log4j to 2.26.1.
* Bumped Commons Lang to 3.20.0.
* Bumped JUnit to 5.14.4.
* Bumped Mockito to 5.23.0.
* Bumped Swagger to 2.2.54.
* Bumped Tomcat to 11.0.25.
* Bumped Maven Properties, Compiler, WAR, Failsafe, and Dependency plugins to newer versions.

## [1.7.0] – 2026-09-01

### Changed

* **Migrated the Elasticsearch client from 7.17 (RHLC) to 9.5.**\
  Verify existing indices/mappings for compatibility after upgrading.
* Reused a single Elasticsearch client instance instead of opening/closing one per call, improving throughput.
* Elasticsearch bulk requests are now used for `reindexAll`, improving reindexing performance.
* Excluded unused CVE-flagged transitive dependencies (`httpclient5`, Jackson 3.x) pulled in by `elasticsearch-java`.
* Improved performance of reading multiple items and their content from Cassandra.
* Bumped `io.netty` to a newer version due to CVEs.
* Bumped Jackson to a newer version due to CVEs.
* Added the SonarQube/SonarJ plugin and fixed BLOCKER and CRITICAL Sonar issues.
* Added JaCoCo code coverage plugin, later bumped to a newer version.
* Extended OWASP dependency-check suppressions for unfixable transitive CVEs.
* Added missing JAXP XXE protections (external parameter entities, `ACCESS_EXTERNAL_DTD`/`ACCESS_EXTERNAL_STYLESHEET`) to the Saxon `TransformerFactory`.
* Compiled XSLT `Templates` are now cached per crosswalk instead of pooling raw `Transformer` objects, with cache eviction on crosswalk update/delete.

## [1.6.7] – 2026-08-05

### Changed

Upgrade netty libs due to high CVEs

## [1.6.6] – 2026-07-01

### Changed

Upgrade jackson libs due to high CVEs

## [1.6.5] – 2026-06-08

### Changed

Upgrade netty due to a high CVE

## [1.6.4] – 2026-04-08

### Changed

Upgrade netty due to a high CVE

## [1.6.3] – 2026-02-09

### Changed

Remove SOLR support.
From now on ElasticSearch is the primary search engine.

## [1.6.2] – 2026-01-13

### Changed

Bump SOLRJ to a higher version due to a critical CVE in zookeeper

## [1.6.1] – 2025-12-20

### Added

* **Status endpoint for Crosswalk processing**  
  `GET oai-backend/crosswalk/${crosswalkName}/status`

  Example response during processing:
```
  Crosswalk process STARTED on 2025-12-20T11:47:55.377029274Z
  Crosswalk: Radar2OAI_DC_v091001
  Progress: 85.21% (0:00:02 elapsed)
  ETA: 2025-12-20T11:47:57.377029274Z
```

### Changed

* Updated test framework to JUnit 5:\
The project now uses JUnit Jupiter, enabling modern testing features and improved IDE and build tool support.

* Improved Crosswalk processing performance:\
Crosswalk processing now leverages parallelStream to speed up execution, significantly reducing processing time for large datasets.

### Fixed

* Enforced single Crosswalk process at a time.  
  If a process is already running, subsequent requests now return a `409 Conflict` response.

## [1.6.0] – 2025-12-12

### Added

* Support for `resumptionToken` in the OAI-PMH `ListSets` verb, allowing large set lists to be retrieved in multiple requests.
  See: [https://www.openarchives.org/OAI/openarchivesprotocol.html#ListSets](https://www.openarchives.org/OAI/openarchivesprotocol.html#ListSets)
* Full support for hierarchical `setSpec` values as defined in the OAI-PMH specification.
  See: [https://www.openarchives.org/OAI/openarchivesprotocol.html#Set](https://www.openarchives.org/OAI/openarchivesprotocol.html#Set)

### Changed

* The service now runs on **Java 25 LTS**.
* The default pagination size for `ListSets` responses is **100**.
  This can be configured via the backend property:

  ```properties
  set.pagination.size=500
  ```

### Fixed

* Corrected the database schema for the `set` table.
  The primary key was previously incorrectly set to the `name` column and is now correctly set to the `spec` column.

### Breaking Changes

* Due to the corrected primary key in the `set` table, a **manual migration is required** after upgrading.

  After starting the new backend version, the system administrator must execute:

  ```bash
  curl -X POST http://localhost:8080/oai-backend/set/migrateOaiSets
  ```

  This endpoint migrates existing data to the new schema.

### Notes

* When creating hierarchical sets, **all parent sets must exist before creating a child set**.

  **Example:**
  To create `FIZ:ER:FD`, the following sets must be created in order:

    1. `FIZ`
    2. `FIZ:ER`
    3. `FIZ:ER:FD`

  If a required parent set is missing, the backend responds with **HTTP 400 (Bad Request)**.
