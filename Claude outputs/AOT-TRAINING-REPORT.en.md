# AOT cache training for Kora without real infrastructure

## Summary

The JDK 25 AOT cache (`-XX:AOTCacheOutput` / `-XX:AOTCache`, JEP 483/514/515) roughly halves the startup of a Kora application, but it has to be recorded in a training run of the real application. Until now, that meant running the application with all of its databases and brokers available, through docker-compose or black-box tests.

This work makes a training run a one-line command with no infrastructure and no separate config:

```bash
kora-fakes &
java -XX:AOTCacheOutput=app.aot -Dkora.aot.training=true -cp ... Application
```

There are two parts:

- **`kora-fakes`.** A single Go binary that impersonates every external dependency of Kora on its default port. It is ready in about 8 ms and uses about 11 MB of memory.
- **A training mode in Kora.** Enabled with `-Dkora.aot.training=true`, it does four things:
  - keeps initializing the graph when a component fails;
  - bounds every wait;
  - fills unset `${VAR}` config references with placeholders;
  - exits right after init.

**Result:** a cache trained against the fakes, with no environment variables at all, starts an application with 428 graph nodes as fast as a cache trained against real services:

| Cache | Init of the graph | Classes not served from the cache |
|---|---:|---:|
| none | 2959 ms | 19 778 |
| trained against `kora-fakes`, no environment | **1945 ms** | 419 |
| trained against real Postgres, Redis, Kafka, Cassandra and MinIO | **1954 ms** | 356 |

The measurements were taken in WSL2 on JDK 25.0.4 with 24 CPUs. Each value is the median of 5 starts against the real containers. Both caches were trained on an already migrated database, like a production start.

## Where things are

| What | Where |
|---|---|
| Training mode, config placeholders, Cassandra fix | commit `a6196f084` on branch `feature/aot-training-mode`, on top of `bugfix/graph-refresh-failed-condition`, not pushed |
| Liquibase analytics setting (`liquibase.analyticsEnabled`, `false` by default) | commit `6f6f8f1f4` on branch `feature/liquibase-analytics-config`, from `master`, not pushed |
| Go fakes | [kora-aot-fakes/](kora-aot-fakes/README.md) |
| Test application with every Kora module that talks to an external system, plus experiment scripts | [kora-aot-app/](kora-aot-app/README.md) |
| Earlier report in Russian, with the intermediate experiments | [AOT-TRAINING-FAKES-REPORT.md](AOT-TRAINING-FAKES-REPORT.md) |
| Graph optimization report that started this work | [GRAPH-OPTIMIZATION-REPORT.md](GRAPH-OPTIMIZATION-REPORT.md) |

## How the AOT cache constrains the design

These properties of the JDK cache decided most of the choices below:

- **The cache records only what the training run loads.** That means classes loaded and linked by the built-in class loaders, lambda and `invokedynamic` call sites, and method profiles. A class that the training run never touches is loaded the normal way in production.
- **The cache is written when the JVM exits,** even after a failed start. The application has to leave on its own once it is initialized.
- **The classpath has to match.** The production classpath has to equal the training classpath or extend it. In-JVM fakes, test classpaths (`KoraAppTest`, Testcontainers in JUnit) and extra agent jars therefore do not work: the cache would describe another application. Fakes have to live outside the JVM.
- **Classes changed by a Java agent are not cached.** Mocking JDK networking with ByteBuddy or Mockito inline mocks would drop exactly the classes worth caching.
- **Every cached class is loaded at startup** with `AOTClassLinking`. "Load every class of every jar" makes startup slower, not faster.

## Part 1: `kora-fakes`

[kora-aot-fakes/](kora-aot-fakes/README.md): one Go process, one port per dependency, all of them optional through flags.

