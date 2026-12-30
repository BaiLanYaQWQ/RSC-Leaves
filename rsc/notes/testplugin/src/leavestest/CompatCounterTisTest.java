package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.configuration.GlobalConfiguration;
import io.papermc.paper.event.block.BlockBreakBlockEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.block.entity.SculkSensorBlockEntity;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultServerData;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.vibrations.VibrationInfo;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockReceiveGameEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.util.UpdateSuppressionException;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterTisTest implements Listener {
    private final ServerLevel level;
    private final PhaseOneTest rules;
    private final BlockPos pos;
    private boolean veto, replace, powerDuringBreak, broke, interrupt;
    private BlockPos tntSource;
    private boolean cancelVibration;
    private int vibrations;
    private BlockPos sensorAt;
    private boolean cancelGameEvent, shortRadius;

    CompatCounterTisTest(CompatCounterTest test) {
        level = test.level;
        rules = test.rules;
        pos = test.pos;
    }

    @EventHandler public void veto(BlockRedstoneEvent event) {
        if (veto) event.setNewCurrent(event.getOldCurrent());
    }

    @EventHandler public void piston(BlockPistonExtendEvent event) {
        if (replace) put(pos.east(), Blocks.GLASS);
    }

    @EventHandler public void duringBreak(BlockBreakBlockEvent event) {
        if (!powerDuringBreak || !event.getSource().equals(org.bukkit.craftbukkit.block.CraftBlock.at(level, pos))) return;
        broke = true;
        event.getDrops().clear();
        var source = tntSource;
        put(source.above(), Blocks.REDSTONE_BLOCK);
        level.neighborChanged(source, Blocks.REDSTONE_BLOCK, null);
        put(source.above(), Blocks.AIR);
        if (interrupt) put(pos.east(2), Blocks.GLASS);
    }

    void run(ServerPlayer player) throws Exception {
        var modify = LeavesConfig.modify;
        var unsafe = GlobalConfiguration.get().unsupportedSettings;
        boolean oldVault = modify.disableVaultBlacklist;
        boolean oldTriangle = modify.flattenTriangularDistribution;
        boolean oldDuping = unsafe.allowPistonDuplication;
        for (var at : positions()) check(level.isEmptyBlock(at), "TIS occupied " + at);
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 3.5, 180, 32);
            parsing();
            vault(player);
            distributions();
            commands();
            pistons();
            vibrations();
            sensorRange();
            fluids(player);
            explosions(player);
        } finally {
            HandlerList.unregisterAll(this);
            unsafe.allowPistonDuplication = oldDuping;
            modify.flattenTriangularDistribution = oldTriangle;
            modify.disableVaultBlacklist = oldVault;
            clear();
            for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2))) item.discard();
        }
        Bukkit.getLogger().info("[COUNTER] PASS block parser, vault history, random distributions, instant command veto, piston TNT and cargo, sculk suppression, cauldrons, fluids, structures and explosion tools");
    }

    private List<BlockPos> positions() {
        return List.of(pos.east().above(), pos.east().north().above(), pos.east(2).north(), pos.east(2).south(),
            pos.east().north(), pos.east().south(), pos.east(2), pos.east(), pos.above(), pos, pos.below());
    }
    private void put(BlockPos at, Block block) { level.setBlock(at, block.defaultBlockState(), FLAGS); }
    private void clear() { for (var p : positions()) put(p, Blocks.AIR); }

    private void parsing() throws Exception {
        var blocks = level.registryAccess().lookupOrThrow(Registries.BLOCK);
        String unknown = "oak_log[missing=value,axis=z]";
        String invalid = "oak_log[axis=invalid]";
        for (boolean soft : List.of(false, true)) {
            rules.set("failSoftBlockStateParsing", soft);
            for (String text : List.of(unknown, invalid, "oak_log[axis=x,axis=z]", "oak_log[axis]")) {
                boolean shouldParse = soft && (text.equals(unknown) || text.equals(invalid));
                try {
                    var result = BlockStateParser.parseForBlock(blocks, text, false);
                    check(shouldParse && result.blockState().getValue(BlockStateProperties.AXIS) ==
                        (text.equals(unknown) ? Direction.Axis.Z : Direction.Axis.Y), "parser " + text);
                } catch (CommandSyntaxException syntax) {
                    check(!shouldParse, "soft parser rejected " + text);
                }
            }
        }
        rules.set("failSoftBlockStateParsing", false);
    }

    private void vault(ServerPlayer player) throws Exception {
        var vault = new VaultServerData();
        var known = VaultServerData.class.getDeclaredMethod("hasRewardedPlayer", Player.class);
        known.setAccessible(true);
        LeavesConfig.modify.disableVaultBlacklist = false;
        rules.set("vaultBlacklistDisabled", false);
        check(vault.addToRewardedPlayers(player.getUUID()) && (boolean) known.invoke(vault, player), "vault baseline");
        rules.set("vaultBlacklistDisabled", true);
        check(!(boolean) known.invoke(vault, player) && !vault.addToRewardedPlayers(UUID.randomUUID()), "TIS vault");
        rules.set("vaultBlacklistDisabled", false);
        check((boolean) known.invoke(vault, player), "saved vault history");
        LeavesConfig.modify.disableVaultBlacklist = true;
        check(!(boolean) known.invoke(vault, player), "Leaves vault");
    }

    private void distributions() throws Exception {
        var choose = TreeGrower.class.getDeclaredMethod("getConfiguredFeature", RandomSource.class, boolean.class);
        choose.setAccessible(true);
        for (boolean fancy : List.of(false, true)) {
            rules.set("oakBalloonPercent", fancy ? 100 : 0);
            check(choose.invoke(TreeGrower.OAK, RandomSource.create(123), false) == (fancy ? TreeFeatures.FANCY_OAK : TreeFeatures.OAK)
                && choose.invoke(TreeGrower.OAK, RandomSource.create(123), true) == (fancy ? TreeFeatures.FANCY_OAK_BEES_005 : TreeFeatures.OAK_BEES_005), "oak endpoints");
        }
        rules.set("oakBalloonPercent", -1);
        for (int mode = 0; mode <= 2; mode++) {
            LeavesConfig.modify.flattenTriangularDistribution = mode == 2;
            rules.set("flattenTriangularDistribution", mode == 1);
            RandomSource a = RandomSource.create(417), b = RandomSource.create(417);
            float f1 = b.nextFloat(), f2 = b.nextFloat();
            double d1 = b.nextDouble(), d2 = b.nextDouble();
            check(a.triangle(0F, 1F) == (mode == 0 ? f1 - f2 : -1 + 2 * f2)
                && a.triangle(0D, 1D) == (mode == 0 ? d1 - d2 : -1 + 2 * d2)
                && a.nextInt() == b.nextInt(), "triangle draw count and values " + mode);
        }
    }

    private void commands() throws Exception {
        rules.set("instantCommandBlock", true);
        put(pos.below(), Blocks.REDSTONE_ORE);
        put(pos, Blocks.COMMAND_BLOCK);
        var command = ((CommandBlockEntity) level.getBlockEntity(pos)).getCommandBlock();
        command.setCommand("Searge");
        veto = true;
        level.setBlock(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        check(command.getSuccessCount() == 0, "redstone veto");
        veto = false;
        for (int i = 0; i < 2; i++) {
            command.setSuccessCount(0);
            level.setBlock(pos.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
            check(command.getSuccessCount() == 1, "immediate impulse " + i);
        }
        rules.set("instantCommandBlock", false);
        clear();
    }

    private void pistons() throws Exception {
        var move = PistonBaseBlock.class.getDeclaredMethod("moveBlocks", Level.class, BlockPos.class, Direction.class, boolean.class);
        move.setAccessible(true);
        GlobalConfiguration.get().unsupportedSettings.allowPistonDuplication = true;
        for (boolean enabled : List.of(false, true)) {
            rules.set("moveableReinforcedDeepslate", enabled);
            check(PistonBaseBlock.isPushable(Blocks.REINFORCED_DEEPSLATE.defaultBlockState(), level, pos, Direction.EAST,
                false, Direction.EAST) == enabled, "reinforced deepslate");
            check(!PistonBaseBlock.isPushable(Blocks.BEDROCK.defaultBlockState(), level, pos, Direction.EAST, false, Direction.EAST),
                "protected bedrock");
            rules.set("tntDupingFix", enabled);
            level.setBlock(pos, Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST), FLAGS);
            put(pos.east(), Blocks.STONE);
            replace = true;
            check((boolean) move.invoke(Blocks.PISTON, level, pos, Direction.EAST, true), "piston extension");
            replace = false;
            var moved = (PistonMovingBlockEntity) level.getBlockEntity(pos.east(2));
            check(moved.getMovedState().is(enabled ? Blocks.GLASS : Blocks.STONE), "piston stale snapshot " + enabled);
            clear();
        }
        rules.set("moveableReinforcedDeepslate", false);
        var game = level.getGameRules();
        boolean explodes = game.get(GameRules.TNT_EXPLODES);
        var area = new AABB(pos.east()).inflate(2);
        check(level.getEntitiesOfClass(PrimedTnt.class, area).isEmpty(), "TNT fixture occupied");
        try {
            game.set(GameRules.TNT_EXPLODES, true, null);
            rules.set("tntIgnoreRedstoneSignal", false);
            tntMove(move, false, false, false, area);
            tntMove(move, true, false, false, area);
            tntMove(move, true, true, false, area);
            tntMove(move, true, true, true, area);
        } finally {
            powerDuringBreak = false;
            level.getEntitiesOfClass(PrimedTnt.class, area).forEach(PrimedTnt::discard);
            game.set(GameRules.TNT_EXPLODES, explodes, null);
            rules.set("movableBlockEntities", false);
            rules.set("tntDupingFix", false);
        }
    }

    private void tntMove(java.lang.reflect.Method move, boolean fix, boolean cargo, boolean abort, AABB area) throws Exception {
        rules.set("movableBlockEntities", cargo);
        rules.set("tntDupingFix", fix);
        level.setBlock(pos, Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST), FLAGS);
        tntSource = cargo ? pos.east().north() : pos.east();
        var origin = pos.east().south();
        if (cargo) {
            put(pos.east(), Blocks.SLIME_BLOCK);
            put(origin, Blocks.BARREL);
            var barrel = (net.minecraft.world.Container) level.getBlockEntity(origin);
            barrel.setItem(0, new ItemStack(Items.DIAMOND, 7));
        }
        put(tntSource, Blocks.TNT);
        put(pos.east(2), Blocks.COBWEB);
        powerDuringBreak = true;
        interrupt = abort;
        broke = false;
        boolean extended = (boolean) move.invoke(Blocks.PISTON, level, pos, Direction.EAST, true);
        powerDuringBreak = false;
        var primed = level.getEntitiesOfClass(PrimedTnt.class, area);
        check(broke && extended != abort && primed.size() == (fix ? 0 : 1),
            "TNT during piston break cargo=" + cargo + " fix=" + fix + " abort=" + abort + " primed=" + primed.size());
        if (abort) {
            check(level.getBlockState(pos.east()).is(Blocks.SLIME_BLOCK) && level.getBlockState(tntSource).is(Blocks.TNT)
                && level.getBlockState(pos.east(2)).is(Blocks.GLASS), "ordinary sources restored and plugin replacement retained");
        } else {
            var moved = (PistonMovingBlockEntity) level.getBlockEntity(tntSource.east());
            check(moved != null && moved.getMovedState().is(Blocks.TNT), "moving TNT " + (moved == null ? "missing" : moved.getMovedState()));
        }
        if (cargo) {
            var target = abort ? origin : origin.east();
            if (!abort) ((PistonMovingBlockEntity) level.getBlockEntity(target)).finalTick();
            var payload = (net.minecraft.world.Container) level.getBlockEntity(target);
            check(payload.getItem(0).is(Items.DIAMOND) && payload.getItem(0).getCount() == 7, "piston cargo with TNT abort=" + abort);
            payload.clearContent();
        }
        primed.forEach(PrimedTnt::discard);
        clear();
    }

    @EventHandler public void vibration(BlockReceiveGameEvent event) {
        if (sensorAt != null && event.getBlock().equals(org.bukkit.craftbukkit.block.CraftBlock.at(level, sensorAt))) {
            vibrations++;
            if (cancelVibration) event.setCancelled(true);
        }
    }

    private void vibrations() throws Exception {
        sensorAt = pos;
        var origin = pos.east();
        var context = GameEvent.Context.of(Blocks.STONE.defaultBlockState());
        try {
            rules.set("amsUpdateSuppressionCrashFix", "silence");
            rules.set("soundSuppressionSimulator", true);
            put(pos.below(), Blocks.LAPIS_ORE);
            put(pos, Blocks.SCULK_SENSOR);
            var sensor = (SculkSensorBlockEntity) level.getBlockEntity(pos);
            var data = sensor.getVibrationData();
            var selector = data.getSelectionStrategy();
            selector.startOver();
            vibrations = 0;
            cancelVibration = true;
            level.gameEvent(GameEvent.STEP, origin, context);
            check(vibrations == 1 && selector.chosenCandidate(level.getGameTime() + 1).isEmpty(), "plugin vibration veto");
            cancelVibration = false;
            try {
                level.gameEvent(GameEvent.STEP, origin, context);
                throw new AssertionError("lapis sensor failed to suppress vibration dispatch");
            } catch (UpdateSuppressionException simulated) {
                check(simulated.getCause() instanceof IllegalArgumentException && simulated.getCause().getMessage().contains("SoundSuppressionSimulator"),
                    "simulated sound suppression cause");
            }
            check(vibrations == 2 && selector.chosenCandidate(level.getGameTime() + 1).isEmpty(), "suppressed vibration queued");

            // A pulse can already be in flight when the rule or supporting block changes.
            data.setCurrentVibration(new VibrationInfo(GameEvent.STEP, 1.0F, Vec3.atCenterOf(origin), null));
            sensor.getVibrationUser().onReceiveVibration(level, origin, GameEvent.STEP, null, null, 1.0F);
            check(data.getCurrentVibration() == null && sensor.getLastVibrationFrequency() == 0, "suppression wedged the receiver");
            put(pos.below(), Blocks.STONE);
            level.gameEvent(GameEvent.STEP, origin, context);
            check(selector.chosenCandidate(level.getGameTime() + 1).isPresent(), "stone sensor blocked");
            selector.startOver();
            put(pos.below(), Blocks.LAPIS_ORE);
            rules.set("soundSuppressionSimulator", false);
            level.gameEvent(GameEvent.STEP, origin, context);
            check(selector.chosenCandidate(level.getGameTime() + 1).isPresent(), "sensor failed to recover");
            selector.startOver();
        } finally {
            cancelVibration = false;
            rules.set("soundSuppressionSimulator", false);
            rules.set("amsUpdateSuppressionCrashFix", "false");
            clear();
        }
    }

    @EventHandler public void radius(org.bukkit.event.world.GenericGameEvent event) {
        if (cancelGameEvent) event.setCancelled(true);
        if (shortRadius) event.setRadius(1);
    }

    private void pulse(BlockPos source, int expected, boolean queued, String label) {
        var sensor = level.getBlockEntity(sensorAt) instanceof SculkSensorBlockEntity receiver ? receiver : null;
        var selector = sensor == null ? null : sensor.getVibrationData().getSelectionStrategy();
        if (selector != null) selector.startOver();
        vibrations = 0;
        level.gameEvent(GameEvent.STEP, source, GameEvent.Context.of(Blocks.STONE.defaultBlockState()));
        boolean selected = selector != null && selector.chosenCandidate(level.getGameTime() + 1).isPresent();
        check(vibrations == expected && queued == selected, label + " receives=" + vibrations + " queued=" + selected);
        if (selector != null) selector.startOver();
    }

    private void sensorRange() throws Exception {
        sensorAt = pos.east(32);
        level.getChunkAt(sensorAt);
        var middle = pos.east(16);
        check(level.isEmptyBlock(sensorAt) && level.isEmptyBlock(sensorAt.below()) && level.isEmptyBlock(middle),
            "occupied sensor range fixture");
        try {
            rules.set("sculkSensorRange", 8);
            put(sensorAt.below(), Blocks.STONE);
            put(sensorAt, Blocks.SCULK_SENSOR);
            pulse(pos, 0, false, "native event box");
            rules.set("sculkSensorRange", 32);
            pulse(pos, 1, true, "STEP exactly 32 blocks across two chunks");
            pulse(pos.west(), 0, false, "STEP beyond configured radius");
            put(middle, Blocks.WOOL.pick(net.minecraft.world.item.DyeColor.WHITE));
            pulse(pos, 1, false, "wool blocks the long vibration");
            put(middle, Blocks.AIR);
            pulse(sensorAt.west(), 1, true, "native range must deliver once");
            cancelGameEvent = true;
            pulse(pos, 0, false, "GenericGameEvent cancellation");
            cancelGameEvent = false;
            shortRadius = true;
            pulse(pos, 0, false, "Bukkit event radius override");
            shortRadius = false;
            cancelVibration = true;
            pulse(pos, 1, false, "BlockReceiveGameEvent cancellation at range");
            cancelVibration = false;
            rules.set("sculkSensorRange", 8);
            pulse(pos, 0, false, "hot reset to native radius");
            var override = (SculkSensorBlockEntity) level.getBlockEntity(sensorAt);
            override.rangeOverride = 12;
            pulse(sensorAt.west(12), 1, true, "Paper listener range retained");
            pulse(sensorAt.west(13), 0, false, "Paper listener range boundary");
            override.rangeOverride = null;
            rules.set("sculkSensorRange", 32);
            put(sensorAt, Blocks.CALIBRATED_SCULK_SENSOR);
            pulse(pos, 0, false, "calibrated sensor keeps native range");
            put(sensorAt, Blocks.SCULK_SENSOR);
            pulse(pos, 1, true, "replacement receiver registered once");
            // The chunk unload path marks its block entities removed without unregistering each listener.
            var sensor = (SculkSensorBlockEntity) level.getBlockEntity(sensorAt);
            sensor.setRemoved();
            pulse(pos, 0, false, "removed chunk receiver");
            put(sensorAt, Blocks.STONE);
            pulse(pos, 0, false, "non-sensor replacement");
            put(sensorAt, Blocks.SCULK_SENSOR);
            pulse(pos, 1, true, "receiver re-registered");

            // Load only the emitting endpoint. Neither dispatch nor the wool ray may bridge a gap.
            var distant = sensorAt.east(1024);
            level.getChunkAt(distant);
            var gap = sensorAt.east(512);
            check(!level.hasChunkAt(gap), "distant sensor fixture needs an unloaded midpoint");
            rules.set("sculkSensorRange", 1024);
            pulse(distant, 1, false, "unloaded section blocks long vibration");
            check(!level.hasChunkAt(gap), "distant vibration loaded an intermediate chunk");
        } finally {
            cancelVibration = cancelGameEvent = shortRadius = false;
            put(middle, Blocks.AIR);
            put(sensorAt, Blocks.AIR);
            put(sensorAt.below(), Blocks.AIR);
            rules.set("sculkSensorRange", 8);
            sensorAt = null;
        }
    }

    private void fluids(ServerPlayer player) throws Exception {
        for (boolean enabled : List.of(false, true)) {
            rules.set("cauldronBlockItemInteractFix", enabled);
            level.setBlock(pos, Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, 3), FLAGS);
            var item = new ItemStack(Items.STONE);
            player.setItemInHand(InteractionHand.MAIN_HAND, item);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false);
            check(item.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction()
                && level.getBlockState(pos.above()).is(Blocks.STONE), "native cauldron placement");
            clear();
        }
        var spread = FlowingFluid.class.getDeclaredMethod("spreadTo", LevelAccessor.class, BlockPos.class,
            BlockState.class, Direction.class, FluidState.class);
        spread.setAccessible(true);
        for (boolean enabled : List.of(true, false)) {
            rules.set("fluidDestructionDisabled", enabled);
            put(pos.below(), Blocks.STONE);
            put(pos, Blocks.REDSTONE_WIRE);
            spread.invoke(Fluids.WATER, level, pos, level.getBlockState(pos), Direction.WEST, Fluids.WATER.getSource(false));
            check(level.getBlockState(pos).is(enabled ? Blocks.REDSTONE_WIRE : Blocks.WATER), "fluid protection");
            clear();
        }
        var place = StructureBlockEntity.class.getDeclaredMethod("placeStructure", ServerLevel.class, StructureTemplate.class);
        place.setAccessible(true);
        var template = new StructureTemplate();
        put(pos.east(), Blocks.OAK_SLAB);
        template.fillFromWorld(level, pos.east(), new Vec3i(1, 1, 1), false, List.of());
        put(pos.below(), Blocks.STRUCTURE_BLOCK);
        var structure = (StructureBlockEntity) level.getBlockEntity(pos.below());
        structure.setStructurePos(new BlockPos(0, 1, 0));
        for (boolean enabled : List.of(false, true)) {
            rules.set("structureBlockDoNotPreserveFluid", enabled);
            put(pos, Blocks.WATER);
            place.invoke(structure, level, template);
            check(level.getBlockState(pos).is(Blocks.OAK_SLAB)
                && level.getBlockState(pos).getValue(BlockStateProperties.WATERLOGGED) != enabled, "structure liquid " + enabled);
        }
        rules.set("structureBlockDoNotPreserveFluid", false);
        clear();
    }

    private void explosions(ServerPlayer player) throws Exception {
        var tool = new ItemStack(Items.DIAMOND_PICKAXE);
        tool.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        var explosion = new ServerExplosion(level, player, null, null, Vec3.atCenterOf(pos), 1, false, Explosion.BlockInteraction.DESTROY);
        for (boolean enabled : List.of(false, true)) {
            rules.set("tooledTNT", enabled);
            put(pos, Blocks.GLASS);
            var drops = new ArrayList<ItemStack>();
            level.getBlockState(pos).onExplosionHit(level, pos, explosion, (stack, at) -> drops.add(stack));
            check(drops.stream().anyMatch(item -> item.is(Items.GLASS)) == enabled, "explosion silk touch " + enabled);
        }
        rules.set("tooledTNT", false);
    }
}
