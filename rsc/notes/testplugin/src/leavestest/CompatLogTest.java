package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.CarpetLoggerStorage;
import org.leavesmc.leaves.carpet.tis.TisLifetimeTracker;
import org.leavesmc.leaves.carpet.tis.TisMicroTiming;
import org.leavesmc.leaves.carpet.tis.TisRaidCommand;
import org.leavesmc.leaves.carpet.tis.TisRedstoneDustOrder;
import org.leavesmc.leaves.carpet.tis.TisTranslations;
import org.leavesmc.leaves.protocol.CarpetLoggerProtocol;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Synchronous fixture on the opt-in disposable server. No live logger file or real player is used. */
final class CompatLogTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final ServerLevel level = server.overworld();
    private final BlockPos pos = new BlockPos(7, 223, 7);

    CompatLogTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && level.isFlat() && Bukkit.getOnlinePlayers().isEmpty()
            && level.getChunkIfLoaded(pos) != null && level.getBlockState(pos).isAir(), "isolated world");
        new CompatLogSystemsTest(rules).run();
        new CompatLogManipulateTest(rules).run();
        storage();
        var player = PhaseTwoPlayer.create(level, "CompatLogger", pos);
        try {
            timing(player);
            raycastLocale(player);
            trackers(player);
        } finally {
            TisLifetimeTracker.reset();
            TisRaidCommand.stopAtShutdown();
            PhaseTwoPlayer.remove(player);
        }
        Bukkit.getLogger().info("[LOG] PASS logger defaults, UUID persistence, malformed input, TIS locale, raycast sender locale, network timing, raid and item lifetime, block/duplicate scheduled ticks, piston and redstone order");
    }

    private static void storage() throws Exception {
        check(CarpetLoggerProtocol.loggerNames().containsAll(List.of("tps", "packets", "tnt", "projectiles", "fallingBlocks",
            "explosions", "pathfinding", "raid", "entityIdCounter", "lightQueue", "movement", "lifetime", "item", "xporb",
            "phantom", "microTiming", "mobcaps", "counter", "xcounter")), "logger catalogue");
        var parse = CarpetLoggerProtocol.class.getDeclaredMethod("parseConfiguredDefaults", List.class);
        parse.setAccessible(true);
        var defaults = parse.invoke(null, List.of("TPS, tnt full", "unknown", "lightqueue", "microTiming bad"));
        check(defaults.equals(Map.of("tps", "", "tnt", "full", "lightQueue", "dynamic")), "default options " + defaults);
        var read = CarpetLoggerStorage.class.getDeclaredMethod("readFile", Path.class);
        var write = CarpetLoggerStorage.class.getDeclaredMethod("writeFile", Path.class, Map.class);
        read.setAccessible(true);
        write.setAccessible(true);
        var directory = Files.createTempDirectory("leaves-logger-fixture");
        var file = directory.resolve("subscriptions.json");
        try {
            Map<UUID, Map<String, String>> data = Map.of(UUID.randomUUID(), Map.of("tnt", "full", "tps", ""), UUID.randomUUID(), Map.of());
            write.invoke(null, file, data);
            check(data.equals(read.invoke(null, file)), "UUID and empty subscriptions");
            Files.writeString(file, "{bad-json");
            try {
                read.invoke(null, file);
                throw new AssertionError("Accepted corrupt logger file");
            } catch (InvocationTargetException expected) {
                check(expected.getCause() instanceof IOException && Files.readString(file).equals("{bad-json"), "malformed subscriptions");
            }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }

    private void timing(ServerPlayer player) throws Exception {
        var events = new ArrayList<TisMicroTiming.Event>();
        Consumer<TisMicroTiming.Event> capture = events::add;
        var old = level.getBlockState(pos);
        var login = new Connection(PacketFlow.SERVERBOUND);
        var play = new Connection(PacketFlow.SERVERBOUND) {
            { this.packetListener = player.connection; }
        };
        TisMicroTiming.trackScriptPosition(pos, true);
        TisMicroTiming.addListener(capture);
        try {
            rules.set("microTiming", false);
            check(TisMicroTiming.connection(play) == TisMicroTiming.noop(), "inactive network scope");
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            check(events.isEmpty(), "disabled timing");
            rules.set("microTiming", true);
            rules.set("microTimingTarget", "marker_only");
            try (var outer = TisMicroTiming.phase(level, "fixture", null)) {
                for (var connection : List.of(login, play)) {
                    try (var scope = TisMicroTiming.connection(connection)) {
                        TisMicroTiming.event(level, pos, Blocks.STONE, "connection", "", false);
                    }
                }
                TisMicroTiming.event(level, pos, Blocks.STONE, "after", "", false);
            }
            check(events.stream().map(e -> e.phase().toString()).toList().equals(List.of(
                "network[connection]", "network[" + player.getScoreboardName() + "]", "fixture")), "network timing " + events);
            events.clear();
            level.setBlock(pos, Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
            check(events.stream().anyMatch(e -> e.event().equals("block_replace") && e.data().contains("eventType=action_start"))
                && events.stream().anyMatch(e -> e.event().equals("block_replace") && e.data().contains("result=true")), "block replacement " + events);
            var queue = new LevelTicks<Block>(ignored -> true, level, true);
            queue.addContainer(ChunkPos.containing(pos), new LevelChunkTicks<>());
            var tick = new ScheduledTick<Block>(Blocks.GLASS, pos, level.getGameTime(), 5);
            queue.schedule(tick);
            queue.schedule(tick);
            var fired = new ArrayList<BlockPos>();
            queue.tick(level.getGameTime(), 10, (position, block) -> fired.add(position));
            check(fired.equals(List.of(pos))
                && events.stream().filter(e -> e.event().equals("schedule_tile_tick")).count() == 2
                && events.stream().anyMatch(e -> e.event().equals("schedule_tile_tick") && e.data().contains("success=false"))
                && events.stream().anyMatch(e -> e.event().equals("execute_tile_tick") && e.phase().stage().equals("tile_tick")), "scheduled tick " + events);
            new PistonStructureResolver(level, pos, Direction.UP, true).resolve();
            check(events.stream().anyMatch(e -> e.event().equals("piston_compute_push_structure")), "piston computation");
            var neighbors = new HashSet<BlockPos>();
            neighbors.add(pos);
            for (var direction : Direction.values()) neighbors.add(pos.relative(direction));
            for (String mode : List.of("false", "none", "true", "shuffle", "random_pos")) {
                var ordered = TisRedstoneDustOrder.order(neighbors, level, pos, mode);
                check(ordered.size() == 7 && ordered.containsAll(neighbors), "dust " + mode);
            }
        } finally {
            TisMicroTiming.removeListener(capture);
            TisMicroTiming.trackScriptPosition(pos, false);
            rules.set("microTiming", false);
            level.setBlock(pos, old, Block.UPDATE_CLIENTS);
        }
    }

    private void raycastLocale(ServerPlayer player) throws Exception {
        rules.set("commandRaycast", "true");
        rules.set("ultraSecretSetting", "false");
        String previous = player.language;
        try {
            var source = player.createCommandSourceStack();
            player.language = "zh_cn";
            raycastError(source, "invalid", "未知的形状模式 invalid");
            // Model /execute as a non-player while the command still replies to the player.
            var entity = new ItemEntity(level, 7, 223, 7, new ItemStack(Items.STONE));
            raycastError(source.withEntity(entity), "collider invalid", "未知的流体模式 invalid");
            player.language = "en_us";
            raycastError(source, "invalid", "Unknown shape mode invalid");
        } finally {
            player.language = previous;
        }
    }

    private void raycastError(CommandSourceStack source, String modes, String expected) throws Exception {
        try {
            server.getCommands().getDispatcher().execute("raycast block 7 223 7 7 224 7 " + modes, source);
            throw new AssertionError("Accepted invalid raycast mode");
        } catch (CommandSyntaxException error) {
            check(error.getRawMessage().getString().equals(expected), "raycast locale " + error.getMessage());
        }
    }

    private void trackers(ServerPlayer player) throws Exception {
        rules.set("commandLifeTime", "true");
        rules.set("commandRaid", "true");
        rules.set("commandLog", "true");
        var localized = TisTranslations.translate(TisTranslations.text("command.raid.no_raid"), player);
        check(!localized.getString().contains("carpettisaddition."), "TIS translation " + localized);
        check(command("raid tracking start") == 1 && command("raid tracking start") == 0, "raid session");
        var raid = new Raid(pos, Difficulty.NORMAL);
        check(raid.carpetView().center().equals(pos) && command("raid list full") == 1
            && command("raid tracking realtime") == 1 && command("raid tracking stop") == 1, "raid view and stop");
        check(command("lifetime filter global set @e[type=item]") == 1, "lifetime filter");
        check(command("lifetime tracking start") == 1 && command("lifetime tracking start") == 0, "lifetime session");
        var area = new AABB(pos).inflate(1);
        check(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "empty item fixture");
        try {
            Block.popResource(level, pos, new ItemStack(Items.BRICK, 3));
            var items = level.getEntitiesOfClass(ItemEntity.class, area);
            check(items.size() == 1 && TisLifetimeTracker.loggerOptions().contains("item"), "block item and selector");
            check(TisLifetimeTracker.hud("item", player).getFirst().getString().contains("1/0"), "lifetime spawn count");
            items.getFirst().discard();
            check(TisLifetimeTracker.hud("item", player).getFirst().getString().contains("1/1"), "lifetime removal count");
            check(command("lifetime item removal") == 1 && command("lifetime tracking stop") == 1
                && command("lifetime filter global clear") == 1, "lifetime report");
        } finally {
            for (var item : level.getEntitiesOfClass(ItemEntity.class, area)) item.discard();
        }
        rules.set("commandRaid", "false");
        try {
            check(command("raid list") == 0, "disabled raid");
        } catch (CommandSyntaxException denied) {
            // Brigadier hides roots rejected by the permission predicate.
        }
    }

    private int command(String text) throws CommandSyntaxException {
        return server.getCommands().getDispatcher().execute(text, server.createCommandSourceStack().withSuppressedOutput());
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError("[LOG] " + message);
    }
}