| Port | Dependency | Kora modules | Implementation |
|---|---|---|---|
| 5432 | Postgres | `database-jdbc`, `database-jdbc-postgres`, `database-flyway`, `database-liquibase`, `scheduling-db-scheduler`, `camunda-engine-bpmn` | own, on top of `pgx/v5/pgproto3` |
| 9042 | Cassandra | `database-cassandra` | own, CQL native protocol v4 |
| 6379 | Redis | `redis-lettuce`, `cache-redis-lettuce`, `resilient-kora-distributed-redis-lettuce` | `alicebob/miniredis` |
| 9092 | Kafka | `kafka` | `twmb/franz-go/pkg/kfake` |
| 9000 | S3 | `s3-client-aws`, `s3-client-kora` | `johannesboyne/gofakes3` |
| 26500 / 8088 | Zeebe gateway, gRPC and REST | `camunda-zeebe-worker` | own |
| 4317 / 4318 | OTLP collector, gRPC and HTTP | `opentelemetry-tracing-exporter-grpc` / `-http` | own |
| 50051 | any gRPC service | `grpc-client` | own |

**Not covered:**
- **JMS.** The `jms` module takes the `ConnectionFactory` from the application, so the protocol depends on the broker (OpenWire, Artemis core, AMQP). The listener container reconnects in the background, so `init` does not fail without a broker.
- **HTTP and SOAP clients.** They do not need a fake: Kora clients connect lazily.

### Postgres fake

It behaves like an empty database that remembers what was written into it:

| Feature | Why it was needed |
|---|---|
| Simple and extended protocol, `SSLRequest`/`GSSEncRequest` refused with `N` | pgjdbc, Hikari, Flyway and Liquibase use both protocols |
| SCRAM-SHA-256, password set by `-pg-password` (default `postgres`) | Without SCRAM, pgjdbc never loads its SCRAM classes and JDK crypto. The cache trained without it missed about 45 classes |
| Binary parameters decoded by OID: `int2/4/8`, `bool`, `float`, `timestamp(tz)`, `date`, `uuid`, `bytea` | pgjdbc sends numbers in binary format. Stored raw, they made Flyway fail with `22003` |
| Row store: `CREATE TABLE`, `INSERT ... VALUES`, single-table `SELECT`/`UPDATE`/`DELETE` filtered by `column = value` conditions joined with `AND` | Camunda inserts the `admin` user and reads it back. Flyway and Liquibase read their history and lock tables |
| `42P01 relation does not exist` for a `SELECT` from a table never created | Liquibase finds out that its lock table does not exist yet from the error of `SELECT COUNT(*)` |
| `UPDATE` returns the real row count | Liquibase takes its lock with `UPDATE ... WHERE LOCKED = FALSE` and expects exactly one row |
| Aggregates over an empty table: `COUNT` → 0, `MAX`/`MIN` → NULL | Liquibase reads `MAX(ORDEREXECUTED)` and expects one row |
| `-pg-state <file>` keeps the tables between runs | A second run goes through the "migrations already applied" path, like production: `no changesets to execute`, and the Flyway history validates |

Catalog queries (`getTables`, `getColumns`), joins and subqueries return no rows. A `SELECT` without `FROM` returns one row with plausible values, for example `version()`, `current_user` and `SHOW transaction_isolation`.

### Cassandra fake

It impersonates a single Cassandra 4.1 node:

- **Protocol.** It rejects DSE v2, DSE v1 and v5 with the same message as a real node, so the driver falls back to v4.
- **Authentication.** It asks for `PasswordAuthenticator` and accepts any credentials (`-cql-auth`).
- **Schema.** It answers `system.local` (`host_id`, `tokens`, `rpc_port` and so on) and `system_schema.keyspaces` with the keyspaces from `-cql-keyspaces` and from `USE`. This is enough for the driver to build its token map and replication strategies.
- **Everything else** gets an empty result. `PREPARE` and `EXECUTE` are supported.

### gRPC fake

It knows no proto files:
- a unary call gets an empty message, which is a valid default of any response type;
- `ActivateJobs` and `StreamActivatedJobs` stay open until the client cancels them;
- the Zeebe `Topology` (one healthy broker leading one partition) and `DeployResource` responses are encoded by hand with `protowire`, because `KoraZeebeClient` checks the brokers when `initializationFailTimeout` is set.

The same server listens on 26500 (Zeebe), 4317 (OTLP) and 50051 (generic service).

## Part 2: training mode in Kora

Commit `a6196f084` on branch `feature/aot-training-mode`: 13 files, about 800 lines including tests. Without `-Dkora.aot.training=true` nothing changes.

