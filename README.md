# FAF Game Service

[![Build Status](https://github.com/FAForever/faf-game-service/actions/workflows/build.yaml/badge.svg)](https://github.com/FAForever/faf-game-service/actions/workflows/build.yaml)

The **FAF Game Service** is a backend microservice within
the [Forged Alliance Forever (FAF)](https://www.faforever.com/)
ecosystem. It is responsible for **running games**: players hosting, joining and reconnecting to custom games, games
launched by other services (such as the matchmaker), **relaying the GPGNet messages** between game clients, publishing
**game listings** to clients, and **recording games and their results** in the database. It communicates exclusively
over **RabbitMQ**.

---

## Table of Contents

- [Core Responsibilities](#core-responsibilities)
- [Architecture & State Tracking](#architecture--state-tracking)
    - [Game Lifecycle](#game-lifecycle)
    - [Player Game States](#player-game-states)
    - [Session Synchronization](#session-synchronization)
    - [Game Listings](#game-listings)
    - [Game Snapshots & Restarts](#game-snapshots--restarts)
- [RabbitMQ Messaging & Client Communication](#rabbitmq-messaging--client-communication)
    - [Inbound Channels](#inbound-channels)
    - [Outbound Channels](#outbound-channels)
    - [Message Routing & Targeting](#message-routing--targeting)
    - [Schema Registration](#schema-registration)
- [Supported Features](#supported-features)
    - [Hosting, Joining & Restoring Games](#hosting-joining--restoring-games)
    - [Service Launched Games & Player Locks](#service-launched-games--player-locks)
    - [GPGNet Messages](#gpgnet-messages)
    - [Game Results, Validity & Achievements](#game-results-validity--achievements)
- [Technology Stack](#technology-stack)
- [Configuration](#configuration)
    - [Profiles](#profiles)
    - [Environment Variables](#environment-variables)
    - [Database Version Check](#database-version-check)
- [Building & Running](#building--running)
    - [Prerequisites](#prerequisites)
    - [Local Environment](#local-environment)
    - [Development Mode](#development-mode)
    - [Running Tests](#running-tests)
    - [Packaging & Docker](#packaging--docker)

---

## Core Responsibilities

1. **Game Management**: Creates and runs each game as its own state machine (`GameHandler`), from launching the
   players' game clients through the lobby to the live game and its end.
2. **Player Game State Tracking**: Tracks what every player is doing with games (locked by a service, starting, or
   playing), so a player is never in two games at once.
3. **GPGNet Relay**: Processes the GPGNet messages sent by the game clients (game state, lobby options, results,
   statistics) and sends them the messages that connect them to each other (`HostGame`, `JoinGame`, `ConnectToPeer`,
   ICE messages).
4. **Game Listings**: Publishes the `game_info` listing of every game to the clients allowed to see it.
5. **Statistics & Results**: Writes launched and finished games, player scores, teamkills, desyncs and mod plays to the
   FAF database, and announces launches, launch failures, game results, achievements and events to other services.
6. **Restart Recovery**: Records each open game's latest state in its own PostgreSQL database and restores the games
   after a restart.
7. **Dynamic Schema Registration**: Generates and distributes JSON schemas for its client `game` commands on startup.

---

## Architecture & State Tracking

The game service is an event-driven service powered by **Quarkus** and **SmallRye Reactive Messaging**. All game,
player and session state lives in memory; the components communicate through CDI events (`GameLifecycleEvent`,
`GamePlayerEvent`, `GameUpdateEvent`, `PlayerSessionLifecycleEvent`, ...).

```
         +----------------------+               +----------------------+
         |  FAF Lobby Gateway   |               |  Matchmaker / other  |
         |  (clients, sessions) |               |       services       |
         +----------+-----------+               +----------+-----------+
                    |                                      |
       RabbitMQ (game commands, GPGNet, sessions)   RabbitMQ (locks, launch requests)
                    |                                      |
                    v                                      v
+----------------------------------------------------------------------------------+
|                                FAF Game Service                                  |
|                                                                                  |
|  +--------------------+  +------------------+  +---------------------------+     |
|  | GameMessageHandler |  | GPGMessageHandler|  | ServiceGameRequestHandler |     |
|  | (host/join/restore)|  |                  |  |  (locks, launches)        |     |
|  +---------+----------+  +--------+---------+  +-------------+-------------+     |
|            |                      |                          |                   |
|            v                      v                          v                   |
|  +------------------------------------------------------------------------+     |
|  |                       PlayerGameStateRegistry                          |     |
|  |               (Locked / Starting / Playing per player)                 |     |
|  +-----------------------------------+------------------------------------+     |
|                                      |                                           |
|                                      v                                           |
|  +------------------------------------------------------------------------+     |
|  |  GameRegistry  ->  GameHandler (one per game, own GPGNet executor)     |     |
|  |                    - GameSettings  - GameResults  - GameListings       |     |
|  +-----+------------------------+---------------------------+-------------+     |
|        | CDI events             | GameSnapshot              | GameUpdateEvent    |
|        v                        v                           v                    |
|  +-------------------+  +----------------------+  +------------------------+     |
|  | GameStatsPublisher|  | GameSnapshotRecorder |  | PlayerRegistry         |     |
|  | GameAchievement-  |  | (PostgreSQL)         |  | (sessions, ratings,    |     |
|  | Publisher         |  +----------------------+  |  batched listings, 1s) |     |
|  +---------+---------+                            +-----------+------------+     |
+------------|--------------------------------------------------|------------------+
             |                                                  |
             v                                                  v
   MariaDB (faf_lobby) &                                +--------------------+
   faf-lobby exchange (results,                         |  client-message    |
   launches, achievements)                              | exchange (clients) |
                                                        +--------------------+
```

### Game Lifecycle

`GameRegistry` assigns game ids (continuing from the highest id in the `game_stats` table) and creates a `@Dependent`
`GameHandler` per game. Each game moves through the `GameHandlerState`s:

- **`INITIALIZING`**: The game has been created and its players have been sent a `game_launch` message to start their
  game clients. Each player's connection starts in the `LAUNCHING` stage and must reach the lobby within 2 minutes, or
  it is removed.
- **`LOBBY`**: The host's game client reported `GameState Lobby`, so the host is told to `HostGame` and the game is
  listed as open. Every other player reaching the lobby is told to `JoinGame` the host and connected to the joined
  peers (`ConnectToPeer`). Players who reached the lobby before the host wait for it. Only the host's game options are
  applied.
- **`LIVE`**: The host's game client reported `GameState Launching`. The launch is written to the database and
  announced, and the game is listed as playing.
- **`ENDED`**: The game was closed. A game closed before it launched is cancelled (`GameLifecycleEvent.Cancelled`); a
  live game is finished (`GameLifecycleEvent.Finished`) and its results are computed and recorded.

A game closes when its last required player leaves (the host before launch, every player after), or when all of those
players have been disconnected from the server for 5 minutes. A service launched game is cancelled as soon as any
player leaves before it launches.

All of a game's state is guarded by its game lock. Its GPGNet messages are processed one at a time, in order, on its own
single virtual thread executor whose queue is bounded by `faf.max-message-queue-size`; messages that don't fit are
dropped (counted in `faf.gpg.messages.dropped`).

The active games are exposed as the Micrometer gauge `faf.games.active` (tags `state`, `featuredMod`, `leaderboard`),
and game durations as `faf.game.duration`.

### Player Game States

`PlayerGameStateRegistry` owns what each player is doing with games and changes it atomically per player:

| State      | Meaning                                                                         |
|:-----------|:--------------------------------------------------------------------------------|
| _(none)_   | The player is free.                                                             |
| `Locked`   | A service holds the player for a service controlled game type until it expires. |
| `Starting` | The player is being launched into a game by a host or a service request.        |
| `Playing`  | The player is part of a game.                                                   |

A player can only host, join or be launched when free (or, for a service launch, locked for that game type). A
scheduled task runs every minute (`cleanUpExpiredStates`) to remove expired locks and playing states of games that no
longer exist. The number of playing players is exposed as `faf.player.game`.

### Session Synchronization

- **Startup Recovery**: On startup, `PlayerRegistry` sends a session inquiry over `player-session-request`
  (`faf-lobby` exchange, routing key `player.session.request`), with `reply-to` set to this instance's
  `player-session-state` queue, so the lobby gateway reports all currently active client sessions.
- **Session Registration**: Listens on `player-session-state` (`faf-lobby` exchange, routing key
  `player.session.update`) for:
    - `new`: A new client connection. Loads the player and their leaderboard ratings and sends the session the
      `game_info` listing of every game visible to the player.
    - `existing`: Registers or refreshes a session and its expiration window. A player of a restored game is
      reconnected to it.
    - `gone`: Removes the session and marks the player disconnected from their game.
- **Session Expiration**: A scheduled task runs every minute (`removeExpiredSessions`) to remove sessions that exceeded
  their time-to-live.
- **Rating Updates**: Listens on `rating-updates` (`faf-lobby` exchange, routing key `success.rating.update`) for the
  ratings faf-rating-service saved after a rated game, and replaces the online player's rating on that leaderboard.
  The ratings decide the games a player can see.

The online players and sessions are exposed as `faf.players` and `faf.sessions` gauges.

### Game Listings

Each game's `game_info` is built by `GameListings` from its settings, players and state, together with a filter of the
players allowed to see it:

- A public game without foes or an enforced rating range is visible to everyone.
- Otherwise a player sees the game if they are part of it, or if they pass its visibility (not a foe of the host for a
  public game, a friend of the host for a private game) and its enforced rating range.
- Games that are initializing or have ended are listed to no one, live games to everyone.

To avoid flooding clients, a game change only marks the game dirty. A scheduled task runs every second
(`sendDirtyGames`) and publishes the dirty games as a single broadcast `game_info` message for games visible to all,
plus one message per online player for the games only some players can see.

### Game Snapshots & Restarts

The service records every open game so it can be restarted without dropping the games:

1. After every change a restore needs, `GameHandler` fires a `GameSnapshot` CDI event under the game lock.
2. `GameSnapshotRecorder` writes the latest snapshot as JSON to the `game_snapshot` table of its own PostgreSQL
   database, on a virtual thread per game, so each game's writes stay in order. A failed write is retried with doubling
   backoff and eventually given up. The snapshot is deleted when the game closes.
3. On startup, the incoming channels that reach games, players or sessions start paused. `GameSnapshotRestorer`
   restores the recorded games, with every player disconnected until their session is reported again, then resumes
   those channels. Games last changed longer ago than `faf.game-snapshot.max-age` are restored only to be closed, so
   their players are freed and the results of a live game are recorded.

The queues whose messages change games (`game-inbound`, `gpg-inbound`, `game-launch-request`) are durable and shared
between restarts (single active consumer), with a message TTL of the same max age, so messages sent while the service
restarts reach the restored games.

Snapshots carry a format version (`GameSnapshotRecorder.FORMAT_VERSION`); snapshots in another format are discarded.
The snapshot database schema is owned by this repository and migrated by Flyway from
`src/main/resources/db/game-snapshots` at startup.

---

## RabbitMQ Messaging & Client Communication

The service uses RabbitMQ via SmallRye Reactive Messaging to ingest client commands and forward responses. All channels
use one of two topic exchanges:

- **`faf-lobby`** (`reference.faf.lobby-exchange`, `LOBBY_EXCHANGE_NAME`): traffic between backend services (session
  state, session requests, player locks, game launches and results, achievements, schemas).
- **`client-message`** (`reference.faf.client-exchange`, `CLIENT_EXCHANGE_NAME`): messages from clients (routing keys
  starting with `inbound.`) and messages for clients (routing key `outbound`).

The exchange names, routing keys and binding patterns (`reference.faf.routing-key`) are defined once under
`reference.faf` in `application.yml`, and both the application's channels and the integration test channels refer to
them.

### Inbound Channels

The queues of channels that change games are durable, shared by every instance and restart (single active consumer)
and keep messages for `GAME_SNAPSHOT_MAX_AGE_MS`. The others are exclusive, auto-delete queues suffixed with the
instance ID (`reference.faf.instance-id`, from `HOSTNAME`). Every channel except `lobby-schema-request` starts paused
until the recorded games are restored.

| Channel                | Exchange         | Queue                                     | Routing Key             | Description                                                                |
|:-----------------------|:-----------------|:------------------------------------------|:------------------------|:---------------------------------------------------------------------------|
| `game-inbound`         | `client-message` | `game.message.game.shared`                | `inbound.faf.game.#`    | Client `game` commands (`game_host`, `game_join`, `restore_game_session`). |
| `gpg-inbound`          | `client-message` | `game.message.gpg.shared`                 | `inbound.gpg.#`         | GPGNet messages from the players' game clients.                            |
| `game-launch-request`  | `faf-lobby`      | `game.launch.request.shared`              | `game.launch.request`   | Requests from services to launch a game for a set of players.              |
| `player-session-state` | `faf-lobby`      | `game.session.state.${instance-id}`       | `player.session.update` | Session lifecycle events (`new`, `existing`, `gone`).                      |
| `player-lock-request`  | `faf-lobby`      | `game.player.lock.request.${instance-id}` | `player.lock.request`   | Requests from services to acquire or release a player lock.                |
| `rating-updates`       | `faf-lobby`      | `game.rating.updates.${instance-id}`      | `success.rating.update` | Ratings saved by faf-rating-service after a rated game (`RatingUpdate`).   |
| `lobby-schema-request` | `faf-lobby`      | `game.schema.request.${instance-id}`      | `schema.request`        | Requests to resend the JSON message schemas to the `reply-to` queue.       |

### Outbound Channels

| Channel                     | Exchange         | Routing Key                                        | Description                                                                                                                |
|:----------------------------|:-----------------|:---------------------------------------------------|:---------------------------------------------------------------------------------------------------------------------------|
| `lobby-outbound`            | `client-message` | `outbound`                                         | Messages for clients: `game_info` listings, `game_launch`, host/join/restore failures and GPGNet messages.                 |
| `player-lock-response`      | `faf-lobby`      | `reply-to`, else `player.lock.accepted`/`rejected` | Responses to player lock requests.                                                                                         |
| `game-launch-response`      | `faf-lobby`      | `reply-to`, else `game.launch.accepted`/`rejected` | Responses to game launch requests (persistent), with the game id when accepted.                                            |
| `game-launch-create`        | `faf-lobby`      | `game.launch.success`                              | A game launched (`GameLaunchResult.Success`).                                                                              |
| `game-launch-fail`          | `faf-lobby`      | `game.launch.failure`                              | A game was cancelled before it launched, with the players who failed to launch (`GameLaunchResult.Failure`).               |
| `game-results-create`       | `faf-lobby`      | `success.gameResults.create`                       | A non-coop game finished and its results were written (`GameResultsCreate`), for rating.                                   |
| `achievement-update`        | `faf-lobby`      | `request.achievement.update`                       | Achievement updates earned in a valid finished game.                                                                       |
| `event-update`              | `faf-lobby`      | `request.event.update`                             | Event updates earned in a valid finished game.                                                                             |
| `player-session-request`    | `faf-lobby`      | `player.session.request`                           | Requests an active session dump from the lobby gateway during startup (`reply-to` is this instance's session state queue). |
| `lobby-schema-registration` | `faf-lobby`      | `schema.update`                                    | Publishes generated JSON schemas for the `game` commands.                                                                  |

Responses to a request with a `reply-to` are sent directly to that queue through the default exchange.

### Message Routing & Targeting

Outbound client messages wrapped in `OutboundGameMessage<T>` or `OutboundGPGMessage<T>` support three targeting
mechanisms:

- **`OutboundTarget.Session(sessionId)`**: Sent to a specific client connection session (e.g. `game_launch`, a failed
  host or join, the initial `game_info` listing, or a GPGNet message for a player's game client).
- **`OutboundTarget.Player(playerId)`**: Sent to all sessions of a specific player (e.g. the `game_info` of games only
  some players can see).
- **`OutboundTarget.All`**: Broadcast to all connected clients (e.g. the `game_info` of games visible to everyone).

### Schema Registration

On startup, `LobbySchemaRegistrar` reads the `@JsonTypeInfo` / `@JsonSubTypes` annotations of the message hierarchies
and generates a draft 2020-12 JSON schema per command using the Victools Schema Generator (with its Jackson module):

| Base type            | Direction | Route  |
|:---------------------|:----------|:-------|
| `GameMessage.Client` | inbound   | `game` |
| `GameMessage.Server` | outbound  | `game` |

`LobbySchemaRegistrarTest` checks that the messages the service sends and accepts match these schemas.

The schemas are published on `faf-lobby` with routing key `schema.update` on startup, and resent directly to the
`reply-to` queue (through the default exchange) whenever a request arrives on `lobby-schema-request`.

---

## Supported Features

### Hosting, Joining & Restoring Games

Handled through the client `game` commands, each with a `request_id` echoed in its failure response:

- **Host** (`game_host`): Creates a custom game (or a coop game for featured mod `coop`) with a title, map (default
  `scmp_007`), featured mod (default `faf`), visibility, optional password and rating range, and launches the host into
  it. Fails with `game_host_failed`.
- **Join** (`game_join`): Launches the player into an open custom or coop game. Fails with `game_join_failed`. Every
  join attempt is logged in the database.
- **Restore Session** (`restore_game_session`): Reconnects a player's new client session to the game they are part of,
  for example after their lobby connection dropped. GPGNet messages that arrived from the new session before the
  restore are replayed. Fails with `game_restore_failed`.

A launched player receives a `game_launch` message with everything their client needs to start the game.

### Service Launched Games & Player Locks

Other services, such as the matchmaker, launch games with service controlled game types:

- **Player Locks** (`PlayerLockRequest`, `acquire` with `seconds_to_expiry` or `release`): Reserve a free player for a
  game type while the service prepares a game, so they can't host, join or be launched into anything else. A lock ends
  when it expires, is released, or is consumed by a launch request.
- **Game Launches** (`ServiceGameRequest`): Create a game with the given title, map, game options, leaderboard,
  featured mod, host and per-player launch parameters (team, faction, map position). Every player must be free or
  locked for the game type. The response is `Accepted` with the game id, or `Rejected`. The players are launched once
  the response has been delivered. A launch request consumes the players' locks whatever the outcome.

The requesting service learns whether the game launched through `game.launch.success` or `game.launch.failure` (with
the players who failed to launch).

### GPGNet Messages

GPGNet messages are exchanged with the game clients as positional `[command, args]` arrays, matched
case-insensitively, with unknown values kept as raw text. Messages from players not in a game are dropped. The game
handles, among others:

- `GameState`: drives the game lifecycle (`Lobby`, `Launching`, `Ended`).
- `GameOption`, `PlayerOption`, `AIOption`, `ClearSlot`, `GameMods`: the host's lobby settings and slots.
- `GameResult`, `OperationComplete`, `JsonStats`, `GameEnded`: results, coop outcomes and army statistics.
- `Desync`, `TeamkillHappened`: recorded in the database with the game time.
- `IceMsg`: forwarded to the receiving player's game client.

### Game Results, Validity & Achievements

- **Launch**: The game, its players and their teams, factions, colors and start spots are written to the database, and
  the plays of its sim mods are counted.
- **Validity**: Each game gets a `GameValidity` from its settings at launch (e.g. `CHEATS_ENABLED`, `HAS_AI_PLAYERS`,
  `UNEVEN_TEAMS_NOT_RANKED`, `BAD_MAP`) and from its outcome (`TOO_MANY_DESYNCS`, `TOO_SHORT`).
  Service launched games use their own validity rules. Coop games are never ranked.
- **Finish**: The end time, validity and each player's score and outcome are written. A non-coop game's results are
  then announced on `game-results-create`; a coop game's completed operation is added to the coop leaderboard.
- **Achievements**: For valid games, `GameAchievementPublisher` turns the reported army statistics into achievement and
  event updates for the FAF API (ported from the Python server's `GameStatsService`).

---

## Technology Stack

- **Runtime / Framework**: [Quarkus](https://quarkus.io/) 4 (currently `4.0.1`) with Java 25 & Virtual Threads
  (`@RunOnVirtualThread`)
- **Messaging**: RabbitMQ via SmallRye Reactive Messaging (`quarkus-messaging-rabbitmq`)
- **Persistence**: MariaDB (FAF database) and PostgreSQL (game snapshots) via Hibernate ORM with Jakarta Data
  repositories (`quarkus-hibernate-orm`, `quarkus-data-processor`), Flyway for the snapshot schema, and
  `quarkus-cache` for rarely changing lookups
- **Scheduling**: `quarkus-scheduler`
- **Serialization & Schemas**: Jackson 3 (`quarkus-jackson`) & Victools JSON Schema Generator
- **Observability**: Micrometer with Prometheus registry (`quarkus-micrometer-registry-prometheus`), SmallRye Health
  checks, and JSON logging (`quarkus-logging-json`)
- **Code Quality**: Lombok, Error Prone with NullAway (JSpecify mode)
- **Testing**: JUnit 5, Mockito, Hamcrest, JSONAssert, Quarkus component tests, and `@QuarkusTest` integration tests
  against MariaDB, PostgreSQL and RabbitMQ from Quarkus Dev Services (Testcontainers)

---

## Configuration

Configuration is managed via `application.yml` and can be overridden using environment variables.

### Profiles

| Profile        | Used by                                                                       | Effect                                                                                                                                |
|:---------------|:------------------------------------------------------------------------------|:--------------------------------------------------------------------------------------------------------------------------------------|
| `prod`         | the packaged application                                                      | Connects to MariaDB, PostgreSQL and RabbitMQ using the environment variables below.                                                   |
| `tiltservices` | `./gradlew quarkusDev` (default: `dev,tiltservices`)                          | Same connection settings as `prod`, for the services of the FAForever gitops-stack Tilt setup.                                        |
| `devservices`  | tests (`test,devservices`), or `quarkusDev -Dquarkus.profile=dev,devservices` | Starts MariaDB, PostgreSQL and RabbitMQ containers with Quarkus Dev Services (Docker required). Hibernate does not manage the schema. |
| `dev`          | `./gradlew quarkusDev`                                                        | Plain-text DEBUG logging for `com.faforever` and SmallRye messaging, SQL logging.                                                     |
| `test`         | `./gradlew test`                                                              | Disables the scheduler and defines the channels of the integration test client.                                                       |

The connection settings are only set for `prod` and `tiltservices`, because Dev Services only start when they are unset.

### Environment Variables

| Variable                            | Default Value        | Description                                                                                                   |
|:------------------------------------|:---------------------|:--------------------------------------------------------------------------------------------------------------|
| `LOBBY_DATABASE_HOST`               | `localhost`          | MariaDB (FAF database) host address                                                                           |
| `LOBBY_DATABASE_PORT`               | `3306`               | MariaDB port                                                                                                  |
| `LOBBY_DATABASE_NAME`               | `faf_lobby`          | MariaDB database name                                                                                         |
| `SNAPSHOT_DATABASE_HOST`            | `localhost`          | PostgreSQL (game snapshots) host address                                                                      |
| `SNAPSHOT_DATABASE_PORT`            | `5432`               | PostgreSQL port                                                                                               |
| `SNAPSHOT_DATABASE_NAME`            | `faf-game-snapshots` | PostgreSQL database name                                                                                      |
| `DATABASE_USERNAME`                 | `faf-game-service`   | Username for both databases                                                                                   |
| `DATABASE_PASSWORD`                 | `banana`             | Password for both databases                                                                                   |
| `RABBITMQ_HOST`                     | `localhost`          | RabbitMQ broker host                                                                                          |
| `RABBITMQ_PORT`                     | `5672`               | RabbitMQ broker port                                                                                          |
| `RABBITMQ_USER`                     | `faf-game-service`   | RabbitMQ username                                                                                             |
| `RABBITMQ_PASSWORD`                 | `banana`             | RabbitMQ password                                                                                             |
| `RABBITMQ_VHOST`                    | `/faf-core`          | RabbitMQ virtual host                                                                                         |
| `HOSTNAME`                          | `local`              | Unique instance identifier (`reference.faf.instance-id`) used for queue naming                                |
| `LOBBY_EXCHANGE_NAME`               | `faf-lobby`          | Exchange for messages between backend services                                                                |
| `CLIENT_EXCHANGE_NAME`              | `client-message`     | Exchange for messages from and to clients                                                                     |
| `MAX_MESSAGE_QUEUE_SIZE`            | `1000`               | Maximum queued GPGNet messages per game (`0` for unbounded)                                                   |
| `GAME_SNAPSHOT_MAX_AGE_MS`          | `600000`             | Age after which a recorded game is closed instead of resumed on startup; also the durable queues' message TTL |
| `GAME_SNAPSHOT_WRITE_ATTEMPTS`      | `5`                  | Attempts to write a game snapshot before giving up                                                            |
| `GAME_SNAPSHOT_WRITE_RETRY_BACKOFF` | `100ms`              | Delay before retrying a failed snapshot write, doubled after each further failure                             |

### Database Version Check

On startup the service reads the version of the latest successful migration from the FAF database's Flyway schema
history (`flyway_schema_history`) and refuses to start if it is below `faf.minimum-database-version` (currently `146`).
The FAF database schema belongs to [faf-db](https://github.com/FAForever/db); this service never migrates it.

---

## Building & Running

### Prerequisites

- **Java 25+** (e.g., Eclipse Temurin JDK 25)
- **MariaDB** with the FAF database schema, **PostgreSQL** and **RabbitMQ**, either from the gitops-stack (see
  [Local Environment](#local-environment)) or as containers started by Quarkus Dev Services, which need **Docker**.
- **Docker** to run the full test suite and `./gradlew build`.

### Local Environment

Use [FAForever/gitops-stack](https://github.com/FAForever/gitops-stack) to run the rest of the FAF stack (MariaDB,
PostgreSQL, RabbitMQ, the lobby server, etc.) for local development. Configure the stack to run `faf-game-service` as
**local**, so the stack does not deploy its own instance and the service started from this repository (e.g. via
`./gradlew quarkusDev`) is used instead. Refer to the gitops-stack README for how to set up the stack and mark a
service as local.

### Development Mode

Run Quarkus live-coding development mode against the gitops-stack Tilt services (profiles `dev,tiltservices`):

```bash
./gradlew quarkusDev
```

To run without the gitops-stack, start MariaDB, PostgreSQL and RabbitMQ containers with Dev Services instead (Docker
required):

```bash
./gradlew quarkusDev -Dquarkus.profile=dev,devservices
```

The Dev Services MariaDB database is empty, so the service refuses to start until the FAF schema has been migrated into
it (see [Database Version Check](#database-version-check)). The snapshot database is migrated automatically.

### Running Tests

The tests consist of:

- **Component tests** (`@QuarkusComponentTest`): test single beans with mocked collaborators and need no external
  services. `ManualInstantSource`, `CallerThreadExecutorService` and `ManualScheduledExecutorService` make time and
  threading deterministic.
- **Integration tests** (`@QuarkusTest`, package `integration`, tagged `integration`): run the whole application with
  the `test,devservices` profiles against MariaDB, PostgreSQL and RabbitMQ containers started by Quarkus Dev Services.
  `FafDbMigrationResource` migrates the database with the `faforever/faf-db-migrations` image first and loads the
  shared test data from `src/test/resources/db/integration-test-data.sql`, and `RabbitMQTestClient` plays the lobby
  gateway, the clients and other services on the application's exchanges.
- **Wire format tests**: `MessageSerializationTest`, `ServiceMessageSerializationTest`, `LobbySchemaRegistrarTest` and
  `GameSnapshotSerializationTest` pin the JSON exchanged with clients and services and the stored snapshots.

The scheduler is disabled in the test profile. Run all tests (Docker required):

```bash
./gradlew test
```

Run only the tests that need no Docker:

```bash
./gradlew test -PskipIntegrationTests
```

### Packaging & Docker

Build a runnable jar:

```bash
./gradlew build
```

The project includes `quarkus-container-image-docker`, so a Docker image can be built as part of the Gradle build:

```bash
./gradlew build -Dquarkus.container-image.build=true
```

Dockerfiles are also provided under `src/main/docker`:

- `Dockerfile.jvm` - Standard JVM deployment image
- `Dockerfile.legacy-jar` - JVM image using the legacy jar packaging
- `Dockerfile.native` - GraalVM native binary image
- `Dockerfile.native-micro` - Native binary on a minimal base image
