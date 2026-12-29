package org.leavesmc.leaves.protocol;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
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
import org.leavesmc.leaves.carpet.CarpetAsyncCommandResults;
import org.leavesmc.leaves.carpet.CarpetClientCommandResult;
import org.leavesmc.leaves.carpet.CarpetScriptCommand;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.carpet.CarpetTranslations;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.protocol.core.LeavesCustomPayload;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.LeavesProtocolManager;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@LeavesProtocol.Register(namespace = "carpet")
public class CarpetServerProtocol implements LeavesProtocol {

    public static final String PROTOCOL_ID = "carpet";
    public static final String VERSION = ProtocolUtils.buildProtocolVersion(PROTOCOL_ID);

    private static final String HI = "69";
    private static final String HELLO = "420";

    private static final int MAX_COMMAND = 16_384;
    private static final int MAX_ID = 1_024;

    // Main-thread lifecycle state. A vanilla client never acknowledges our HI.
    private static boolean advertised;

    private record ClientSession(ServerPlayer player, String version) {}
    private static final Map<UUID, ClientSession> clients = new ConcurrentHashMap<>();

    @Contract("_ -> new")
    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(PROTOCOL_ID, path);
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerJoin(ServerPlayer player) {
        if (!LeavesConfig.protocol.leavesCarpetSupport) return;
        org.leavesmc.leaves.carpet.ams.AmsWelcomeMessage.sendAsync(player).exceptionally(failure -> {
            if (!player.hasDisconnected()) LeavesLogger.LOGGER.warn("AMS welcome message was not delivered", failure);
            return null;
        });
        org.leavesmc.leaves.carpet.ams.AmsManagementCommands.onJoin(player);
        if (CarpetScriptCommand.fullEnabled()) carpet.script.external.ScarpetRuntime.onJoin(player);
        sendHi(player);
    }

    private static void sendHi(ServerPlayer player) {
        CompoundTag data = new CompoundTag();
        data.putString(HI, VERSION);
        ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(data));
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(ServerPlayer player) {
        if (CarpetScriptCommand.fullEnabled() && !player.level().getServer().isStopped()) {
            carpet.script.external.ScarpetRuntime.onLeave(player, net.minecraft.network.chat.Component.translatable("multiplayer.disconnect.generic"));
        }
        clients.computeIfPresent(player.getUUID(), (id, session) -> session.player == player ? null : session);
    }

    @ProtocolHandler.PayloadReceiver(payload = CarpetPayload.class)
    private static void handleHello(ServerPlayer player, CarpetPayload payload) {
        MinecraftServer.getServer().execute(() -> {
            if (!online(player)) return;
            var hello = payload.nbt.getString(HELLO);
            if (hello.isPresent()) {
                String version = hello.get();
                if (version.length() > 256 || version.chars().anyMatch(Character::isISOControl)) return;
                ClientSession old = clients.put(player.getUUID(), new ClientSession(player, version));
                if (old == null || old.player != player) {
                    LeavesLogger.LOGGER.info("Player {} joined with Carpet {}", player.getScoreboardName(), version);
                }
                sendServerData(player);
                return;
            }
            if (!hasClient(player)) return;
            payload.nbt.getCompound("clientCommand").ifPresent(request -> {
                String raw = request.getString("command").orElse("");
                String requestId = request.getString("id").orElse("");
                if (raw.length() > MAX_COMMAND || requestId.isEmpty() || requestId.length() > MAX_ID) return;
                String command = raw.strip();
                if (command.startsWith("/")) command = command.substring(1);
                if (!command.isBlank()) respond(player, requestId, command, false);
            });
        });
    }

    @ProtocolHandler.PayloadReceiver(payload = RulePayload.class)
    private static void handleRule(ServerPlayer player, RulePayload payload) {
        MinecraftServer.getServer().execute(() -> {
            if (!online(player) || !hasClient(player)) return;
            String name = payload.nbt.getString("Rule").orElse("");
            String value = payload.nbt.getString("Value").orElse("");
            if (!CarpetRuleRegistry.isAvailable(name) || value.isBlank() || value.length() > 1024) return;
            respond(player, name, "carpet " + name + " " + value, true);
        });
    }