### Failure tolerance (`GraphImpl`)

Normally the first failure cancels every node that has not started yet. That is correct for production, but in a training run the classes of every later component are lost. In a training run:

| Failure | Behavior |
|---|---|
| `Lifecycle.init()` fails | The object stays in the graph, its dependents are created and initialized, and it is released on exit |
| An interceptor fails, for example a Flyway or Liquibase migration | The node keeps the object as it was before that interceptor, and the next interceptors still run |
| An interceptor node is not created | The interceptor is skipped and the node is created without it |
| A factory fails | There is no object, so only its dependents are skipped. Unrelated nodes initialize as usual |

After init, one summary is logged: nodes kept after a failure, nodes not created, nodes skipped because of them. `refresh` keeps its normal behavior. A `refresh` from node 0 is not treated as init.

### Bounded waits (`kora.aot.training.stageTimeout`)

The property takes a duration: `2s` by default, also `500ms`, `1.5s`, `1m`, ISO `PT2S`, or a plain number in milliseconds.

- **Creating a node.** The graph waits for the node's own work no longer than the timeout, counted from the moment its dependencies are ready, so a slow ancestor does not use up the time of its descendants. If the object is already created by then, its dependents get it and its `init` and interceptors continue in the background. If there is no object, its dependents are skipped.
- **Background work.** After the pass over the graph, it gets one more timeout before the run exits, so that its classes still get into the cache.
- **`release`.** The release on exit is bounded by the same timeout.

A config with minimal timeouts was considered and rejected:
- the longest wait seen, the 10 s Hikari `connectionTimeout`, comes from a `default` method of the config interface and never passes through the config;
- every driver has its own retry loops.

Bounding waits in the graph covers all of them.

| Training run | Before | After |
|---|---:|---:|
| against the fakes, no environment | 15.3 s (init 4.6 s) | 14.3 s (init 4.0 s) |
| no dependency and no environment at all | 62 s (init 51 s) | 13.6 s (init 7.0 s) |

About 8.7 s of every run is the JDK assembling the cache in a child process after the application exits. Kora cannot change that.

### Config without a separate file (`config-common`, `config-hocon`)

In a training run, a required `${VAR}` that nothing resolves gets a placeholder instead of failing the config, and a warning names the reference and the value used:

- **Where it happens.** HOCON is resolved with `allowUnresolved`, so unset references reach the Kora resolver (`ConfigResolverUtils`), which serves both HOCON and YAML.
- **Strings.** They are picked by the key and the reference name:

  | Key | Placeholder |
  |---|---|
  | `jdbcUrl` | `jdbc:postgresql://127.0.0.1:5432/postgres` |
  | `bootstrap.servers` | `127.0.0.1:9092` |
  | `contactPoints` | `127.0.0.1:9042` |
  | Redis and Lettuce URI | `redis://127.0.0.1:6379` |
  | Zeebe | `26500` and `8088` |
  | OTLP | `4317` |
  | gRPC client | `50051` |
  | other `url`, `uri`, `endpoint`, `address`, `host` | `http://127.0.0.1:9000` |
  | user and password | `postgres` |
  | `dc` | `datacenter1` |
  | keyspace and any other string | `kora` |

  The placeholders are the default ports of each technology on localhost, which is exactly where `kora-fakes` listens.
- **Typed values.** A number, boolean, `Duration` or enum read from a placeholder gets the default of its type: port 0, other numbers 1, `false`, 1 s, the first enum constant. An object read from a placeholder is empty.
- **Precedence.** Set environment variables and system properties always win.

The test application config was rewritten like a production config: 24 required environment variables and no defaults. The F cache was trained with none of them set, and every node of the graph initialized.

### Fix in `database-cassandra`

Kora configures the DataStax driver programmatically, but `new DefaultProgrammaticDriverConfigLoaderBuilder()` also parsed and resolved the whole `application.conf`. An unset `${VAR}` anywhere in the application config failed the Cassandra session, and not only in training: any HOCON reference the driver cannot resolve on its own does it. The driver now gets only its `datastax-java-driver` section of the config and its `reference.conf`.

## Verification

### Unit tests

