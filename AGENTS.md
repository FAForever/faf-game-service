# AGENTS.md

Guidance for AI coding agents working in this repository: what you need to change code safely.

## What this is

`faf-game-service` is a Quarkus 4 / Java 25 service in the FAF backend. It owns the games: players hosting, joining
and reconnecting to custom games, games launched by other services (the matchmaker), the GPGNet messages between game
clients and the server, game listings, and recording games and their results in the database. All state lives in
memory: the active games (`GameRegistry`, one `GameHandler` per game), the online players and their sessions
(`PlayerRegistry`), and what each player is doing with games (`PlayerGameStateRegistry`: locked, starting or playing).

It talks to the lobby gateway, the clients and other services only through RabbitMQ. It consumes session state events,
client `game` commands, GPGNet messages, player lock and game launch requests from services, and schema requests. It
publishes messages for clients (game listings, launch responses, GPGNet messages), player lock and launch responses,
game launch success/failure and game results for other services, session requests, and the JSON schemas for its
commands. Game, player, map, mod and leaderboard data is read from and written to the FAF MariaDB database.

## Commands

Use the Gradle wrapper (`./gradlew` on POSIX, `.\gradlew.bat` on Windows).

| Task                                    | Command                                                                    |
|:----------------------------------------|:---------------------------------------------------------------------------|
| Compile (runs Error Prone and NullAway) | `./gradlew compileJava compileTestJava`                                    |
| Run all tests                           | `./gradlew test`                                                           |
| Run one test class                      | `./gradlew test --tests 'com.faforever.server.game.GameHandlerTest'`       |
| Skip the integration tests (no Docker)  | `./gradlew test -PskipIntegrationTests`                                    |
| Full build                              | `./gradlew build`                                                          |
| Dev mode                                | `./gradlew quarkusDev` (needs MariaDB and RabbitMQ, see `application.yml`) |

Dev Services are disabled (`quarkus.devservices.enabled: false`), so dev mode connects to the database and broker
configured by the `DATABASE_*` and `RABBITMQ_*` environment variables, by default on `localhost` (for example from the
FAForever gitops-stack Tilt setup).

## Layout

All code is in `src/main/java/com/faforever/server/`:

- `game/`: the core of the service.
    - `GameRegistry` owns the active `GameHandler`s, assigns game ids, sends game listings to new sessions and keeps the
      `faf.games` gauge. Each `GameHandler` is `@Dependent` and created per game with its `GameSetup` (bound through a
      `ScopedValue` while `GameRegistry.create` runs).
    - `GameHandler` is one game's state machine. Its state is guarded by the game lock (`withLock`), and its GPGNet
      messages are processed in order on its own single virtual thread executor (`@GpgMessageExecutor`, produced by
      `GpgMessageExecutorProducer`, queue bounded by `faf.max-message-queue-size`).
    - `GameSettings` (lobby options and slots), `GameResults` (reported results, desyncs, validity) and `GameListings`
      (the `game_info` a game is listed as, and who sees it) hold the per-game logic `GameHandler` delegates to.
    - `PlayerGameStateRegistry` owns every transition of a player's `PlayerGameState` (`Locked`, `Starting`, `Playing`;
      no entry means free).
    - `GameMessageHandler` handles client `game` commands (host, join, restore session), `GPGMessageHandler` delivers
      GPGNet messages to the player's game, and `ServiceGameRequestHandler` handles player lock and game launch requests
      from other services.
    - `GameStatsPublisher` writes launched and finished games to the database and announces them to other services;
      `GameMetrics` records game metrics.
    - `*Repository` interfaces are the Jakarta Data repositories, `dto/` the game model, `event/` the CDI events
      (`GameLifecycleEvent`, `GamePlayerEvent`, `GameUpdateEvent`).
- `player/`: `PlayerRegistry` (online players and sessions from session state events, session expiry, scheduled
  leaderboard rating sync, and batched game listing updates), the `Player` model, DTOs and
  `PlayerSessionLifecycleEvent`.
- `message/client/`: messages exchanged with clients: `GameMessage` (lobby commands, as JSON objects) and `GPGMessage`
  (GPGNet, as `[command, args]` arrays), with `GameOption` and `dto/`. These are sealed hierarchies split into `Client`
  (inbound) and `Server` (outbound) subtypes.
- `message/service/`: messages exchanged with other services (`InboundGameMessage`/`OutboundGameMessage`,
  `InboundGPGMessage`/`OutboundGPGMessage` with `OutboundTarget`, `PlayerSessionState`, `PlayerLockRequest`/`Response`,
  `ServiceGameRequest`/`Response`, `GameLaunchResult`, `GameResultsCreate`, `LobbySchemaDetails`).
  `ServiceGameRequest` and `PlayerLockRequest` document the lock contract with the requesting service.