    private static boolean online(ServerPlayer player) {
        return LeavesConfig.protocol.leavesCarpetSupport && !player.hasDisconnected()
            && MinecraftServer.getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static boolean hasClient(ServerPlayer player) {
        var session = clients.get(player.getUUID());
        return session != null && session.player == player;
    }

    public static boolean isValidCarpetPlayer(ServerPlayer player) {
        return LeavesConfig.protocol.leavesCarpetSupport && !GeneralCompatConfig.superSecretSetting && hasClient(player);
    }

    public static String getPlayerStatus(ServerPlayer player) {
        ClientSession session = clients.get(player.getUUID());
        return session != null && session.player == player && LeavesConfig.protocol.leavesCarpetSupport
            && !GeneralCompatConfig.superSecretSetting ? "carpet " + session.version : "vanilla";
    }

    public static void sendCustomCommand(ServerPlayer player, String key, Tag tag) {
        if (!isValidCarpetPlayer(player)) return;
        CompoundTag data = new CompoundTag();
        data.put(key, tag.copy());
        MinecraftServer.getServer().execute(() -> {
            if (isValidCarpetPlayer(player) && online(player) && !player.isRemoved()) {
                ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(data));
            }
        });
    }

    private static void respond(ServerPlayer player, String id, String command, boolean legacyRule) {
        var result = new CarpetClientCommandResult(player, legacyRule);
        try (var pending = CarpetAsyncCommandResults.open()) {
            player.connection.performCarpetCommand(command, result);
            var completion = pending.completionFuture();
            if (!completion.isDone() || completion.isCompletedExceptionally()) {
                var server = player.level().getServer();
                completion.whenComplete((unused, failure) -> server.execute(() -> {
                    if (failure != null) result.fail("Command failed");
                    sendCommandResult(player, id, result);
                }));
                return;
            }
        } catch (IllegalArgumentException invalid) {
            result.fail(invalid.getMessage());
        } catch (RuntimeException unexpected) {
            LeavesLogger.LOGGER.warn("Carpet command failed for {}", player.getScoreboardName(), unexpected);
            result.fail("Command failed");
        }
        sendCommandResult(player, id, result);
    }