| Module | Tests | Result |
|---|---|---|
| `core:application-graph` | `AotTrainingGraphTest` (8):<br>• failed init keeps the node and its dependents<br>• failed factory skips only its dependents<br>• failed interceptor keeps the object before it<br>• missing interceptor is skipped<br>• `refresh` still fails<br>• normal mode still stops on a failure<br>• slow init is handed over after the timeout<br>• slow factory is not created | pass |
| `core:application-graph` | `AotTrainingTest` (3): default, units and ISO, invalid value names the property | pass |
| `core:application-graph` | existing `GraphTest` (41) | pass |
| `config:config-hocon` | `AotTrainingHoconConfigTest` (3): address placeholders, typed defaults, normal mode still fails; plus the existing tests | pass |
| `config:config-common` | existing tests | 3 failures in `ConfigWatcherTest`, unrelated: Windows refuses to create a symlink without the privilege (`A required privilege is not held by the client`) |
| `database:database-cassandra` | compiled only | its tests need Testcontainers, which were not run on Windows |

### End-to-end on the test application

- **Training against the fakes.** The graph of 428 nodes initializes completely (`AOT training: every node of the graph is initialized`), with or without environment variables.
- **Training without Postgres and Cassandra.** Exit code 0 and a 141 MB cache. Six nodes were kept after failures: `CassandraSession`, `JdbcDataSource`, the Liquibase and Flyway interceptors, the Camunda engine and the Camunda user. The other 422 nodes initialized.
- **Training with nothing running.** Exit code 0, init 7.0 s instead of 51 s.
- **Second run with `-pg-state`.** It takes the migrated path: Liquibase reports `no changesets to execute`, and the fake loaded 55 tables from the state file.
- **Cache comparison against real containers.** See the summary table: F 1945 ms, R 1954 ms, no cache 2959 ms.

### Earlier, smaller application

The first experiments used a graph of 248 nodes before the Camunda, Zeebe, gRPC, JMS, Quartz and OTLP modules were added:
- the fake-trained and the real-trained caches started in 1731 ms and 1729 ms, against 2254 ms without a cache;
- 98% of the loaded classes came from the cache.

## What is still missing between the F and R caches

The F cache misses 212 classes that R has, and R misses 142 that F has. Most of them are hidden classes and proxies whose names change from run to run. About 70 classes make a real difference:

| Gap | Classes | Cause | How to close it |
|---|---:|---|---|
| db-scheduler | 15 | The real database has accumulated task rows, which the scheduler executes | Seed scheduler rows in the `-pg-state` file |
| Liquibase snapshot comparison, part of Flyway internals | ~25 | Catalog queries (`getTables`, `getColumns`) return no rows | Answer `pg_catalog` queries from the row store |
| Cassandra protocol v5 segments and CRC | 11 | The fake speaks only v4 | Implement v5 segment framing (CRC24 header, CRC32 payload) |
| Camunda, pgjdbc `PGbytea` | ~5 | Binary data paths | — |

At startup this is worth about 10–20 ms, about 1%.

## Findings along the way

| Finding | Impact | State |
|---|---|---|
| Liquibase 5 analytics sends telemetry at startup | +0.2–1.5 s per start, outliers up to 3.2 s, more than the whole gain of the AOT cache | `liquibase.analyticsEnabled`, `false` by default, on branch `feature/liquibase-analytics-config` |
| Liquibase is the largest startup cost even without analytics | about 1.2 s; JFR shows neither network (reads of 1–4 ms) nor much CPU | not investigated further |
| The Cassandra driver resolves the whole `application.conf` | an unset reference anywhere fails the session | fixed in `a6196f084` |
| The Cassandra driver waits about 2 s for a quiet Netty shutdown | every release takes about 2 s | not changed; bounded only in training |
| Zeebe and Camunda resource scanning ignores nested classpath directories | `classpath:bpm/zeebe` found no resources, `classpath:zeebe` worked | not reported upstream yet |
| `@Root @Component` on a record was not added to the graph, a class with the same constructor was | the component is silently missing | not verified as a processor bug |
| The debug log of the Kafka listener container did not appear with `io.koraframework.kafka = DEBUG` | the consumer did connect, which the loaded classes show | cause not found |
| The first build of the test application after a source sync sometimes failed with `SQL query placeholder has no matching method parameter`, the second passed | flaky incremental annotation processing | not investigated |
| A port conflict silently routes training to real services | one experiment was invalid until the scripts checked that the fake process is alive | handled in the scripts |

