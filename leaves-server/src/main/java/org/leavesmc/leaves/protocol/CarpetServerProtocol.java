package org.leavesmc.leaves.protocol;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.LeavesLogger;
import org.leavesmc.leaves.carpet.CarpetCompatCommand;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.carpet.CarpetTranslations;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;
import org.leavesmc.leaves.protocol.core.LeavesCustomPayload;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@LeavesProtocol.Register(namespace = "carpet")
public class CarpetServerProtocol implements LeavesProtocol {

    public static final String PROTOCOL_ID = "carpet";
    public static final String VERSION = ProtocolUtils.buildProtocolVersion(PROTOCOL_ID);

    private static final String HI = "69";
    private static final String HELLO = "420";

    private static final Set<ServerPlayer> activePlayers = new HashSet<>();

    @Contract("_ -> new")
    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(PROTOCOL_ID, path);
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerJoin(ServerPlayer player) {
        CompoundTag data = new CompoundTag();
        data.putString(HI, VERSION);
        ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(data));
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(ServerPlayer player) {
        activePlayers.remove(player);
    }

    @ProtocolHandler.PayloadReceiver(payload = CarpetPayload.class)
    private static void handleHello(ServerPlayer player, CarpetPayload payload) {
        MinecraftServer.getServer().execute(() -> {
            if (!online(player)) return;
            if (payload.nbt.getString(HELLO).isPresent()) {
                if (activePlayers.add(player)) {
                    LeavesLogger.LOGGER.info("Player {} joined with Carpet", player.getScoreboardName());
                    sendServerData(player);
                }
                return;
            }
            if (!activePlayers.contains(player)) return;
            payload.nbt.getCompound("clientCommand").ifPresent(request -> {
                String command = request.getString("command").orElse("").strip();
                String requestId = request.getString("id").orElse("");
                if (command.startsWith("/")) command = command.substring(1);
                if (requestId.isEmpty() || requestId.length() > 256 || command.length() > 1160) return;
                if (!command.equals("carpet") && !command.startsWith("carpet ")) return;
                respond(player, requestId, command.substring(6).strip());
            });
        });
    }

    @ProtocolHandler.PayloadReceiver(payload = RulePayload.class)
    private static void handleRule(ServerPlayer player, RulePayload payload) {
        MinecraftServer.getServer().execute(() -> {
            if (!online(player) || !activePlayers.contains(player)) return;
            String name = payload.nbt.getString("Rule").orElse("");
            String value = payload.nbt.getString("Value").orElse("");
            if (!CarpetRuleRegistry.names().contains(name) || value.isBlank() || value.length() > 1024) return;
            respond(player, name, name + " " + value);
        });
    }

    private static boolean online(ServerPlayer player) {
        return LeavesConfig.protocol.leavesCarpetSupport && !player.hasDisconnected()
            && MinecraftServer.getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static void respond(ServerPlayer player, String id, String arguments) {
        CompoundTag result = new CompoundTag();
        result.putString("id", id);
        ListTag output = new ListTag();
        try {
            int count = CarpetCompatCommand.run(player.getBukkitEntity(), arguments, Cause.PROTOCOL, line -> {
                if (output.size() < 12) output.add(StringTag.valueOf(line));
            });
            result.putInt("return", count);
            result.put("output", output);
        } catch (IllegalArgumentException e) {
            result.putInt("return", 0);
            result.putString("error", e.getMessage());
        }
        CompoundTag response = new CompoundTag();
        response.put("clientCommand", result);
        ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(response));
    }

    public static void refreshSessions() {
        if (!LeavesConfig.protocol.leavesCarpetSupport) {
            activePlayers.clear();
        } else {
            for (ServerPlayer player : MinecraftServer.getServer().getPlayerList().getPlayers()) {
                if (!activePlayers.contains(player)) onPlayerJoin(player);
            }
        }
    }