    private static void sendCommandResult(ServerPlayer player, String id, CarpetClientCommandResult result) {
        if (!online(player) || !hasClient(player)) return;
        CompoundTag response = new CompoundTag();
        response.put("clientCommand", result.snapshot(id));
        ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(response));
    }

    /** Called after both config files have loaded, before the first player joins. */
    public static void initializeSessions() {
        advertised = LeavesConfig.protocol.leavesCarpetSupport;
        AmsNetworkProtocol.initializeSessions();
        CarpetScriptCommand.refresh();
    }

    public static void refreshSessions() {
        CarpetScriptCommand.refresh();
        AmsNetworkProtocol.refreshSessions();
        boolean enabled = LeavesConfig.protocol.leavesCarpetSupport;
        if (!enabled) clients.clear();
        else clients.values().removeIf(session -> !online(session.player));
        if (advertised == enabled) return;
        advertised = enabled;
        var channels = Set.of(CarpetPayload.HELLO_ID.toString(), RulePayload.RULE_ID.toString(),
                CarpetOrgFinderProtocol.CHANNEL);
        for (ServerPlayer player : MinecraftServer.getServer().getPlayerList().getPlayers()) {
            if (player.hasDisconnected()) continue;
            LeavesProtocolManager.sendChannelUpdate(player, enabled, channels);
            if (enabled) sendHi(player);
        }
    }

    public static void shutdown() {
        clients.clear();
    }

    public static void broadcast(Set<String> names) {
        if (clients.isEmpty() || !LeavesConfig.protocol.leavesCarpetSupport || GeneralCompatConfig.superSecretSetting) return;
        if (names.stream().noneMatch(name -> !name.equals("removed") && CarpetRuleRegistry.isAvailable(name))) return;
        clients.values().removeIf(session -> !online(session.player));
        // A player may have missed several updates while rule broadcasts were disabled.
        if (names.contains("superSecretSetting")) {
            clients.values().forEach(session -> sendServerData(session.player));
            return;
        }
        if (names.contains("language") && CarpetTranslations.automatic()) {
            clients.values().forEach(session -> sendRules(session.player, names, false));
            return;
        }
        CompoundTag data = new CompoundTag();
        CarpetRules.write(data, names, false, CarpetTranslations.languageFor(null));
        clients.values().forEach(session -> ProtocolUtils.sendPayloadPacket(session.player, new CarpetPayload(data)));
    }

    public static void onLocaleChange(ServerPlayer player) {
        if (CarpetTranslations.automatic() && isValidCarpetPlayer(player) && online(player)) {
            sendRules(player, Set.of("language"), false);
        }
    }

    private static void sendServerData(ServerPlayer player) {
        sendRules(player, CarpetRuleRegistry.availableNames(), true);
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

    public static final class CarpetRules {
        // This holder may be initialized by a Leaves validator before config and the server are ready.
        private static final Map<RuleKey, CarpetRule> external = new ConcurrentHashMap<>();
        private record RuleKey(String manager, String name) {}
        private static int batching;
        private static boolean dirty;

        public static void write(@NotNull CompoundTag tag) {
            write(tag, CarpetRuleRegistry.availableNames(), true, CarpetTranslations.languageFor(null));
        }

        private static void write(CompoundTag tag, Set<String> names, boolean full, String language) {
            CompoundTag rules = new CompoundTag();
            for (String name : names) {
                if (name.equals("removed") || !CarpetRuleRegistry.isAvailable(name)) continue;
                var binding = CarpetRuleRegistry.get(name);
                String value = switch (name) {
                    case "language" -> language; // The client has no "auto" option.
                    case "defaultLoggers" -> CarpetLoggerProtocol.serializeConfiguredDefaults(GeneralCompatConfig.defaultLoggers);
                    default -> CarpetRuleRegistry.format(binding.value());
                };
                // Keep the original Leaves manager first, even when Lophine has an additional alias.
                String manager = switch (binding.section()) {
                    case "ams" -> "carpetamsaddition";
                    case "org" -> "carpetorgaddition";
                    case "tis" -> "carpettisaddition";
                    default -> "carpet";
                };
                emit(rules, manager, name, value);
                if (!manager.equals("carpet") && !name.equals("dropperNoItemCost") && !name.equals("blockHardnessSyncProtocol")) {
                    emit(rules, "carpet", name, value);
                }
                // Cross-module names in Lophine 26.3's CarpetProtocalDataBase.
                String alias = switch (name) {
                    case "optimizedDragonRespawn" -> "carpettisaddition";
                    case "hopperNoItemCost", "simpleInGameCalculator" -> "carpetorgaddition";
                    case "fakePlayerResident", "openFakePlayerInventory", "fakePlayerAutoReplaceTool",
                         "fakePlayerAutoReplenishment", "fakePlayerAutoFish", "fakePlayerReloadAction" -> "lophine";
                    case "fakePlayerAutoReplenishmentFormShulkerBox" -> "carpetamsaddition";
                    default -> null;
                };
                if (alias != null && !alias.equals(manager)) emit(rules, alias, name, value);
            }
            if (full) external.values().forEach(rule -> rule.writeNBT(rules));
            tag.put("Rules", rules);
        }

        private static void emit(CompoundTag rules, String manager, String name, String value) {
            if (manager.equals("carpettisaddition")) {
                value = switch (name) {
                    case "tickCommandPermission" -> Integer.toString(GeneralCompatConfig.normalizedTickCommandPermission());
                    case "tntFuseDuration" -> Integer.toString(GeneralCompatConfig.normalizedTntFuseDuration());
                    default -> value;
                };
            }
            new CarpetRule(manager, name, value).writeNBT(rules);
        }

        public static void refreshPca() {
            beginBatch();
            try {
                register(CarpetRule.of("pca", "pcaSyncProtocol", LeavesConfig.protocol.pca.enable));
                register(CarpetRule.of("pca", "pcaSyncPlayerEntity", LeavesConfig.protocol.pca.syncPlayerEntity));
            } finally {
                endBatch();
            }
        }

        public static synchronized void beginBatch() {
            batching++;
        }

        public static synchronized void endBatch() {
            if (batching > 0 && --batching == 0 && dirty) markDirty();
        }

        public static synchronized void register(CarpetRule rule) {
            if (!rule.equals(external.put(new RuleKey(rule.identifier, rule.name), rule))) markDirty();
        }

        public static synchronized void clear() {
            if (external.isEmpty()) return;
            external.clear();
            markDirty();
        }

        public static boolean hasRules() {
            return !external.isEmpty() || !CarpetRuleRegistry.availableNames().isEmpty();
        }

        private static void markDirty() {
            dirty = batching != 0;
            if (dirty || clients.isEmpty()) return;
            MinecraftServer.getServer().execute(() -> {
                if (!LeavesConfig.protocol.leavesCarpetSupport || GeneralCompatConfig.superSecretSetting) return;
                for (var client : clients.values()) if (online(client.player)) sendServerData(client.player);
            });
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

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, int value) {
            return new CarpetRule(identifier, name, Integer.toString(value));
        }

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, long value) {
            return new CarpetRule(identifier, name, Long.toString(value));
        }

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, float value) {
            return new CarpetRule(identifier, name, Float.toString(value));
        }

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, double value) {
            return new CarpetRule(identifier, name, Double.toString(value));
        }

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, String value) {
            return new CarpetRule(identifier, name, value);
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
