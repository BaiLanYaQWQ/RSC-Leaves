package leavestest;

import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundTabListPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.CarpetLoggerStorage;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisDebugSettings;
import org.leavesmc.leaves.carpet.tis.TisSamplingLoggers;
import org.leavesmc.leaves.carpet.tis.TisTickRules;
import org.leavesmc.leaves.protocol.CarpetLoggerProtocol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/** Uses Phase 2's disconnected packet receiver. Never writes a real account or saves a new subscription. */
final class CompatLogAccessTest {
    private final PhaseOneTest rules;
    private final Map<String, Object> original = new LinkedHashMap<>();

    CompatLogAccessTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    private void set(String key, Object value) throws Exception {
        original.putIfAbsent(key, CarpetRuleRegistry.get(key).value());
        rules.set(key, value);
    }

    void run(ServerPlayer player, List<Packet<?>> packets) throws Exception {
        try {
            commands(player);
            window();
            subscriptions(player, packets);
            var result = new ArrayList<String>();
            check(TisDebugSettings.audit(result::add), "ultraSecretSetting mixin_audit " + result);
            Bukkit.getLogger().info("[LOG-ACCESS] PASS tick switches, command gates, sampling, first subscription, subscription restore, HUD and " + result.getFirst());
        } finally {
            for (var entry : original.entrySet()) rules.set(entry.getKey(), entry.getValue());
        }
    }

    private void commands(ServerPlayer player) throws Exception {
        var source = player.createCommandSourceStack();
        var dispatcher = MinecraftServer.getServer().getCommands().getDispatcher();
        for (var gate : Map.of("raycast", "commandRaycast", "refresh", "commandRefresh", "removeentity", "commandRemoveEntity",
                "sleep", "commandSleep", "possession", "commandPossession", "possess", "commandPossession").entrySet()) {
            var node = dispatcher.getRoot().getChild(gate.getKey());
            check(node != null, "missing command " + gate);
            set(gate.getValue(), "false");
            check(!node.canUse(source), "disabled " + gate);
            set(gate.getValue(), "true");
            check(node.canUse(source), "enabled " + gate);
        }
        var features = Map.<String, BooleanSupplier>of(
                "tickCommandEnhance", TisTickRules::enhance,
                "tickFreezeCommandToggleable", TisTickRules::toggleFreeze,
                "tickFreezeDeepCommand", TisTickRules::deepFreeze,
                "tickProfilerCommandsReintroduced", TisTickRules::profiler,
                "tickWarpCommandAsAnAlias", TisTickRules::warp,
                "tickSprintZeroMeansStop", TisTickRules::zeroStopsSprint);
        set("tickCommandCarpetfied", false);
        for (String key : features.keySet()) set(key, false);
        for (String key : features.keySet()) {
            set(key, true);
            for (var flag : features.entrySet()) check(flag.getValue().getAsBoolean() == key.equals(flag.getKey()), key + " vs " + flag);
            set(key, false);
        }
        set("tickCommandPermission", "3");
        check(GeneralCompatConfig.normalizedTickCommandPermission() == 3, "default tick permission");
        set("tickCommandCarpetfied", true);
        check(GeneralCompatConfig.normalizedTickCommandPermission() == 2, "carpet tick permission");
        check(features.values().stream().allMatch(BooleanSupplier::getAsBoolean), "combined switches");
        set("commandTick", "true");
        set("tickCommandPermission", "true");
        check(TisTickRules.canUse(source), "guest tick permission");
        set("commandTick", "false");
        check(!TisTickRules.canUse(source), "Carpet tick disabled");
        set("commandTick", "true");
        set("tickCommandPermission", "false");
        check(!TisTickRules.canUse(source), "TIS tick disabled");
    }

