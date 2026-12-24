package com.faforever.server.interceptor.cdi;

import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.InboundGameMessage;
import com.faforever.server.message.service.PlayerLockRequest;
import com.faforever.server.message.service.PlayerSessionState;
import com.faforever.server.message.service.RatingUpdate;
import com.faforever.server.message.service.ServiceGameRequest;
import jakarta.annotation.Priority;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

import java.util.LinkedHashMap;
import java.util.Map;

/// Puts the ids of the message a method is handling into the MDC for the duration of the call, so every log line
/// written while handling it can be traced back to the request, player, session or game. The method's only parameter
/// is the message, either as it is or wrapped in a [Message].
@MDCPopulated
@Priority(0)
@Interceptor
public class MDCInterceptor {

    public static final String COMMAND = "command";
    public static final String REQUEST_ID = "requestId";
    public static final String PLAYER_ID = "playerId";
    public static final String SESSION_ID = "sessionId";
    public static final String GAME_ID = "gameId";

    @AroundInvoke
    Object logInvocation(InvocationContext context) throws Exception {
        @Nullable Object[] parameters = context.getParameters();
        if (parameters.length != 1) {
            return context.proceed();
        }

        Object parameter = parameters[0] instanceof Message<?> message ? message.getPayload() : parameters[0];
        try (MDCScope _ = MDCScope.of(contextOf(parameter))) {
            return context.proceed();
        }
    }

    private static Map<String, String> contextOf(@Nullable Object parameter) {
        Map<String, String> context = new LinkedHashMap<>();
        switch (parameter) {
            case InboundGameMessage<?>(long sessionId, int playerId, GameMessage.Client message) -> {
                context.put(REQUEST_ID, message.requestId());
                context.put(COMMAND, message.command());
                context.put(SESSION_ID, String.valueOf(sessionId));
                context.put(PLAYER_ID, String.valueOf(playerId));
            }
            case InboundGPGMessage<?>(long sessionId, int playerId, GPGMessage.Wrapped<?> _) -> {
                context.put(SESSION_ID, String.valueOf(sessionId));
                context.put(PLAYER_ID, String.valueOf(playerId));
            }
            case PlayerSessionState(int playerId, long sessionId, _, _) -> {
                context.put(SESSION_ID, String.valueOf(sessionId));
                context.put(PLAYER_ID, String.valueOf(playerId));
            }
            case PlayerLockRequest(String requestId, int playerId, _, _) -> {
                context.put(REQUEST_ID, requestId);
                context.put(PLAYER_ID, String.valueOf(playerId));
            }
            case RatingUpdate(int gameId, int playerId, _, _, _) -> {
                context.put(GAME_ID, String.valueOf(gameId));
                context.put(PLAYER_ID, String.valueOf(playerId));
            }
            case ServiceGameRequest request -> context.put(REQUEST_ID, request.requestId());
            case PlayerLaunchDetails details -> {
                context.put(SESSION_ID, String.valueOf(details.sessionId()));
                context.put(PLAYER_ID, String.valueOf(details.player().id()));
            }
            case null, default -> {}
        }
        return context;
    }

    /// Puts values into the MDC and, when closed, puts back what they replaced. Nested scopes can set the same key, for
    /// example a game's GPG message handled while a client command for the same player is in progress.
    public static final class MDCScope implements AutoCloseable {

        private final Map<String, @Nullable String> replaced = new LinkedHashMap<>();

        private MDCScope(Map<String, String> values) {
            values.forEach((key, value) -> {
                replaced.put(key, MDC.get(key));
                MDC.put(key, value);
            });
        }

        public static MDCScope of(Map<String, String> values) {
            return new MDCScope(values);
        }

        public static MDCScope of(String key, String value) {
            return new MDCScope(Map.of(key, value));
        }

        @Override
        public void close() {
            replaced.forEach((key, previous) -> {
                if (previous == null) {
                    MDC.remove(key);
                } else {
                    MDC.put(key, previous);
                }
            });
        }
    }
}