- `message/utility/`: `LobbySchemaRegistrar` (generates and publishes the command JSON schemas) and `JsonConverter`.
- `jackson/`: `JacksonCustomizer` (snake_case naming) and the GPGNet deserializers (`GPGMessageDeserializer` checks the
  positional arg count, `EmbeddedJsonDeserializer` reads JSON sent as a string arg, and others).
- `interceptor/message/`: SmallRye outgoing interceptors that set RabbitMQ metadata (persistence, reply-to, routing
  key), with reusable bases in `util/`.
- `interceptor/cdi/`: the MDC logging interceptor (`@MDCPopulated`).
- `domain/`: Hibernate entities mapped onto the existing FAF database schema.
- `flyway/`: `SchemaVersionVerifier`, which refuses to start when the database schema is older than
  `faf.minimum-database-version`.
- `micrometer/`: tag resolvers for `@Timed`/`@Counted` metrics.
- `time/`: `InstantProducer`. Inject `InstantSource` instead of calling `Instant.now()` so tests can control time.
- `src/main/resources/application.yml`: all runtime config, RabbitMQ channel definitions, caches and profiles.

Tests are in `src/test/java/com/faforever/server/`, in the same package as the class under test. `testutil/` has
`ManualInstantSource`, `CallerThreadExecutorService` and `ManualScheduledExecutorService` for deterministic time and
threading. Keep a test-only bean that replaces a real one (such as `GameRegistryTest.MockGameHandlers`, which produces
mocked `GameHandler`s) as a static nested class of the test that uses it, so the integration tests don't pick it up.

## Code conventions

- **Null safety is a compile error.** NullAway runs in JSpecify mode with `onlyNullMarked`. There is no
  `module-info.java`: every package has a `package-info.java` annotated `@NullMarked`, so add one to each new package,
  main or test. Mark nullable fields, parameters and returns with `org.jspecify.annotations.Nullable` (for nested
  types: `Outer.@Nullable Inner`).
- **Dependencies** go in `gradle/libs.versions.toml`, then `build.gradle.kts`. Leave out the version for anything the
  Quarkus BOM manages. Renovate handles version bumps.
- **Modern Java 25.** Use records, sealed types, pattern matching, unnamed variables (`_`), `ScopedValue`, stream
  gatherers and virtual threads (`@RunOnVirtualThread` on message handlers). Write doc comments as Markdown `///`
  comments (`[Type]`, `[#method]`, `` `code` ``), not `/** */`.
- **Comments.** Keep them minimal. Don't restate what the code or a name already says. Comment to explain why: the
  reason behind complicated logic, a contract callers rely on (locks held, ordering, what a return value means), or a
  library's or the game's behaviour that the code depends on and that isn't obvious from it.
- **Threading.** `GameHandler` state is only read and changed with the game lock held; GPGNet messages for one game
  run one at a time on its executor. `PlayerGameStateRegistry` changes states atomically per player with
  `ConcurrentHashMap.compute`. Keep new state behind the same guard as the state it belongs with.
- **Lombok.** Use `@Slf4j`. `lombok.config` renames the logger field to `LOG`, so log with `LOG.info(...)`.
- **CDI.** Prefer constructor injection and `final` fields. Use `@Produces` methods for shared objects (see
  `InstantProducer`, `GpgMessageExecutorProducer`). Communicate between components with the CDI events in
  `game/event` and `player/event` rather than direct calls where the existing code does.
