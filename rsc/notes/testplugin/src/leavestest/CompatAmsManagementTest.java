package leavestest;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.ams.AmsAdministratorProtection;
import org.leavesmc.leaves.carpet.ams.AmsBlockChunkLoaders;
import org.leavesmc.leaves.carpet.ams.AmsBlockLoaderConfig;
import org.leavesmc.leaves.carpet.ams.AmsCommandPermissionLevels;
import org.leavesmc.leaves.carpet.ams.AmsLocationTags;
import org.leavesmc.leaves.carpet.ams.AmsManagementSettings;
import org.leavesmc.leaves.carpet.ams.AmsPlayerChunkLoading;
import org.leavesmc.leaves.carpet.ams.AmsRecipeLifecycle;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

/** Single-threaded, empty flat fixture. No connection, login, real player save or large tickets. */
final class CompatAmsManagementTest {
    private final CompatCounterTest test;
    private final PhaseOneTest rules;
    private final ServerLevel level;
    private final BlockPos pos;

    CompatAmsManagementTest(CompatCounterTest test) {
        this.test = test;
        rules = test.rules;
        level = test.level;
        pos = test.pos;
    }

    void run() throws Exception {
        check(level.isEmptyBlock(pos.below()) && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above()), "AMS fixture occupied");
        var player = PhaseTwoPlayer.create(level, "AmsProbe", pos);
        try {
            players(player);
            permissions(player);
            tickets(player);
            locations();
            blocks(player);
            if (Boolean.getBoolean("carpet.test.ams.writes")) writes();
        } finally {
            PhaseTwoPlayer.remove(player);
        }
        Bukkit.getLogger().info("[COUNTER] PASS AMS player loading queues, recipe book, permission gates, block tickets, sign index and block settings");
    }

    // Save and restore private command state without persisting ephemeral tests in the world directory.
    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @SuppressWarnings("unchecked")
    private static <T> T setting(String name) throws ReflectiveOperationException {
        return (T) field(AmsManagementSettings.class, name).get(null);
    }

    private static <K, V> void restore(Map<K, V> map, K key, V old) {
        if (old == null) map.remove(key);
        else map.put(key, old);
    }

    @SuppressWarnings("unchecked")
    private void players(ServerPlayer player) throws Exception {
        var list = test.server.getPlayerList();
        var name = player.getScoreboardName();
        var lookup = name.toLowerCase(Locale.ROOT);
        var names = (Map<String, ServerPlayer>) field(PlayerList.class, "playersByName").get(list);
        var loading = (Map<String, Boolean>) field(AmsPlayerChunkLoading.class, "PLAYER_LOADING").get(null);
        var previous = loading.get(name);
        check(list.getPlayers().isEmpty() && list.getPlayerByName(name) == null, "AMS player name taken");
        // Only these two views are needed by the command and recipe manager.
        names.put(lookup, player);
        list.getPlayers().add(player);
        try {
            rules.set("commandPlayerChunkLoadController", "true");
            rules.set("creativePlayersLoadChunks", true);
            loading.remove(name);
            check(AmsPlayerChunkLoading.loadsChunks(player), "player loading is off by default");
            check(test.command("playerChunkLoading false") == 0 && AmsPlayerChunkLoading.loadsChunks(player), "console changed player loading");
            playerLoader(player);
            recipes(player);
        } finally {
            list.getPlayers().remove(player);
            names.remove(lookup, player);
            restore(loading, name, previous);
        }
    }

    private void playerLoader(ServerPlayer player) throws Exception {
        var manager = level.moonrise$getPlayerChunkLoader();
        var wasReal = player.moonrise$isRealPlayer();
        boolean attached = player.moonrise$getChunkLoader() == null;
        var source = player.createCommandSourceStack();
        var dispatcher = test.server.getCommands().getDispatcher();
        try {
            if (attached) {
                player.moonrise$setRealPlayer(true);
                manager.addPlayer(player);
            }
            // Rebuild the real queue without ticking it or generating terrain.
            var loader = player.moonrise$getChunkLoader();
            var update = loader.getClass().getDeclaredMethod("update");
            update.setAccessible(true);
            var queue = (LongHeapPriorityQueue) field(loader.getClass(), "loadQueue").get(loader);
            update.invoke(loader);
            check(!queue.isEmpty(), "player load queue missing");
            check(dispatcher.execute("playerChunkLoading false", source) == 1 && !AmsPlayerChunkLoading.loadsChunks(player), "per-player toggle");
            update.invoke(loader);
            check(queue.isEmpty(), "loading queue remains after disable");
            rules.set("commandPlayerChunkLoadController", "false");
            update.invoke(loader);
            check(!queue.isEmpty() && AmsPlayerChunkLoading.loadsChunks(player), "disabled rule still applied personal toggle");
            rules.set("commandPlayerChunkLoadController", "true");
            check(!AmsPlayerChunkLoading.loadsChunks(player), "personal toggle lost");
            check(dispatcher.execute("playerChunkLoading true", source) == 1, "enable player loading");
            player.setGameMode(GameType.CREATIVE);
            rules.set("creativePlayersLoadChunks", false);
            update.invoke(loader);
            check(queue.isEmpty() && !AmsPlayerChunkLoading.loadsChunks(player), "creative override ignored");
            player.setGameMode(GameType.SURVIVAL);
            update.invoke(loader);
            check(!queue.isEmpty() && AmsPlayerChunkLoading.loadsChunks(player), "survival queue not restored");
        } finally {
            if (attached) {
                if (player.moonrise$getChunkLoader() != null) manager.removePlayer(player);
                player.moonrise$setRealPlayer(wasReal);
            }
        }
    }

    private void recipes(ServerPlayer player) throws Exception {
        var key = ResourceKey.<Recipe<?>>create(Registries.RECIPE, Identifier.fromNamespaceAndPath("carpetamsaddition", "bone_block"));
        var manager = test.server.getRecipeManager();
        boolean previous = GeneralCompatConfig.betterCraftableBoneBlock;
        check(!previous && manager.byKey(key).isEmpty(), "bone recipe should be clear after the recipe fixture");
        try {
            for (boolean active : List.of(true, false, true, false)) {
                rules.set("betterCraftableBoneBlock", active);
                AmsRecipeLifecycle.tick(test.server);
                check(manager.byKey(key).isPresent() == active && player.getRecipeBook().contains(key) == active,
                    "online recipe discovery or removal " + active);
            }
        } finally {
            rules.set("betterCraftableBoneBlock", previous);
            AmsRecipeLifecycle.tick(test.server);
        }
    }

    private void permissions(ServerPlayer player) throws Exception {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var give = dispatcher.register(Commands.literal("give").requires(source -> true));
        var alias = dispatcher.register(Commands.literal("minecraft:give").requires(source -> false));
        var carpet = dispatcher.register(Commands.literal("carpet:give").requires(source -> false));
        var console = test.server.createCommandSourceStack();
        var admin = console.withEntity(player);
        Map<String, Integer> levels = setting("PERMISSIONS");
        var old = levels.put("give", 0);
        try {
            rules.set("opPlayerNoCheat", false);
            rules.set("preventAdministratorCheat", false);
            rules.set("commandCustomCommandPermissionLevel", "true");
            AmsAdministratorProtection.apply(dispatcher);
            AmsCommandPermissionLevels.apply(dispatcher);
            AmsCommandPermissionLevels.apply(dispatcher);
            check(alias.canUse(admin) && carpet.canUse(admin) && give.canUse(admin), "explicit level zero or alias");
            levels.put("give", 4);
            check(alias.canUse(console) && !alias.canUse(player.createCommandSourceStack()), "custom permission level");
            levels.put("give", 0);
            for (String gate : List.of("preventAdministratorCheat", "opPlayerNoCheat")) {
                rules.set(gate, true);
                check(!give.canUse(admin) && !alias.canUse(admin) && !carpet.canUse(admin) && give.canUse(console), gate + " overridden");
                rules.set(gate, false);
            }
            rules.set("commandCustomCommandPermissionLevel", "false");
            check(!alias.canUse(console) && give.canUse(admin), "command requirement lost");
            rules.set("preventAdministratorCheat", true);
            check(!give.canUse(admin) && give.canUse(console), "administrator guard without custom levels");
        } finally {
            restore(levels, "give", old);
            rules.set("preventAdministratorCheat", false);
        }
    }

    private List<Ticket> ticketsAt(ChunkPos center) {
        return level.moonrise$getChunkTaskScheduler().chunkHolderManager.getTicketsAt(center.x(), center.z()).stream()
            .filter(t -> List.of(TicketType.AMS_NOTE_BLOCK_LOADER, TicketType.AMS_BELL_BLOCK_LOADER, TicketType.AMS_PISTON_BLOCK_LOADER,
                TicketType.AMS_CUSTOM_BELL_LOADER, TicketType.AMS_CUSTOM_NOTE_LOADER, TicketType.AMS_CUSTOM_PISTON_LOADER).contains(t.getType())).toList();
    }

    private void clearTickets(ChunkPos center) {
        for (var ticket : ticketsAt(center)) {
            level.getChunkSource().removeTicketWithRadius(ticket.getType(), center, ChunkLevel.FULL_CHUNK_LEVEL - ticket.getTicketLevel());
        }
    }

    private void expectTicket(ChunkPos center, TicketType<?> type, int radius, long ticks) {
        var tickets = ticketsAt(center);
        check(tickets.size() == 1 && tickets.getFirst().getType() == type
            && tickets.getFirst().getTicketLevel() == ChunkLevel.FULL_CHUNK_LEVEL - radius
            && tickets.getFirst().moonrise$getRemoveDelay() == ticks && type.timeout() == ticks
            && type.doesLoad() && type.doesSimulate() && type.shouldKeepDimensionActive(), "unexpected AMS ticket " + tickets);
        clearTickets(center);
    }

    private void tickets(ServerPlayer player) throws Exception {
        var origin = ChunkPos.containing(pos);
        var edge = new BlockPos(15, pos.getY(), pos.getZ());
        var east = ChunkPos.containing(edge.east());
        check(ticketsAt(origin).isEmpty() && ticketsAt(east).isEmpty(), "existing AMS tickets");
        var empty = field(ServerLevel.class, "emptyTime");
        int previous = empty.getInt(level);
        try {
            for (String rule : List.of("commandBellChunkloader", "commandNoteblockChunkloader", "commandPistonChunkloader")) {
                rules.set(rule, "false");
            }
            rules.set("blockChunkLoaderRangeController", 2);
            rules.set("blockChunkLoaderTimeController", 79);
            rules.set("blockChunkLoaderKeepWorldTickUpdate", false);
            rules.set("bellBlockChunkLoader", true);
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
            level.setBlock(pos, Blocks.BELL.defaultBlockState(), FLAGS);
            empty.setInt(level, 124);
            check(((BellBlock) Blocks.BELL).attemptToRing(null, level, pos, Direction.NORTH), "bell did not ring");
            check(empty.getInt(level) == 124, "loader reset idle world unconditionally");
            expectTicket(origin, TicketType.AMS_BELL_BLOCK_LOADER, 2, 79);

            rules.set("blockChunkLoaderKeepWorldTickUpdate", true);
            rules.set("noteBlockChunkLoader", "bone_block");
            level.setBlock(pos, Blocks.NOTE_BLOCK.defaultBlockState(), FLAGS);
            AmsBlockChunkLoaders.note(level, pos);
            check(ticketsAt(origin).isEmpty(), "note without bone");
            level.setBlock(pos.above(), Blocks.BONE_BLOCK.defaultBlockState(), FLAGS);
            level.getBlockState(pos).attack(level, pos, player);
            check(empty.getInt(level) == 0, "keep world tick");
            expectTicket(origin, TicketType.AMS_NOTE_BLOCK_LOADER, 2, 79);
            rules.set("pistonBlockChunkLoader", "bone_block");
            var piston = Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST);
            level.setBlock(pos, piston, FLAGS);
            piston.triggerEvent(level, pos, 0, Direction.EAST.get3DDataValue());
            expectTicket(origin, TicketType.AMS_PISTON_BLOCK_LOADER, 2, 79);
            rules.set("pistonBlockChunkLoader", "bedrock");
            AmsBlockChunkLoaders.piston(level, pos, piston);
            check(ticketsAt(origin).isEmpty(), "bone block used in bedrock mode");

            // The hook uses a separate origin for its condition and ticket. Check across a chunk boundary.
            check(level.isEmptyBlock(edge.below()), "piston edge occupied");
            try {
                level.setBlock(edge.below(), Blocks.BEDROCK.defaultBlockState(), FLAGS);
                AmsBlockChunkLoaders.piston(level, edge, piston);
                check(ticketsAt(origin).isEmpty(), "piston used source chunk");
                expectTicket(east, TicketType.AMS_PISTON_BLOCK_LOADER, 2, 79);
            } finally {
                level.setBlock(edge.below(), Blocks.AIR.defaultBlockState(), FLAGS);
            }
            customTickets(origin);
            tiles();
        } finally {
            clearTickets(origin);
            clearTickets(east);
            for (var at : List.of(pos.above(), pos, pos.below())) level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
            empty.setInt(level, previous);
        }
    }

    private void customTickets(ChunkPos origin) throws Exception {
        // Temporarily publish an isolated in-memory profile, leaving the persisted command profile alone.
        var field = field(AmsBlockLoaderConfig.class, "configs");
        var old = (Map<?, ?>) field.get(null);
        var bell = old.keySet().stream().filter(k -> k.toString().equals("BELL")).findFirst().orElseThrow();
        Map<Object, Object> profile = new HashMap<>(old);
        String config = """
            {"enabled": true, "time": 47, "range": "1x1", "groups": {"test": {
             "enabled": true, "any": false,
             "conditions": [{"dy": 1, "block": "minecraft:bone_block[axis=y]"},
                            {"dy": -1, "block": "minecraft:air", "inverted": true}]}}}
            """;
        var gson = new Gson();
        try {
            rules.set("commandBellChunkloader", "true");
            profile.put(bell, gson.fromJson("{}", old.get(bell).getClass()));
            field.set(null, Map.copyOf(profile));
            check(test.command("blockChunkloader bell show") == 1 && test.command("blockChunkloader piston show") == 0,
                "per-loader command permissions");
            AmsBlockChunkLoaders.bell(level, pos);
            check(ticketsAt(origin).isEmpty(), "disabled custom loader fell back to legacy");
            profile.put(bell, gson.fromJson(config, old.get(bell).getClass()));
            field.set(null, Map.copyOf(profile));
            AmsBlockChunkLoaders.bell(level, pos);
            expectTicket(origin, TicketType.AMS_CUSTOM_BELL_LOADER, 2, 47);
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), FLAGS);
            AmsBlockChunkLoaders.bell(level, pos);
            check(ticketsAt(origin).isEmpty(), "custom loader ignored a failed AND condition");
            profile.put(bell, gson.fromJson(config.replace("\"any\": false", "\"any\": true"), old.get(bell).getClass()));
            field.set(null, Map.copyOf(profile));
            AmsBlockChunkLoaders.bell(level, pos);
            expectTicket(origin, TicketType.AMS_CUSTOM_BELL_LOADER, 2, 47);
        } finally {
            field.set(null, old);
            rules.set("commandBellChunkloader", "false");
        }
    }

    private static void tiles() throws Exception {
        // Cover the maximum supported radius mathematically, never actually load a 601 x 601 square.
        int limit = 62 - (ChunkLevel.MAX_LEVEL - ChunkLevel.FULL_CHUNK_LEVEL + 1);
        var method = AmsBlockChunkLoaders.class.getDeclaredMethod("tileOffsets", int.class, int.class);
        method.setAccessible(true);
        for (int radius : List.of(1, limit, limit + 1, 300)) {
            int nativeRadius = Math.min(limit, radius);
            int[] offsets = (int[]) method.invoke(null, radius, nativeRadius);
            check(offsets[0] - nativeRadius == -radius && offsets[offsets.length - 1] + nativeRadius == radius, "tile bounds");
            for (int i = 1; i < offsets.length; i++) {
                int gap = offsets[i] - offsets[i - 1];
                check(gap > 0 && gap <= 2 * (nativeRadius - 2) + 1, "entity-ticking gap between tiles");
            }
        }
    }

    private void locations() throws Exception {
        // Sign edits normally trigger a delayed save. Substitute a detached index marked as already saving.
        var active = field(AmsLocationTags.class, "active");
        Object previous = active.get(null);
        var constructor = active.getType().getDeclaredConstructor(MinecraftServer.class);
        constructor.setAccessible(true);
        Object scratch = constructor.newInstance(test.server);
        field(active.getType(), "saving").setBoolean(scratch, true);
        active.set(null, scratch);
        try {
            rules.set("commandLocationTag", "true");
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
            level.setBlock(pos, Blocks.OAK_SIGN.defaultBlockState(), FLAGS);
            var sign = (SignBlockEntity) level.getBlockEntity(pos);
            var text = SignText.EMPTY.asMutable().setLine(0, Component.literal(" amsloc "))
                .setLine(1, Component.literal("North ")).setLine(2, Component.literal(" Dock")).setLine(3, Component.literal("7")).asImmutable();
            sign.setText(text, SignTextSlot.BACK);
            check(test.command("amsloc list") == 0, "indexed back of sign");
            sign.setText(text, SignTextSlot.FRONT);
            check(test.command("amsloc list dimension minecraft:overworld") == 1 && test.output().contains("NorthDock7"), "missing tag " + test.output());
            sign.setText(text.asMutable().setLine(1, Component.literal("South")).asImmutable(), SignTextSlot.FRONT);
            check(test.command("amsloc info 1") == 1 && test.output().contains("SouthDock7"), "renaming changed sign ID");
            check(test.command("amsloc list dimension minecraft:the_nether") == 0, "tag leaked across dimensions");
            sign.setText(SignText.EMPTY, SignTextSlot.FRONT);
            check(test.command("amsloc list") == 0, "cleared sign still indexed");
            rules.set("commandLocationTag", "false");
            sign.setText(text, SignTextSlot.FRONT);
            rules.set("commandLocationTag", "true");
            check(test.command("amsloc list") == 0, "index updated while disabled");
            AmsLocationTags.scan(level, level.getChunkAt(pos));
            check(test.command("amsloc info 2") == 1 && test.output().contains("NorthDock7"), "loaded sign not indexed");
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            check(test.command("amsloc list") == 0, "broken sign remained indexed");
        } finally {
            try {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), FLAGS);
            } finally {
                active.set(null, previous);
            }
        }
    }

    private void blocks(ServerPlayer player) throws Exception {
        for (String rule : List.of("commandCustomBlockBlastResistance", "commandCustomBlockHardness", "commandCustomMovableBlock",
            "commandCustomAntiFireItems", "commandAnvilInteractionDisabled", "commandSetPlayerPose")) rules.set(rule, "true");
        rules.set("blowUpEverything", false);
        rules.set("enhancedWorldEater", -1);
        Map<BlockState, Float> resistance = setting("RESISTANCE");
        Map<BlockState, Float> hardness = setting("HARDNESS");
        var log = Blocks.OAK_LOG.defaultBlockState();
        var rotated = log.setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        var water = Blocks.WATER.defaultBlockState();
        var oldResistance = resistance.put(log, 44.25F);
        var oldWater = resistance.put(water, 22.5F);
        var oldHardness = hardness.put(log, 1.25F);
        try {
            check(rotated.getDestroySpeed(level, pos) == 1.25F && Blocks.OAK_LOG.getExplosionResistance() == 44.25F,
                "non-default log hardness or resistance");
            check(Fluids.WATER.defaultFluidState().getExplosionResistance() == 22.5F, "fluid resistance override");
            check(test.command("customBlockBlastResistance list") == 1 && test.output().contains("44.25"), "blast list " + test.output());
            check(test.command("customBlockHardness getDefaultHardness minecraft:oak_log[axis=x]") == 1, "default hardness command");
            rules.set("enhancedWorldEater", 6);
            check(Blocks.OBSIDIAN.getExplosionResistance() == 6.0F && Blocks.OAK_LOG.getExplosionResistance() != 44.25F,
                "world eater precedence");
            rules.set("blowUpEverything", true);
            check(Blocks.OAK_LOG.getExplosionResistance() == 0 && Blocks.OBSIDIAN.getExplosionResistance() == 0, "zero resistance precedence");
            rules.set("blowUpEverything", false);
            rules.set("enhancedWorldEater", -1);
            rules.set("commandCustomBlockBlastResistance", "false");
            rules.set("commandCustomBlockHardness", "false");
            check(rotated.getDestroySpeed(level, pos) != 1.25F && Blocks.OAK_LOG.getExplosionResistance() != 44.25F
                && test.command("customBlockBlastResistance list") == 0, "disabled settings still active");
        } finally {
            restore(resistance, log, oldResistance);
            restore(resistance, water, oldWater);
            restore(hardness, log, oldHardness);
        }
        interactions(player);
    }

    private void interactions(ServerPlayer player) throws Exception {
        Map<UUID, String> poses = setting("POSES");
        Set<String> movable = setting("MOVABLE");
        Set<String> fire = setting("ANTI_FIRE");
        var anvil = field(AmsManagementSettings.class, "anvilDisabled");
        boolean oldAnvil = anvil.getBoolean(null);
        boolean added = movable.add("minecraft:obsidian");
        boolean protectedItem = fire.add("minecraft:paper");
        var previous = poses.put(player.getUUID(), "swimming");
        try {
            var item = new ItemEntity(level, 8, 245, 8, new ItemStack(Items.PAPER));
            check(item.fireImmune() && player.getPose() == Pose.SWIMMING, "custom fire immunity or pose");
            rules.set("commandSetPlayerPose", "false");
            rules.set("commandCustomAntiFireItems", "false");
            check(!item.fireImmune() && player.getPose() != Pose.SWIMMING, "disabled fire or pose override");
            var solid = Blocks.OBSIDIAN.defaultBlockState();
            check(PistonBaseBlock.isPushable(solid, level, pos, Direction.EAST, false, Direction.EAST), "custom movable block ignored");
            rules.set("commandCustomMovableBlock", "false");
            check(!PistonBaseBlock.isPushable(solid, level, pos, Direction.EAST, false, Direction.EAST), "movable setting leaked");
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            check(test.command("anvilInteractionDisabled true") == 1
                && Blocks.ANVIL.defaultBlockState().useWithoutItem(level, player, hit) == InteractionResult.FAIL, "anvil gate");
            check(test.command("anvilInteractionDisabled false") == 1 && !AmsManagementSettings.anvilDisabled(), "anvil gate removal");
        } finally {
            restore(poses, player.getUUID(), previous);
            if (added) movable.remove("minecraft:obsidian");
            if (protectedItem) fire.remove("minecraft:paper");
            anvil.setBoolean(null, oldAnvil);
        }
    }

    /** Extra opt-in on a disposable world only. Refuse to touch existing files or preloaded values. */
    private void writes() throws Exception {
        var root = test.server.getWorldPath(LevelResource.ROOT).resolve("carpetamsaddition");
        ExecutorService io = setting("IO");
        for (boolean hardness : List.of(true, false)) {
            String command = hardness ? "customBlockHardness" : "customBlockBlastResistance";
            var file = root.resolve(hardness ? "custom_block_hardness.json" : "custom_block_blast_resistance.json");
            Map<BlockState, Float> values = setting(hardness ? "HARDNESS" : "RESISTANCE");
            check(values.isEmpty() && Files.notExists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS), "refusing to overwrite " + file);
            rules.set(hardness ? "commandCustomBlockHardness" : "commandCustomBlockBlastResistance", "true");
            Files.createDirectories(root);
            Files.createFile(file);
            try {
                check(test.command(command + " set minecraft:oak_log[axis=x] 7.5") == 1, command + " set");
                check(values.equals(Map.of(Blocks.OAK_LOG.defaultBlockState(), 7.5F)), command + " stored nondefault key");
                io.submit(() -> {}).get(5, TimeUnit.SECONDS);
                var data = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                check(data.size() == 1 && data.get("minecraft:oak_log").getAsFloat() == 7.5F, "disk key differs from live state");
                check(test.command(command + " remove minecraft:oak_log[axis=z]") == 1 && values.isEmpty(), command + " remove");
                io.submit(() -> {}).get(5, TimeUnit.SECONDS);
                check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().size() == 0, "stale stored override");
            } finally {
                io.submit(() -> {}).get(5, TimeUnit.SECONDS);
                values.keySet().removeIf(state -> state.is(Blocks.OAK_LOG));
                Files.deleteIfExists(file);
            }
        }
        Bukkit.getLogger().info("[COUNTER] PASS AMS disposable command writes for rotated log hardness and resistance");
    }
}
