# Changelog

All notable changes to this project will be documented in this file.

## [Unreleased]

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