- **Persistence.** The FAF database is the named `faf-lobby` datasource and persistence unit (`DataStores.FAF_LOBBY`
  in `domain/`); there is no default one. Annotate every entity and mapped superclass with
  `@PersistenceUnit(DataStores.FAF_LOBBY)` (`io.quarkus.hibernate.orm`), every repository with
  `@Repository(dataStore = DataStores.FAF_LOBBY)`, and qualify injected `DataSource`s
  (`@io.quarkus.agroal.DataSource(DataStores.FAF_LOBBY)`) and sessions. In `application.yml` write the name as
  `'"faf-lobby"'`: Dev Services sets the quoted key, and SmallRye drops settings under the unquoted one.
  Repositories are Jakarta Data interfaces (`@Repository`, implemented by `quarkus-data-processor`).
  Lookups that rarely change are cached with `@CacheResult` (caches configured under `quarkus.cache` in
  `application.yml`). The database schema belongs to [faf-db](https://github.com/FAForever/db)
  (`faforever/faf-db-migrations`); this service has no migrations and Hibernate must not manage the schema. If you
  need a newer schema, raise `faf.minimum-database-version`.
- **Jackson 3** (`tools.jackson.*` packages, not `com.fasterxml.jackson.databind`; annotations are still
  `com.fasterxml.jackson.annotation`). The wire format is snake_case for `GameMessage`s; GPGNet messages are positional
  arrays whose command and known values are matched case-insensitively, keeping unknown values as raw text. Client
  message types are chosen by `@JsonTypeInfo` / `@JsonSubTypes` on the sealed hierarchies, and `LobbySchemaRegistrar`
  generates the published schemas from those same annotations. A new command in `GameMessage.Client` or
  `GameMessage.Server` only needs its `@JsonSubTypes` entry to get a schema; a new hierarchy also has to be registered
  in `LobbySchemaRegistrar`.
- **Configuration.** Settings are read with `@ConfigProperty`. Add new `faf.*` settings to `application.yml` with an
  environment variable and default (`${ENV_VAR:default}`). Exchange names, the instance id and the routing keys live
  under
  `reference.faf` (`reference.faf.lobby-exchange`, `reference.faf.client-exchange`, `reference.faf.instance-id`,
  `reference.faf.routing-key.*`, one key per channel), so channels reference them from one place. Change a routing
  key there, not in the channel definition.
- **Metrics.** Meter names use the `faf.` prefix (for example `faf.games` with a `state` tag,
  `faf.games.action` with `type` and `result` tags, `faf.game.duration`).

## Testing conventions

- For a single bean, use `@QuarkusComponentTest` with `@InjectMock` for collaborators and `@TestConfigProperty` for
  config. When time matters, produce a `ManualInstantSource` and advance it; when threading matters, produce a
  `CallerThreadExecutorService` or `ManualScheduledExecutorService` so tasks run deterministically.
- The scheduler is disabled in the `%test` profile. Call the scheduled methods (for example
  `PlayerRegistry.removeExpiredSessions`, `updatePlayerLeaderboardRatings`, `sendDirtyGames`,
  `PlayerGameStateRegistry.cleanUpExpiredStates`, `GameRegistry.updateGameMultiGauge`) directly when a test needs them.
- The wire formats are pinned by tests; keep them passing and add a case for a new or changed message:
    - `MessageSerializationTest` pins the client wire format (`GameMessage`, `GPGMessage`, game and slot options),
      following the GPGNet documentation in faf-re `docs/GPGNET_MESSAGES.md`.
    - `ServiceMessageSerializationTest` pins the JSON exchanged with other services; when it fails, another service
      would see the change.
    - `LobbySchemaRegistrarTest` checks client messages against the published inbound schemas, and the application's own
      message types, serialized with its `JsonMapper`, against the outbound schemas.
- For behaviour across RabbitMQ and the database, write a `@QuarkusTest` in the `integration` package: annotate it with
  `@WithTestResource(FafDbMigrationResource.class)` and extend `IntegrationTestBase` (Dev Services provide MariaDB and
  RabbitMQ; Quarkus starts once for all classes).
    - Each test starts from `src/test/resources/db/integration-test-data.sql` (keep it minimal; fixed IDs at the top)
      and
      ends with `integration-test-cleanup.sql`. When the test data covers a new table, add it to the cleanup script.
    - Drive the app from the outside with `RabbitMQTestClient` (its channels are in the `%test` profile) and pick
      messages by routing key; `next` drops every message before the match, so take messages in the order they are sent.
      Use the `IntegrationTestBase`
      helpers: `connect`/`disconnect`, `send(...)` with a `ClientMessageCase`, `nextOutbound(...)`,
      `nextLobbyMessage(...)`, the game flows (`host`, `hostLobby`, `join`, `setUpTwoPlayerGame`),
      `testDatabase.exists(...)` and `eventually()` (never sleep). Always open sessions through `connect`: sessions,
      games and player game states stay in memory for the whole run, and the base class closes every game, frees every
      player and ends the sessions after each test.
    - `PlayerRegistryTestAccess` and `GameTestAccess` (test sources, in the `player` and `game` packages) expose the
      package-private registries to the integration tests.
    - `MessageRoutingIntegrationTest` covers exchanges, routing keys and message properties, one class per handler
      covers
      each message's happy path, and `ServiceContractIntegrationTest` pins the JSON other services see. The client
      contract (published JSON schemas) is checked in `LobbySchemaRegistrarTest`; add a case there for a new or changed
      message.
- Use JUnit 5, Mockito, Hamcrest and JSONAssert. The Mockito inline agent is attached by `build.gradle.kts`.

## Things to keep in sync

- **RabbitMQ channels:** `application.yml` is the source of truth for exchanges, queues and routing keys. Incoming
  queues are named `game.<purpose>.${reference.faf.instance-id}`, exclusive and auto-delete. Channel names in
  `@Incoming`, `@Outgoing`, `@Channel` and the interceptors' `@Identifier` must match the channel keys there.
- **Client messages:** when you add or change a message type, update `MessageSerializationTest` and
  `LobbySchemaRegistrarTest`.
- **Service messages:** when you add or change a message exchanged with another service, update
  `ServiceMessageSerializationTest`, and coordinate the change with the service on the other side.