# kora-fakes

Один Go-процесс, который на портах по умолчанию изображает внешние зависимости Kora. Нужен для тренировочного прогона AOT-кэша JDK 25 (`-XX:AOTCacheOutput`): с ним `init` графа проходит без настоящей инфраструктуры. Готов за ~10 мс, занимает ~11 МБ RSS. Это один статический бинарник.

Это фейки, а не эмуляторы. Каждый отвечает ровно настолько, чтобы клиент подключился и компонент Kora стартовал. Данные почти не хранятся.

## Что покрыто

| Порт | Зависимость | Модули Kora | Реализация |
|---|---|---|---|
| 5432 | Postgres | `database-jdbc`, `database-jdbc-postgres`, `database-flyway`, `database-liquibase`, `scheduling-db-scheduler`, `camunda-engine-bpmn` | своя: [pg.go](pg.go), [pgtable.go](pgtable.go), [pgparams.go](pgparams.go), [pgscram.go](pgscram.go) |
| 9042 | Cassandra | `database-cassandra` | своя, CQL v4: [cql.go](cql.go), [cqlschema.go](cqlschema.go) |
| 6379 | Redis | `redis-lettuce`, `cache-redis-lettuce`, `resilient-kora-distributed-redis-lettuce` | `alicebob/miniredis` |
| 9092 | Kafka | `kafka` | `twmb/franz-go/pkg/kfake` |
| 9000 | S3 | `s3-client-aws`, `s3-client-kora` | `johannesboyne/gofakes3` |
| 26500 | Zeebe gateway, gRPC | `camunda-zeebe-worker` | своя: [grpc.go](grpc.go) |
| 8088 | Zeebe REST | `camunda-zeebe-worker` | своя: [http.go](http.go) |
| 4317 | OTLP gRPC | `opentelemetry-tracing-exporter-grpc` | [grpc.go](grpc.go) |
| 4318 | OTLP HTTP | `opentelemetry-tracing-exporter-http` | [http.go](http.go) |
| 50051 | любой gRPC-сервис | `grpc-client` | [grpc.go](grpc.go) |

**Не покрыто:**
- **JMS.** Модуль `jms` получает `ConnectionFactory` от приложения, протокол зависит от брокера (OpenWire, Artemis core, AMQP). Контейнер слушателя подключается в фоне и повторяет попытки, `init` от этого не падает.
- **HTTP- и SOAP-клиенты.** На старте они в сеть не ходят, фейк им не нужен.

## Поведение

**Postgres** изображает пустую базу, которая помнит, что в неё записали:
- поддерживает простой и расширенный протокол, SCRAM-SHA-256 (`-pg-password`, по умолчанию `postgres`), бинарные параметры;
- `CREATE TABLE` запоминает таблицу. `INSERT` хранит строки. `SELECT`, `UPDATE` и `DELETE` по одной таблице фильтруют строки по условиям `колонка = значение`, соединённым через `AND`, остальные условия пропускаются;
- `SELECT` по таблице, которой нет, даёт ошибку `42P01`, как настоящая пустая база, — на этом построена проверка таблицы блокировок Liquibase;
- запросы к системным каталогам, `JOIN` и подзапросы возвращают пустой результат. `SELECT` без `FROM` и агрегаты возвращают одну строку;
- с `-pg-state <file>` таблицы сохраняются в файл при выходе и загружаются при старте. Так второй прогон идёт по уже мигрированной базе, как боевой старт.

**Cassandra** изображает узел Cassandra 4.1:
- отклоняет DSE v2, DSE v1 и v5, драйвер откатывается на v4;
- просит пароль и принимает любой (`-cql-auth`);
- отдаёт `system.local` и `system_schema.keyspaces` с keyspace из `-cql-keyspaces` и из `USE`;
- остальное — пустые результаты.

**gRPC** не знает proto-файлов:
- унарный вызов получает пустое сообщение, это валидное значение по умолчанию для любого типа ответа;
- `ActivateJobs` и `StreamActivatedJobs` висят до отмены клиентом;
- `Topology` и `DeployResource` шлюза Zeebe закодированы вручную, без них `KoraZeebeClient` не стартует.

## Флаги

У каждой зависимости свой флаг. Пустой адрес (или `-kafka=0`) выключает зависимость, например `-pg= -cql=`. `-v` пишет в лог каждый запрос Postgres, Cassandra и gRPC.

```bash
kora-fakes -v -cql-keyspaces=aot -pg-state=/tmp/pg-state.json
```

## Сборка

Нужен Go 1.24 или новее. Через `../kora-aot-app/scripts/build.sh` фейк собирается вместе с тестовым приложением. Отдельно:

```bash
CGO_ENABLED=0 go build -o kora-fakes .
```
