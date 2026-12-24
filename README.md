# Storm Movies · Java + Spring Boot 4 · GraalVM native image

The [Java + Spring Boot 4 example](https://github.com/storm-orm/storm-example-java-spring-boot-4)
compiled to a GraalVM native image: the same IMDB movie browser with search,
genres, people, statistics, and a watchlist, but as a binary that starts in a
fraction of a second, connects to PostgreSQL, validates the schema against the
entity model, and serves pages. No JVM, no warmup.

The application code is identical to the non-native example. What this project
adds is the reachability metadata a Storm application needs under GraalVM's
closed-world analysis, all of it in one small class described below.

## Why Storm fits a native image

GraalVM is hostile to classic ORMs: runtime bytecode generation, lazy-loading
entity proxies, and reflective entity construction all need extensive metadata,
or simply do not work. Storm avoids those mechanisms by design:

- **Entities are immutable records.** No runtime-generated entity proxies,
  no persistence context weaving.
- **Rows are constructed without reflection.** The metamodel annotation
  processor generates an `Instantiator` per record at compile time, discovered
  via `ServiceLoader`. In the native image these are ordinary compiled classes.
- **Queries are built against the compile-time metamodel** (`Movie_`,
  `Principal_.person`, ...), and SQL templates are turned into SQL text and
  values at compile time, so query construction needs no introspection either.

Storm ships everything it needs itself: storm-core and storm-foundation carry
GraalVM reachability metadata for their internal proxies and resources, and
storm-spring contributes Spring AOT hints that register every entity and
repository automatically, driven by the compile-time type index. The result
types a query selects into, marked `@GenerateMetamodel`, such as
`GenreMovieCount` or `FilmographyEntry`, are registered with them, so they need
no hints of their own. On GraalVM for JDK 24 and up, Storm writes a class for
each repository interface during the image build, so the image calls the
repository directly and keeps only the methods the app uses; on an older
GraalVM each repository is a JDK proxy. Repository scanning registers
AOT-compatible FactoryBean definitions, so scanned repositories work in a
native image without any configuration.

What is left is declared in
[`ApplicationRuntimeHints`](src/main/java/st/orm/demo/imdb/ApplicationRuntimeHints.java),
and all of it is application-level, not Storm-level:

| Hint | Why |
|---|---|
| Template-facing types | Thymeleaf evaluates expressions through SpEL, which reflectively invokes methods on whatever templates touch: `#numbers`-style utility objects and JDK value and collection types (even `String.isEmpty()`). |
| Jackson 3 `JsonMapper` | Spring resolves it reflectively when building the HTTP message converters. |
| View models | View and API models that Storm does not select into, read reflectively by Thymeleaf/SpEL and the serialization infrastructure. |
| Arrays of view models and result types | Jackson resolves the element type of a `List<T>` component through the array class `T[]`, which a native image holds only when it is registered. |

## Stack

- Java 21, Spring Boot 4.1 (WebMVC + Thymeleaf, virtual threads enabled)
- Storm ORM (`storm-spring-boot-starter` + `storm-java`) with the
  annotation-processor metamodel generator and `sql(...)` SQL templates
- PostgreSQL 17 (Docker Compose) with Flyway migrations
- Jackson (`storm-jackson3`) for the JSON APIs and cache values, including
  Storm's `Ref` serialization
- JUnit 5 + `storm-test` on H2 for repository tests, Playwright for interface tests
- **GraalVM for JDK 25** (any GraalVM for JDK 23+ works; Spring Boot 4
  writes its AOT metadata in the consolidated `reachability-metadata.json`
  format, which older GraalVM releases do not read)

## SQL templates

Where a query needs SQL the query builder does not cover, the repositories write
it with `sql(...)`: a string literal is SQL text, and every `${expression}` in it
is a value, a table or a metamodel path. Storm's compiler plugin, which the Storm
Gradle plugin puts on the annotation processor path, rewrites each call at compile
time into its SQL text and its values, so the values are always bound as
parameters and the templates are injection-safe by construction. It runs on any
JDK from 21 up, without preview flags.

## Running the application

Prerequisites: JDK 21 or later, Docker, and a GraalVM for JDK 23+ for the native build.

```bash
# 1. Start PostgreSQL. This is the same Compose stack as the non-native
#    example, so a database imported by either project is shared by both.
docker compose up -d

# 2. Compile the native image (a few minutes)
GRAALVM_HOME=/path/to/graalvm ./gradlew nativeCompile

# 3. Run the binary. On an empty database the first start imports the IMDB
#    dataset: movies with at least 1,000 votes, with their genres, cast, crew
#    and ratings. The ~1.2 GB of dataset files are downloaded once and cached
#    in ./data; afterwards the import is skipped.
./build/native/nativeCompile/storm-imdb-graalvm

# 4. Open the app
open http://localhost:8080
```

The application also still runs on the JVM with `./gradlew bootRun`.

Measured on an Apple M-series MacBook, same application and database:

| | Startup | Dataset import | Artifact |
|---|---|---|---|
| Native image | 0.25 to 0.4 s | 98 s | 119 MB self-contained binary |
| JVM (`java -jar`, JDK 21) | 2.5 s | 81 s | jar + JVM |

The native startup includes Flyway, the Hikari pool, and Storm validating all
entities against the live database schema. The import, 1.5 million rows through
Storm's batch inserts, is faster on the JVM: a run that long gives the JIT time
to pay off.

To start over with an empty database:

```bash
docker compose down -v
```

Movie posters, person photos, and plot summaries are fetched at runtime from
the IMDB suggestion API and the Wikipedia REST API, so the app looks best with
internet access.

## Project layout

```
src/main/java/st/orm/demo/imdb/
├── ApplicationRuntimeHints.java  The application's native-image hints (see above)
├── model/          Storm entities (@PK, @FK), as records
├── repository/     EntityRepository interfaces with QueryBuilder queries
├── service/        Business logic in Storm transaction(...) blocks,
│                   plus the streaming IMDB importer
├── web/            MVC controllers (pages) and REST controllers (/api/**)
└── serialization/  Jackson support: custom serializers and the
                    JSON-serialized Spring cache
src/main/resources/
├── db/migration/   Flyway schema (V1__create_schema.sql)
├── templates/      Thymeleaf views
└── static/         CSS, JS, images
```

## What to look at

Each part of the app demonstrates a Storm feature:

- **Entities** (`model/`): immutable records with `@PK`, `@FK`, `@UK`, and
  composite keys (`MovieGenre`, `Principal`). `MovieView` and `PersonGallery`
  hold their foreign keys as `Ref`, so writing one never joins the referenced
  graph. Each table has one entity, and the list pages, search and
  suggestions read it too.
- **Repositories** (`repository/`): `EntityRepository` interfaces with default
  methods using the type-safe QueryBuilder and generated metamodel
  (`Movie_.startYear`, `Principal_.person`). Aggregations return plain records;
  computed expressions use `sql(...)` templates with metamodel references.
- **Transactions** (`service/`): Storm's programmatic `transaction(...)` API
  at the service level, with `TransactionOptions` for the read-only request
  boundaries. `MovieService.viewMovie` is the one declarative `@Transactional`
  example: both run through the same Spring transaction manager, so they
  compose freely. The gallery service keeps Spring's programmatic
  `TransactionTemplate` for its split fetch/store boundary.
- **Observability** (`application.yaml`): every query and transaction is
  reported as a Micrometer Observation (`storm.query`, `storm.transaction`),
  surfaced by Actuator at `/actuator/metrics/storm.query`. Query observations
  follow the OpenTelemetry database semantic conventions, and the trace
  context rides along as a SQL comment on every statement.
- **Reading in windows** (`service/PersonGalleryService.java`, `repository/PersonGalleryRepository.java`):
  the scheduled gallery refresh walks the stale galleries with `windows(size)`.
  Each window is one statement that has closed before the loop sees it, so the
  connection is free while the loop resolves the persons and calls Wikimedia,
  and every window is written back in one upsert. A result stream is the shape
  for consuming rows; this is the shape for a loop that needs the database.
- **Streaming import** (`service/ImdbDataImporter.java`): a `Stream`-based
  pipeline that parses TSV rows into entities and hands them to Storm's batch
  insert, one pass per file, without materializing entity lists.
- **SQL logging** (`application.yaml`): the performance log summarises what each
  request cost the database, the slow log reports a single execution that takes
  too long, with its call site and how it compares to what its shape typically
  costs. Both thresholds are set for production, so the logs stay quiet until
  something is wrong; `/actuator/storm` reads and retunes them on the running
  application.
- **Schema validation**: on by default. The starter verifies every entity
  against the live database schema at startup;
  `EntitySchemaValidationTest` does the same in the test suite.
- **Serialization** (`serialization/`, `web/` API models): Storm entities
  serialized with Jackson for the REST endpoints (`Ref` fields via
  `storm-jackson3`, `BigDecimal` and `Instant` via field serializers), and a
  Spring cache that stores values as serialized JSON to prove entities survive
  the round-trip (`CacheConfiguration.java`).

## Testing

```bash
./gradlew test
```

Repository tests run on an in-memory H2 database via `@StormTest`. Tests receive
an `ORMTemplate` and a `SqlCapture` as parameters, so they can assert on the SQL
Storm generates. `EntitySchemaValidationTest` runs on PostgreSQL instead, through
`@StormTest(database = POSTGRESQL)`: Storm starts a Testcontainers-managed
PostgreSQL once per test run and applies the Flyway migration to it, so the
entities are validated against the schema and dialect the application deploys
with. `WatchlistSliceTest`, the `@DataStormTest` slice, runs on that container too,
through `@DataStormTest(database = POSTGRESQL)`, because the migration it applies
is written for PostgreSQL. These two tests need Docker, like running the
application does.

The Playwright interface tests run against a live application:

```bash
./gradlew installPlaywrightBrowsers   # once
./gradlew bootRun                     # in one terminal
./gradlew e2eTest                     # in another
```

## Configuration

Everything lives in `src/main/resources/application.yaml`. The defaults match
the Compose file (database `imdb`, user/password `storm` on `localhost:5432`).
Import behavior is tunable under `imdb.import` (cache directory, minimum vote
count, dataset base URL).
