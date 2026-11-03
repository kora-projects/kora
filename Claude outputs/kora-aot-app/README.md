# kora-aot-app

Тестовое приложение на Kora, в котором подключены все модули, работающие с внешними системами. На нём проверяется тренировочный прогон AOT-кэша на [kora-fakes](../kora-aot-fakes/README.md) и режим `-Dkora.aot.training=true` (ветка `feature/aot-training-mode`).

## Модули

- **Postgres:** `database-jdbc-postgres`, `database-flyway` (схема `app`), `database-liquibase` (схема `public`), `scheduling-db-scheduler`, `camunda-engine-bpmn`, `camunda-rest-undertow`.
- **Остальные внешние системы:**
  - `database-cassandra`;
  - `kafka` (листенер, паблишер и транзакционный паблишер);
  - `jms` с ActiveMQ;
  - `cache-redis-lettuce`, `resilient-kora-distributed-redis-lettuce`;
  - `s3-client-aws`, `s3-client-kora`;
  - `grpc-server`, `grpc-client`;
  - `camunda-zeebe-worker`;
  - `opentelemetry-tracing-exporter-grpc`.
- **Без внешних систем:** `scheduling-jdk`, `scheduling-quartz`, `http-server-undertow`, `http-client-apache`, `micrometer-module`.

Граф — около 430 узлов. Компоненты описаны в [Services.java](src/main/java/aot/Services.java) и [Integrations.java](src/main/java/aot/Integrations.java), адреса по умолчанию — в [application.conf](src/main/resources/application.conf).

## Режим тренировки

`-Dkora.aot.training=true` в `KoraApplication.run`:
- **Граф не валится от падения одного компонента.**
  - Упал `Lifecycle.init()` или перехватчик (например, миграция Flyway) — объект остаётся в графе, его зависимые создаются и инициализируются дальше.
  - Упала фабрика и объекта нет — пропускаются только его зависимые.
  - В конце в лог пишется сводка `AOT training: ...`.
- **После `init` приложение выходит с кодом 0.** `release` выполняется в хуке остановки, JVM при выходе пишет кэш.

- **Отдельный конфиг не нужен.** Обязательная ссылка `${VAR}`, которую ничего не разрешает, получает заглушку вместо ошибки, и в лог пишется `AOT training: config reference '${VAR}' at path ... is not set`.
  - Адреса указывают на стандартные порты на localhost, их и слушает `kora-fakes`: `jdbcUrl` → `jdbc:postgresql://127.0.0.1:5432/postgres`, `bootstrap.servers` → `127.0.0.1:9092`, `contactPoints` → `127.0.0.1:9042`, `lettuce.uri` → `redis://127.0.0.1:6379`, Zeebe → `26500` и `8088`, OTLP → `4317`, gRPC-клиент → `50051`, прочие `url`/`endpoint` → `http://127.0.0.1:9000`.
  - Логин и пароль — `postgres`, `dc` — `datacenter1`, keyspace и любая другая строка — `kora`.
  - Если на месте заглушки ожидается число, логическое значение, `Duration` или enum, подставляется значение по умолчанию для типа: порт 0, остальные числа 1, `false`, 1 с, первая константа enum.
  - Заданные переменные окружения и system properties по-прежнему важнее.
- **Ожидание ограничено** сроком `kora.aot.training.stageTimeout`: это длительность, по умолчанию `2s`, допустимы и `500ms`, `1m`, `PT2S`. Граф ждёт создание узла не дольше этого срока, считая с момента, когда готовы его зависимости.
  - Если объект уже создан, зависимые получают его, а `init` и перехватчики доделываются в фоне.
  - Если объекта нет, пропускаются его зависимые.
  - После прохода по графу фоновая работа получает ещё один такой срок, и `release` при выходе ограничен им же.

```bash
java -XX:AOTCacheOutput=app.aot -Dkora.aot.training=true -cp ... aot.Application
java -XX:AOTCache=app.aot -cp ... aot.Application
```

Конфиг приложения устроен как боевой: все адреса и учётные данные заданы обязательными переменными окружения. Для настоящих сервисов они собраны в [scripts/real.env](scripts/real.env), а тренировка на фейках обходится совсем без переменных.

## Скрипты

Скрипты рассчитаны на WSL или Linux. Исходники копируются в `$KORA_AOT_HOME` (по умолчанию `~/kora-aot`): jar с `/mnt/c` читаются медленнее и искажают замер. Kora нужна в mavenLocal: `KORA_VERSION=2.0.0-AOT ./gradlew publishToMavenLocal`.

| Скрипт | Что делает |
|---|---|
| `build.sh` | собирает `kora-fakes` и приложение |
| `train.sh <label>` | тренировочный прогон на фейках. `FAKES_FLAGS` передаётся фейку, например `-pg= -cql=`, чтобы проверить падение компонентов. `NO_FAKES=1` — без фейков |
| `run.sh <label> <cache\|none> [runs]` | замер старта и подсчёт классов из кэша |
| `deps-up.sh`, `deps-wait.sh` | настоящие Postgres, Redis, Kafka, Cassandra и MinIO в Docker |
| `experiment.sh` | кэш F на фейках против кэша R на настоящих сервисах, оба по мигрированной базе |
| `diff.sh`, `timings.sh`, `startup-cost.sh` | разбор результатов |
