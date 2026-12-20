# FIZ-OAI-Backend

This repository provides the backend service for the FIZ-OAI system, leveraging Cassandra for data persistence and Elasticsearch for search capabilities.

## Prerequisites

- Java JDK 25
- Tomcat 11
- Apache Maven
- Cassandra 4.1
- Elasticsearch 9.5
- Docker (for integration testing)

## Building the Project
This project uses Maven for build management. Ensure Maven is installed and properly configured.

To build the project, run:

```bash
mvn clean package -U -Djavax.xml.accessExternalDTD=all -Djavax.xml.accessExternalSchema=all
```

The `package` phase also writes a CycloneDX SBOM to `target/bom.json` and `target/bom.xml`
(or run `mvn cyclonedx:makeBom` on its own). It lists only what ships in the WAR: compile and
runtime scope, no test or provided dependencies. The BOM is not attached to the build, so
`mvn deploy` doesn't upload it.

To run all test :

```bash
mvn clean verify -U -Djavax.xml.accessExternalDTD=all -Djavax.xml.accessExternalSchema=all
```


## Configuration
The project configuration is managed through a `properties` file named `fiz-oai-backend.properties`, stored in the Tomcat conf folder. 
An example configuration with essential settings is provided below:

```properties
cassandra.keyspace=fizoaibackend1
cassandra.nodes=cassandra:9042
cassandra.username=cassandra
cassandra.password=CHANGEME
cassandra.replication.factor={ 'class' : 'SimpleStrategy', 'replication_factor' : 1 }
cassandra.datacenter=datacenter1

elasticsearch.host=elasticsearch-oai
elasticsearch.port=9200
# Decide if complete reindexing-process should stop when indexing one single Item fails.
elasticsearch.reindexAllStopOnException=false
# When a written item becomes visible to searches: true (default), wait_for, false
#elasticsearch.refreshOnWrite=true

class.impl.search=de.fiz.oai.backend.service.impl.EsSearchServiceImpl

# Decide if deleted records persist in the database.
# Possible values: persistent, transient, no
# See https://www.openarchives.org/OAI/openarchivesprotocol.html#DeletedRecords
deletedRecord=persistent

set.pagination.size=200
```



### Key Configuration Parameters

- **Cassandra Settings**:
  - `cassandra.keyspace`: Defines the keyspace name.
  - `cassandra.nodes`: Specifies the Cassandra node addresses.
  - `cassandra.username` and `cassandra.password`: Authentication details.
  - `cassandra.replication.factor`: Cassandra replication strategy configuration.
  - `cassandra.datacenter`: Datacenter name for Cassandra.

- **Elasticsearch Settings**:
  - `elasticsearch.host`: Hostname or IP address of the Elasticsearch instance.
  - `elasticsearch.port`: Port on which Elasticsearch is running.
  - `elasticsearch.refreshOnWrite`: When an item that was written becomes visible to searches.
    A harvester must not miss a record because it has a datestamp but cannot be found yet.
    - `true` (default): the write refreshes the index and returns when the item can be found.
    - `wait_for`: the write waits for the regular refresh of Elasticsearch, about a second.
      Less load on Elasticsearch, slower writes.
    - `false`: the write does not wait; the item appears up to a second later. Only for a mass
      import into a repository that is not harvested meanwhile.

- **Deleted Records Management**:
  - `deletedRecord`: Defines how deleted records are managed in the database. Options are:
    - `persistent`: Deleted records persist.
    - `transient`: Deleted records persist temporarily.
    - `no`: Deleted records are not persisted.

    The oai-provider reads this setting from `GET /info/repository` and announces it in its
    Identify response, together with the earliest datestamp of all items.

- **Content check**:
  - Every content must be well-formed XML without a DOCTYPE. This is always checked and cannot
    be switched off: a client's content is answered with 400, and the result of a crosswalk is
    not stored, so the item does not get that format.
  - `content.formatCheck`: An optional check of a content against its format. OAI-PMH requires
    the root element of a record's metadata to have the namespace of its format and an
    `xsi:schemaLocation` that contains `schemaNamespace schemaLocation` of the format. If
    switched on, the backend checks this for content sent by a client and for the result of
    every crosswalk.
    - `off` (default): No check of namespace and schema location.
    - `warn`: The content is stored, the log names the problem.
    - `reject`: A client's content is answered with 400; the result of a crosswalk is not
      stored. Use it once the log shows no warnings in mode `warn`.

- **Datestamps**:
  - `item.acceptClientDatestamp`: Whether `POST /item` and `PUT /item/{identifier}` keep the
    `datestamp` of the item JSON. Default: `false`, the datestamp is always the time of the
    write. Set it to `true` only for an import that has to carry over existing datestamps
    (form `yyyy-MM-dd'T'HH:mm:ss'Z'`, anything else is answered with 400), and switch it off
    afterwards: harvesters ask for the changes since their last visit and never see an item
    that is written with an older datestamp.


##  Elasticsearch Index Management

Because Elasticsearch stores the mapping of Sets and Metadata Formats per record for high-performance OAI-PMH harvesting, changes to the repository structure require a manual reindexing of the Elasticsearch cluster.
When to Rebuild the Index

A full index rebuild is mandatory after performing CUD operations on core OAI-PMH structures via the REST API:

    Set Changes: Adding, updating, or deleting OAI Sets.

    Crosswalk/Format Changes: Modifying existing metadata formats or changing how records are mapped (crosswalks) to those formats.
### How to Rebuild

Maintainers must trigger the reindexing process manually via the following REST endpoint:
HTTP

POST http://localhost:8080/oai-backend/reindex/start

⚠️ Performance Impact: For large repositories, reindexing can take several hours. The system builds a completely new index in the background. The existing index remains active and continues to serve OAI-PMH requests while the rebuild is in progress. Items may be written during the rebuild: every write is repeated on the new index. `GET /reindex/status` shows how many items could not be indexed ("Failed elements"); they keep the document they had, and the log names them.


## Running the Application
Once built, copy the war file into the webapps folder of a Tomcat 11 server:
Make sure your Cassandra and Elasticsearch instances are running and accessible based on your configuration.

## Initialisation
The backend needs a Cassandra keyspace initialized. Here is a suggestion how you can setup the keyspace:

```Create Cassandra keyspace
cqlsh cassandra 9042 -u cassandra -p cassandra -e "CREATE ROLE IF NOT EXISTS fizoaibackend WITH SUPERUSER = false AND LOGIN = true AND PASSWORD = '@@PASSWORD@@';"
cqlsh cassandra 9042 -u cassandra -p cassandra -e "CREATE KEYSPACE IF NOT EXISTS fizoaibackend WITH replication = {'class': 'SimpleStrategy', 'replication_factor': '1'};"
cqlsh cassandra 9042 -u cassandra -p cassandra -e "GRANT ALL PERMISSIONS ON KEYSPACE fizoaibackend to fizoaibackend;"
```

## REST-API
A raw JSON overview of the REST-API endoints can be found under this endpoint

```Swagger OpenAPI
http://localhost:8080/oai-backend/openapi.json
```


## Contributing

Contributions are welcome! Please open an issue or submit a pull request.

## License

See the `LICENSE` file in the repository for license information.

