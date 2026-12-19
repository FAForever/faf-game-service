package com.faforever.server.integration;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/// A message from a client and the routing key the lobby gateway publishes it to the client exchange with. Send it with
/// [IntegrationTestBase#send], which wraps it with the sending session.
record ClientMessageCase(
        String routingKey,
        String json
) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static ClientMessageCase hostGame(String requestId, String title, String mapName, @Nullable String password) {
        return hostGame(requestId, title, mapName, password, "faf");
    }

    static ClientMessageCase hostGame(String requestId, String title, String mapName, @Nullable String password,
                                      String featuredMod) {
        Map<String, Object> message = new HashMap<>(Map.of(
                "command", "game_host",
                "request_id", requestId,
                "title", title,
                "mapname", mapName,
                "mod", featuredMod,
                "access", password == null ? "public" : "password",
                "visibility", "public",
                "enforce_rating_range", false));
        if (password != null) {
            message.put("password", password);
        }
        return game("game_host", message);
    }

    static ClientMessageCase hostGame(String requestId, String title) {
        return hostGame(requestId, title, IntegrationTestBase.MAP, null);
    }

    static ClientMessageCase joinGame(String requestId, int gameId, @Nullable String password) {
        Map<String, Object> message = new HashMap<>(Map.of(
                "command", "game_join",
                "request_id", requestId,
                "uid", gameId));
        if (password != null) {
            message.put("password", password);
        }
        return game("game_join", message);
    }

    static ClientMessageCase restoreGameSession(String requestId, int gameId) {
        return game("restore_game_session", Map.of(
                "command", "restore_game_session",
                "request_id", requestId,
                "game_id", gameId));
    }

    /// A GPGNet message from the game, as a `[command, args]` pair.
    static ClientMessageCase gpg(String command, Object... args) {
        return new ClientMessageCase("inbound.gpg." + command,
                                     JSON.writeValueAsString(Map.of("command", command,
                                                                    "target", "game",
                                                                    "args", List.of(args))));
    }

    private static ClientMessageCase game(String command, Map<String, Object> message) {
        return new ClientMessageCase("inbound.faf.game." + command, JSON.writeValueAsString(message));
    }
}