## Ideas for further improvement

### Kora

1. **Documentation.** Document the training mode and the `kora-fakes` workflow: Dockerfile stage, CI step, the classpath rule and the "same JDK build" rule.
2. **Build integration.** A Gradle task or plugin that runs the training against `kora-fakes` and puts `app.aot` next to the jar. Training could also be added to the Kora application template.
3. **Typed placeholders from the config schema.** The current string placeholders rely on framework key names. The config annotation processor knows the type and the owning module of every key, so a module could declare its training default next to the key (for example `@AotTrainingDefault`) instead of a central table in `config-common`.
4. **Placeholders for `UUID`, `Size`, `Period` and date/time mappers.** They still parse the placeholder string and fail.
5. **Built-in training traffic.** After init, a training run could call its own HTTP and gRPC endpoints once, so that the request path classes (Undertow handlers, JSON mappers, interceptors) are cached too. Startup is covered today, the first request is not.
6. **Per-module stage timeouts.** One timeout fits most nodes, but Liquibase legitimately takes about 2 s. Raising the timeout per node type, or excluding pure-CPU stages, would avoid handing over a node that is merely slow.
7. **Liquibase startup cost.** Find where the 1.2 s goes; it is the largest item of the whole startup.
8. **Cassandra release.** Make the driver shutdown quiet period configurable from Kora, so a normal stop does not always take 2 s.
9. **The lambda-vs-`switch` holder factories** from the graph report: they matter much less with the AOT cache (about 17 ms on 3000 nodes) but are still measurable without it.

### `kora-fakes`

1. **Postgres catalog answers** (`pg_class`, `pg_attribute`, `information_schema.columns`) from the row store, to close the Liquibase and Flyway gap.
2. **Cassandra v5 framing**, to close the protocol gap with Cassandra 4.x and 5.x clusters.
3. **A JMS fake** for at least one broker. ActiveMQ OpenWire is the most likely for `javax.jms`, AMQP 1.0 if the application uses Qpid JMS.
4. **More SQL dialects.** The JDBC module is not Postgres-specific, but only the Postgres wire protocol is faked. MySQL or MariaDB would be the next candidate.
5. **Optional row seeding** in the state file, so that schedulers and engines find work to execute during training.
6. **Distribution.** Publish the binary (GitHub releases, a scratch-based container image) so that a Dockerfile can `COPY --from` it.
7. **Kafka Schema Registry.** A minimal HTTP fake, if `kafka-avro` returns to the build.

### Measurement

1. **Measure on a real production service.** The test application is synthetic.
2. **Measure with 1–2 CPUs.** That is the typical container limit, and both training and startup depend on it.
3. **Measure the first request latency** with and without a cache, not only init.

## How to reproduce

The work directory is `$KORA_AOT_HOME`, `~/kora-aot` by default, on the Linux file system: jars read from `/mnt/c` slow down the measured start.

1. **Kora in mavenLocal**, from the checkout:

   ```bash
   KORA_VERSION=2.0.0-AOT ./gradlew publishToMavenLocal -x test -x javadoc
   ```

2. **Build** the fake and the test application. Needs Go 1.24+ and JDK 25:

   ```bash
   bash "Claude outputs/kora-aot-app/scripts/build.sh"
   ```

3. **Training run against the fakes.** No environment is needed:

   ```bash
   bash "Claude outputs/kora-aot-app/scripts/train.sh" F
   ```

4. **Full comparison** with real containers (needs Docker):

   ```bash
   bash "Claude outputs/kora-aot-app/scripts/deps-up.sh" && bash "Claude outputs/kora-aot-app/scripts/experiment.sh"
   ```

5. **Class difference** between the two caches:

   ```bash
   bash "Claude outputs/kora-aot-app/scripts/diff.sh" real-F real-R
   ```

`FAKES_FLAGS="-pg= -cql="` removes dependencies from the fake, to check the failure tolerance of a training run.