    public static void broadcast(Set<String> names) {
        if (!LeavesConfig.protocol.leavesCarpetSupport || activePlayers.isEmpty()) return;
        activePlayers.removeIf(player -> !online(player));
        if (names.contains("language") && CarpetTranslations.automatic()) {
            activePlayers.forEach(player -> sendRules(player, names, false));
            return;
        }
        CompoundTag data = new CompoundTag();
        CarpetRules.write(data, names, false, CarpetTranslations.languageFor(null));
        activePlayers.forEach(player -> ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(data)));
    }

    public static void onLocaleChange(ServerPlayer player) {
        if (CarpetTranslations.automatic() && activePlayers.contains(player) && online(player)) {
            sendRules(player, Set.of("language"), false);
        }
    }

    private static void sendServerData(ServerPlayer player) {
        sendRules(player, CarpetRuleRegistry.names(), true);
    }

    private static void sendRules(ServerPlayer player, Set<String> names, boolean full) {
        CompoundTag data = new CompoundTag();
        CarpetRules.write(data, names, full, CarpetTranslations.languageFor(player.getBukkitEntity()));
        ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(data));
    }

    @Override
    public boolean isActive() {
        return LeavesConfig.protocol.leavesCarpetSupport;
    }

    public static class CarpetRules {

        private static final Map<String, CarpetRule> rules = new HashMap<>();

        public static void write(@NotNull CompoundTag tag) {
            write(tag, CarpetRuleRegistry.names(), true, CarpetTranslations.languageFor(null));
        }

        private static void write(CompoundTag tag, Set<String> names, boolean includeExternal, String language) {
            CompoundTag rulesNbt = new CompoundTag();
            for (String name : names) {
                if (name.equals("removed")) continue;
                var binding = CarpetRuleRegistry.get(name);
                String manager = switch (binding.section()) {
                    case "ams" -> "carpetamsaddition";
                    case "org" -> "carpetorgaddition";
                    case "tis" -> "carpettisaddition";
                    default -> "carpet";
                };
                // The upstream rule is strict: never expose our local "auto" selector to a modded client.
                String value = name.equals("language") ? language : CarpetRuleRegistry.format(binding.value());
                new CarpetRule(manager, name, value).writeNBT(rulesNbt);
            }
            if (includeExternal) rules.values().forEach(rule -> rule.writeNBT(rulesNbt));

            tag.put("Rules", rulesNbt);
        }

        public static void register(CarpetRule rule) {
            if (!rules.containsKey(rule.name) || !rules.get(rule.name).equals(rule)) {
                rules.put(rule.name, rule);
                activePlayers.forEach(CarpetServerProtocol::sendServerData);
            }
        }
    }

    public record CarpetRule(String identifier, String name, String value) {

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, Enum<?> value) {
            return new CarpetRule(identifier, name, value.name().toLowerCase(Locale.ROOT));
        }

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, boolean value) {
            return new CarpetRule(identifier, name, Boolean.toString(value));
        }

        public void writeNBT(@NotNull CompoundTag rules) {
            CompoundTag rule = new CompoundTag();
            String key = name;

            while (rules.contains(key)) {
                key = key + "2";
            }

            rule.putString("Value", value);
            rule.putString("Manager", identifier);
            rule.putString("Rule", name);
            rules.put(key, rule);
        }
    }

    public record RulePayload(CompoundTag nbt) implements LeavesCustomPayload {
        @ID
        private static final Identifier RULE_ID = CarpetServerProtocol.id("rule");

        @Codec
        private static final StreamCodec<FriendlyByteBuf, RulePayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.COMPOUND_TAG, RulePayload::nbt, RulePayload::new
        );
    }

    public record CarpetPayload(CompoundTag nbt) implements LeavesCustomPayload {
        @ID
        private static final Identifier HELLO_ID = CarpetServerProtocol.id("hello");

        @Codec
        private static final StreamCodec<FriendlyByteBuf, CarpetPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.COMPOUND_TAG, CarpetPayload::nbt, CarpetPayload::new
        );
    }
}