    private void window() throws Exception {
        set("entityIdCounterLoggerSamplingDuration", 2);
        var type = Class.forName(TisSamplingLoggers.class.getName() + "$IdWindow");
        var create = type.getDeclaredConstructor();
        var add = type.getDeclaredMethod("add", int.class);
        var rate = type.getDeclaredMethod("rate");
        create.setAccessible(true);
        add.setAccessible(true);
        rate.setAccessible(true);
        var ids = create.newInstance();
        add.invoke(ids, Integer.MAX_VALUE);
        add.invoke(ids, Integer.MIN_VALUE);
        add.invoke(ids, Integer.MIN_VALUE + 5);
        check(rate.invoke(ids).equals(3.0), "entity id wrap and rolling average");

        set("lightQueueLoggerSamplingDuration", 2);
        type = Class.forName(TisSamplingLoggers.class.getName() + "$LightWindow");
        create = type.getDeclaredConstructor();
        add = type.getDeclaredMethod("add", long[].class);
        var summary = type.getDeclaredMethod("summary");
        create.setAccessible(true);
        add.setAccessible(true);
        summary.setAccessible(true);
        var light = create.newInstance();
        add.invoke(light, new long[]{1000, 900, 100});
        add.invoke(light, new long[]{2, 6, 96});
        add.invoke(light, new long[]{6, 8, 94});
        var snapshot = summary.invoke(light);
        for (var expected : Map.of("enqueued", 4.0, "executed", 7.0, "queueSize", 94.0).entrySet()) {
            var field = snapshot.getClass().getDeclaredMethod(expected.getKey());
            field.setAccessible(true);
            check(((Number) field.invoke(snapshot)).doubleValue() == expected.getValue(), "rolling light queue " + expected);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, Map<String, String>> map(Class<?> owner, String key) throws Exception {
        var field = owner.getDeclaredField(key);
        field.setAccessible(true);
        return (Map<UUID, Map<String, String>>) field.get(null);
    }

    private static void sampleBeforeSubscribe(ServerPlayer player) throws Exception {
        check(!CarpetLoggerProtocol.hasSubscribers("lightQueue") && !CarpetLoggerProtocol.hasSubscribers("entityIdCounter"),
            "idle sampling fixture");
        var level = player.level();
        var queue = level.getChunkSource().getLightEngine().starlight$getLightEngine().getServerLightQueue();
        TisSamplingLoggers.reset();
        TisSamplingLoggers.globalTick(level.getServer());
        level.getNextEntityId();
        // Mark both activity counters. Real lighting workers can add samples concurrently.
        long marker = 1L << 42;
        try {
            for (String name : List.of("carpetEnqueuedTasks", "carpetExecutedTasks")) {
                var field = queue.getClass().getDeclaredField(name);
                field.setAccessible(true);
                ((AtomicLong) field.get(queue)).addAndGet(marker);
            }
            TisSamplingLoggers.globalTick(level.getServer());
            long[] idle = queue.carpetDrainLightStatistics();
            check(idle[0] < marker && idle[1] < marker, "idle light activity leaked into the first sample");
        } finally {
            queue.carpetDrainLightStatistics();
        }
    }

    private void subscriptions(ServerPlayer player, List<Packet<?>> packets) throws Exception {
        var saved = map(CarpetLoggerStorage.class, "VALUES");
        var sessions = map(CarpetLoggerProtocol.class, "SUBSCRIPTIONS");
        var id = player.getUUID();
        var name = player.getScoreboardName();
        check(!saved.containsKey(id) && !sessions.containsKey(id), "unused synthetic UUID");
        set("persistentLoggerSubscription", true);
        set("loggerMovement", "false");
        set("HUDLoggerUpdateInterval", 3);
        try {
            sampleBeforeSubscribe(player);
            var restored = Map.of("tps", "", "entityIdCounter", "hud", "lightQueue", "dynamic");
            var configured = new LinkedHashMap<>(restored);
            configured.putAll(Map.of("movement", "@a", "tnt", "bad", "unknown", "full"));
            saved.put(id, Map.copyOf(configured));
            CarpetLoggerProtocol.onPlayerJoin(player);
            check(CarpetLoggerProtocol.subscriptions(name).equals(restored), "restored, gated and invalid options");
            CarpetLoggerProtocol.onHudTick();
            var first = tab(packets).footer().getString();
            check(first.lines().anyMatch(line -> line.matches("EID .* [1-9][0-9]*/s")), "first entity sample " + first);
            packets.clear();
            CarpetLoggerProtocol.onGlobalTick(4);
            check(packets.stream().noneMatch(ClientboundTabListPacket.class::isInstance), "HUD cadence");
            CarpetLoggerProtocol.onGlobalTick(6);
            check(tab(packets).footer().getString().contains("TPS: "), "TPS on HUD");
            CarpetLoggerProtocol.setScarpetHud(player, Component.literal("top"), Component.literal("bottom"));
            var custom = tab(packets);
            check(custom.header().getString().equals("top") && custom.footer().getString().endsWith("bottom"), "script overlay");
            CarpetLoggerProtocol.setScarpetHud(player, null, null);
            check(!tab(packets).footer().getString().contains("bottom"), "overlay removed");
            CarpetLoggerProtocol.onPlayerLeave(player);
            check(!CarpetLoggerProtocol.hasSubscribers("tps"), "disconnect removes active state");
            set("persistentLoggerSubscription", false);
            saved.put(id, Map.of("packets", ""));
            CarpetLoggerProtocol.onPlayerJoin(player);
            check(CarpetLoggerProtocol.subscriptions(name).equals(restored), "same process reconnect");
        } finally {
            CarpetLoggerProtocol.onPlayerLeave(player);
            sessions.remove(id);
            saved.remove(id);
            packets.clear();
        }
    }

    private static ClientboundTabListPacket tab(List<Packet<?>> packets) {
        return packets.stream().filter(ClientboundTabListPacket.class::isInstance).map(ClientboundTabListPacket.class::cast)
                .reduce((previous, latest) -> latest).orElseThrow(() -> new AssertionError("missing tab list update"));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("[LOG-ACCESS] " + message);
    }
}
