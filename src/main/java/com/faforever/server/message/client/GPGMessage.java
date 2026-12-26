package com.faforever.server.message.client;

import com.faforever.server.jackson.CommaSeparatedIntDeserializer;
import com.faforever.server.jackson.EmbeddedJsonDeserializer;
import com.faforever.server.jackson.GPGMessageDeserializer;
import com.faforever.server.jackson.ResultDetailsDeserializer;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.KeyValue;
import com.faforever.server.message.client.dto.OptionValue;
import com.faforever.server.message.client.dto.ResultDetails;
import com.faforever.server.message.client.dto.SlotOption;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public sealed interface GPGMessage {

    String command();

    record Wrapped<T extends GPGMessage>(
            @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command",
                          include = JsonTypeInfo.As.EXTERNAL_PROPERTY)
            @JsonProperty("args")
            @JsonDeserialize(using = GPGMessageDeserializer.class)
            T content
    ) {
        @JsonProperty("target")
        public String target() {
            return "game";
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = HostGame.class, name = HostGame.COMMAND),
            @JsonSubTypes.Type(value = IceMsg.class, name = IceMsg.COMMAND),
            @JsonSubTypes.Type(value = JoinGame.class, name = JoinGame.COMMAND),
            @JsonSubTypes.Type(value = ConnectToPeer.class, name = ConnectToPeer.COMMAND),
            @JsonSubTypes.Type(value = DisconnectFromPeer.class, name = DisconnectFromPeer.COMMAND),
    })
    sealed interface Server extends GPGMessage {}

    @JsonSubTypes({
            @JsonSubTypes.Type(value = AIOption.class, name = AIOption.COMMAND),
            @JsonSubTypes.Type(value = Bottleneck.class, name = Bottleneck.COMMAND),
            @JsonSubTypes.Type(value = BottleneckCleared.class, name = BottleneckCleared.COMMAND),
            @JsonSubTypes.Type(value = Chat.class, name = Chat.COMMAND),
            @JsonSubTypes.Type(value = ClearSlot.class, name = ClearSlot.COMMAND),
            @JsonSubTypes.Type(value = Desync.class, name = Desync.COMMAND),
            @JsonSubTypes.Type(value = Disconnected.class, name = Disconnected.COMMAND),
            @JsonSubTypes.Type(value = EstablishedPeer.class, name = EstablishedPeer.COMMAND),
            @JsonSubTypes.Type(value = DisconnectedPeer.class, name = DisconnectedPeer.COMMAND),
            @JsonSubTypes.Type(value = EnforceRating.class, name = EnforceRating.COMMAND),
            @JsonSubTypes.Type(value = GameEnded.class, name = GameEnded.COMMAND),
            @JsonSubTypes.Type(value = GameFull.class, name = GameFull.COMMAND),
            @JsonSubTypes.Type(value = GameMods.class, name = GameMods.COMMAND),
            @JsonSubTypes.Type(value = GameOption.class, name = GameOption.COMMAND),
            @JsonSubTypes.Type(value = GameResult.class, name = GameResult.COMMAND),
            @JsonSubTypes.Type(value = GameState.class, name = GameState.COMMAND),
            @JsonSubTypes.Type(value = IceMsg.class, name = IceMsg.COMMAND),
            @JsonSubTypes.Type(value = JsonStats.class, name = JsonStats.COMMAND),
            @JsonSubTypes.Type(value = XMLStats.class, name = XMLStats.COMMAND),
            @JsonSubTypes.Type(value = ProcessNatPacket.class, name = ProcessNatPacket.COMMAND),
            @JsonSubTypes.Type(value = LaunchStatus.class, name = LaunchStatus.COMMAND),
            @JsonSubTypes.Type(value = OperationComplete.class, name = OperationComplete.COMMAND),
            @JsonSubTypes.Type(value = PlayerOption.class, name = PlayerOption.COMMAND),
            @JsonSubTypes.Type(value = Rehost.class, name = Rehost.COMMAND),
            @JsonSubTypes.Type(value = Beat.class, name = Beat.COMMAND),
            @JsonSubTypes.Type(value = TeamkillHappened.class, name = TeamkillHappened.COMMAND),
            @JsonSubTypes.Type(value = TeamkillReport.class, name = TeamkillReport.COMMAND),
    })
    sealed interface Client extends GPGMessage {

        sealed interface GameSetting extends GPGMessage.Client
                permits SlotSetting, ClearSlot, GameMods, GameOption {}

        sealed interface SlotSetting extends GameSetting permits AIOption, PlayerOption {
            SlotOption<?> option();
        }

    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record AIOption(
            String aiName,
            SlotOption<?> option
    ) implements Client.SlotSetting {
        public static final String COMMAND = "AIOption";

        @Override
        public String command() {
            return COMMAND;
        }


        @JsonCreator
        public static AIOption of(Args args) {
            return new AIOption(args.aiName(), SlotOption.of(args.key(), args.value()));
        }

        @JsonFormat(shape = JsonFormat.Shape.ARRAY)
        public record Args(String aiName, String key, OptionValue value) {}
    }

    record PlayerOption(
            int playerId,
            SlotOption<?> option
    ) implements Client.SlotSetting {
        public static final String COMMAND = "PlayerOption";

        @Override
        public String command() {
            return COMMAND;
        }


        @JsonCreator
        public static PlayerOption of(Args args) {
            return new PlayerOption(args.playerId(), SlotOption.of(args.key(), args.value()));
        }

        @JsonFormat(shape = JsonFormat.Shape.ARRAY)
        public record Args(int playerId, String key, OptionValue value) {}
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Bottleneck(
            Kind kind,
            long beatNumber,
            @JsonDeserialize(using = CommaSeparatedIntDeserializer.class)
            Collection<Integer> ids,
            double milliseconds
    ) implements Client {
        public static final String COMMAND = "Bottleneck";

        @Override
        public String command() {
            return COMMAND;
        }

        public sealed interface Kind {

            enum Known implements Kind {
                NOTHING, READINESS, DATA, ACK
            }

            record Unknown(String value) implements Kind {}

            @JsonCreator
            static Kind fromValue(String value) {
                return switch (value.toUpperCase(Locale.ROOT)) {
                    case "NOTHING" -> Known.NOTHING;
                    case "READINESS" -> Known.READINESS;
                    case "DATA" -> Known.DATA;
                    case "ACK" -> Known.ACK;
                    default -> new Kind.Unknown(value);
                };
            }

        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record BottleneckCleared(
    ) implements Client {
        public static final String COMMAND = "BottleneckCleared";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Chat(
            String message
    ) implements Client {
        public static final String COMMAND = "Chat";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record ClearSlot(
            int slot
    ) implements Client.GameSetting {
        public static final String COMMAND = "ClearSlot";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Desync(
            int beat,
            int army,
            String hash1,
            String hash2
    ) implements Client {
        public static final String COMMAND = "Desync";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Disconnected(
            String uid
    ) implements Client {
        public static final String COMMAND = "Disconnected";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record EstablishedPeer(
            String uid
    ) implements Client {
        public static final String COMMAND = "EstablishedPeer";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record DisconnectedPeer(
            String uid
    ) implements Client {
        public static final String COMMAND = "DisconnectedPeer";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record EnforceRating() implements Client {
        public static final String COMMAND = "EnforceRating";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record GameEnded() implements Client {
        public static final String COMMAND = "GameEnded";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record GameFull() implements Client {
        public static final String COMMAND = "GameFull";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    sealed interface GameMods extends Client.GameSetting {
        String COMMAND = "GameMods";

        @Override
        default String command() {
            return COMMAND;
        }

        @JsonCreator
        static GameMods from(KeyValue keyValue) {
            final String key = keyValue.key();
            return switch (keyValue.value()) {
                case OptionValue.Str(String strValue) when key.equalsIgnoreCase("uids") ->
                        new Uids(Set.of(strValue.split(" ")));
                case OptionValue.Int(int intValue) when key.equalsIgnoreCase("activated") -> new Activated(intValue);
                default -> throw new IllegalArgumentException("Unknown GameMods type");
            };
        }

        record Activated(int count) implements GameMods {}

        record Uids(Collection<String> uids) implements GameMods {}

    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record GameResult(
            int army,
            @JsonDeserialize(using = ResultDetailsDeserializer.class)
            ResultDetails result
    ) implements Client {
        public static final String COMMAND = "GameResult";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record GameState(
            Value value
    ) implements Client {
        public static final String COMMAND = "GameState";

        @Override
        public String command() {
            return COMMAND;
        }

        public sealed interface Value {
            enum Known implements Value {
                IDLE, LOBBY, LAUNCHING, ENDED
            }

            record Unknown(String value) implements Value {}

            @JsonCreator
            static Value fromValue(String value) {
                for (Known known : Known.values()) {
                    if (known.name().equalsIgnoreCase(value)) {
                        return known;
                    }
                }
                return new Unknown(value);
            }
        }
    }

    // IceMsg is both a client and a server message; without this it inherits Server's @JsonTypeInfo, which makes
    // binding its args array expect a type id. Wrapped and OutboundGPGMessage still write the command for it.
    @JsonTypeInfo(use = JsonTypeInfo.Id.NONE)
    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record IceMsg(
            int receiverId,
            String iceMessage
    ) implements Client, Server {
        public static final String COMMAND = "IceMsg";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    /// End-of-game army statistics, sent once by every client that is not watching a replay. The single arg is a JSON
    /// document: lua/sim/score.lua's ArmyScore table at game over, encoded by lua/system/dkson.lua.
    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record JsonStats(
            @JsonDeserialize(using = EmbeddedJsonDeserializer.class)
            JsonStatsPayload payload
    ) implements Client {
        public static final String COMMAND = "JsonStats";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record XMLStats(
            String xml
    ) implements Client {
        public static final String COMMAND = "Stats";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record ProcessNatPacket(
            String fromIpPort,
            String data
    ) implements Client {
        public static final String COMMAND = "ProcessNatPacket";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record LaunchStatus(
            Status status
    ) implements Client {
        public static final String COMMAND = "LaunchStatus";

        @Override
        public String command() {
            return COMMAND;
        }

        public sealed interface Status {
            enum Known implements LaunchStatus.Status {
                CONNECTING, MISSING_LOCAL_PEERS, REJOINING, READY, EJECTED, REJECTED, FAILED, HOSTING
            }

            record Unknown(String value) implements LaunchStatus.Status {}

            @JsonCreator
            static Status fromValue(String value) {
                for (Status.Known known : Status.Known.values()) {
                    if (known.name().replace("_", " ").equalsIgnoreCase(value)) {
                        return known;
                    }
                }
                return new Status.Unknown(value);
            }
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record OperationComplete(
            boolean primary,
            boolean secondary,
            LocalTime time
    ) implements Client {
        public static final String COMMAND = "OperationComplete";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Rehost(
    ) implements Client {
        public static final String COMMAND = "Rehost";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Beat(
            int tick,
            int gameSpeed
    ) implements Client {
        public static final String COMMAND = "Beat";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record TeamkillHappened(
            int time,
            int victimId,
            String victimName,
            int killerId,
            String killerName
    ) implements Client {
        public static final String COMMAND = "TeamkillHappened";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record TeamkillReport(
            int time,
            String victimId,
            String victimName,
            String killerId,
            String killerName
    ) implements Client {
        public static final String COMMAND = "TeamkillReport";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Unknown(
            String rawCommand,
            List<Object> args
    ) implements Client {

        public static final String COMMAND = "Unknown";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Invalid(
            String rawCommand,
            List<Object> args
    ) implements Client {

        public static final String COMMAND = "Invalid";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record HostGame(
            String mapName
    ) implements Server {
        public static final String COMMAND = "HostGame";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record JoinGame(
            String playerName,
            int playerId
    ) implements Server {
        public static final String COMMAND = "JoinGame";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record ConnectToPeer(
            String playerName,
            int playerId,
            boolean offer
    ) implements Server {
        public static final String COMMAND = "ConnectToPeer";

        @Override
        public String command() {
            return COMMAND;
        }
    }


    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record DisconnectFromPeer(
            int playerId
    ) implements Server {
        public static final String COMMAND = "DisconnectFromPeer";

        @Override
        public String command() {
            return COMMAND;
        }
    }


}
