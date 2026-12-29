package leavestest;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockCanBuildEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.LeavesConfig.ModifyConfig.RenewableCoralType;
import org.leavesmc.leaves.carpet.CarpetCompatCommand;
import org.leavesmc.leaves.carpet.CarpetConfigLifecycle;
import org.leavesmc.leaves.carpet.CarpetRuleChanges;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisLifetimeTracker;
import org.leavesmc.leaves.carpet.tis.TisMicroTiming;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterSharedTest implements Listener {
    private final CompatCounterTest test;
    private final ServerLevel level;
    private final BlockPos pos;
    private final PhaseOneTest rules;
    private boolean veto;
    private org.bukkit.entity.ElderGuardian converted;

    CompatCounterSharedTest(CompatCounterTest test) {
        this.test = test;
        level = test.level;
        pos = test.pos;
        rules = test.rules;
    }

    @EventHandler public void build(BlockCanBuildEvent event) {
        if (veto) event.setBuildable(false);
    }

    @EventHandler public void spawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.LIGHTNING
            && event.getEntity() instanceof org.bukkit.entity.ElderGuardian elder) {
            if (veto) event.setCancelled(true);
            else converted = elder;
        }
    }

    void run(ServerPlayer player) throws Exception {
        check(level.isEmptyBlock(pos) && level.isEmptyBlock(pos.below()) && level.captureDrops == null, "shared fixture");
        var modify = LeavesConfig.modify;
        boolean amethyst = modify.movableBuddingAmethyst, flight = modify.creativeNoClip;
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            ownerPermission(player);
            scriptPermission(player);
            observers();
            coral();
            amethyst(player);
            guardian();
            rules.set("blockPlacementIgnoreEntity", false);
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
            hiddenPlayer(player);
            flying(player);
        } finally {
            HandlerList.unregisterAll(this);
            modify.movableBuddingAmethyst = amethyst;
            modify.creativeNoClip = flight;
            level.captureDrops = null;
            player.setGameMode(GameType.SURVIVAL);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), FLAGS);
        }
        Bukkit.getLogger().info("[COUNTER] PASS owner, Scarpet ACE and API guards, shared renewable coral, amethyst piston and silk drops, guardian lifetime, creative flight portal gate, Paper vanish and placement veto");
    }

    private void observers() throws ReflectiveOperationException {
        boolean previous = LeavesConfig.performance.sleepingBlockEntity;
        var cached = HopperBlockEntity.class.getDeclaredField("shouldCheckSleep");
        cached.setAccessible(true);
        try {
            LeavesConfig.performance.sleepingBlockEntity = true;
            level.setBlock(pos, Blocks.HOPPER.defaultBlockState(), FLAGS);
            var hopper = (HopperBlockEntity) level.getBlockEntity(pos);
            for (String name : List.of("shulkerBoxStackable", "stackableShulkerBoxes", "largeBarrel",
                                       "hopperSuctionDisabled", "hopperCounters", "hopperXpCounters",
                                       "hopperCountersUnlimitedSpeed", "hopperNoItemCost")) {
                String old = CarpetRuleRegistry.get(name).value().toString();
                Object saved = CarpetConfigLifecycle.savedValue(name);
                String next = "false".equals(old) ? "true" : "false";
                try {
                    cached.setBoolean(hopper, true);
                    CarpetRuleChanges.changeFromApi(name, next, false);
                    check(!cached.getBoolean(hopper), name + " invalidates hopper caches");
                    cached.setBoolean(hopper, true);
                    CarpetRuleChanges.changeFromApi(name, next, false);
                    check(cached.getBoolean(hopper), name + " unchanged preserves caches");
                } finally {
                    CarpetRuleChanges.changeFromApi(name, old, false);
                }
                check(saved.equals(CarpetConfigLifecycle.savedValue(name)), name + " remains temporary");
            }
        } finally {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            LeavesConfig.performance.sleepingBlockEntity = previous;
        }
        var field = TisMicroTiming.class.getDeclaredField("EPOCH");
        field.setAccessible(true);
        var epoch = (java.util.concurrent.atomic.AtomicLong) field.get(null);
        for (String name : List.of("microTiming", "microTimingTarget", "microTimingDyeMarker")) {
            String old = CarpetRuleRegistry.get(name).value().toString();
            Object saved = CarpetConfigLifecycle.savedValue(name);
            String next = name.equals("microTimingTarget") ? ("all".equals(old) ? "marker_only" : "all")
                : ("false".equals(old) ? "true" : "false");
            long start = epoch.get();
            try {
                CarpetRuleChanges.changeFromApi(name, next, false);
                check(epoch.get() == start + 1, name + " resets micro timing frames");
                CarpetRuleChanges.changeFromApi(name, next, false);
                check(epoch.get() == start + 1, name + " unchanged preserves micro timing frames");
            } finally {
                CarpetRuleChanges.changeFromApi(name, old, false);
            }
            check(epoch.get() == start + 2 && saved.equals(CarpetConfigLifecycle.savedValue(name)), name + " restored");
        }
        Bukkit.getLogger().info("[COUNTER] PASS filter changes invalidate hopper caches and reset micro timing frames only on transitions");
    }

    private void amethyst(ServerPlayer player) {
        var silk = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH);
        var enchanted = new ItemStack(Items.DIAMOND_PICKAXE);
        enchanted.enchant(silk, 1);
        var wrong = new ItemStack(Items.DIAMOND_AXE);
        wrong.enchant(silk, 1);
        var state = Blocks.BUDDING_AMETHYST.defaultBlockState();
        for (boolean enabled : List.of(false, true)) {
            LeavesConfig.modify.movableBuddingAmethyst = enabled;
            check(PistonBaseBlock.isPushable(state, level, pos, Direction.EAST, false, Direction.EAST) == enabled,
                "shared amethyst movement " + enabled);
            for (var tool : List.of(new ItemStack(Items.DIAMOND_PICKAXE), wrong, enchanted)) {
                for (boolean allow : List.of(false, true)) {
                    level.captureDrops = new ArrayList<>();
                    Blocks.BUDDING_AMETHYST.playerDestroy(level, player, pos, state, null, tool, allow, false);
                    int count = level.captureDrops.stream().map(e -> e.getItem()).filter(stack -> stack.is(Items.BUDDING_AMETHYST))
                        .mapToInt(ItemStack::getCount).sum();
                    check(count == (enabled && tool == enchanted && allow ? 1 : 0), "shared amethyst tool and event " + count);
                    level.captureDrops = null;
                }
            }
        }
    }

    private void ownerPermission(ServerPlayer player) throws Exception {
        String rule = "carpetCommandPermissionLevel";
        var saved = CarpetConfigLifecycle.savedValue(rule);
        String current = GeneralCompatConfig.carpetCommandPermissionLevel;
        var server = test.server;
        var dispatcher = server.getCommands().getDispatcher();
        var console = server.createCommandSourceStack();
        // Probe the existing value only. A failure must never lock an operator out of the fixture.
        String command = "carpet " + rule + " " + current;
        if (current.equals(saved)) {
            check(dispatcher.execute(command, console) == 1, "owner console rejected");
            check(dispatcher.execute(command, console.withEntity(player)) == 0, "delegated console retained owner rights");
            check(dispatcher.execute(command, console.withPermission(LevelBasedPermissionSet.GAMEMASTER)) == 0,
                "reduced console retained owner rights");
            check(test.command(command) == 0, "wrapped console retained owner rights");
        }
        try {
            CarpetRuleChanges.changeFromApi(rule, current, false);
            throw new AssertionError("owner rule accepted API mutation");
        } catch (IllegalArgumentException denied) {
            // API calls have no authenticated owner source.
        }
        try {
            CarpetCompatCommand.run(Bukkit.getConsoleSender(), rule + " " + current, CarpetRuleChangeEvent.Cause.COMMAND, ignored -> {}, false);
            throw new AssertionError("owner rule accepted a sender without the real command source");
        } catch (IllegalArgumentException denied) {
            // Passing a console sender alone is insufficient.
        }
        check(current.equals(GeneralCompatConfig.carpetCommandPermissionLevel) && saved.equals(CarpetConfigLifecycle.savedValue(rule)),
            "permission probe changed live or stored level");
    }

    private void scriptPermission(ServerPlayer player) throws Exception {
        String rule = "commandScriptACE";
        var saved = CarpetConfigLifecycle.savedValue(rule);
        String current = GeneralCompatConfig.commandScriptACE;
        var dispatcher = test.server.getCommands().getDispatcher();
        var console = test.server.createCommandSourceStack();
        String command = "carpet " + rule + " " + current;
        if (current.equals(saved)) {
            check(dispatcher.execute(command, console) == 1, "owner console cannot set ACE");
            check(dispatcher.execute(command, console.withEntity(player)) == 0, "delegated source changed ACE");
            check(dispatcher.execute(command, console.withPermission(LevelBasedPermissionSet.MODERATOR)) == 0,
                "reduced source changed ACE");
        }
        try {
            CarpetCompatCommand.run(Bukkit.getConsoleSender(), rule + " " + current, CarpetRuleChangeEvent.Cause.API, ignored -> {}, false);
            throw new AssertionError("a supplied API cause impersonated the server");
        } catch (IllegalArgumentException denied) {
            // Only the real plugin API entrypoint has server authority.
        }
        CarpetRuleChanges.changeFromApi(rule, current, false);
        check(current.equals(GeneralCompatConfig.commandScriptACE) && saved.equals(CarpetConfigLifecycle.savedValue(rule)),
            "ACE probe changed live or stored level");
    }

    private void coral() {
        check(level.isEmptyBlock(pos.above()), "coral fixture occupied");
        var previous = LeavesConfig.modify.renewableCoral;
        var source = BonemealSource.INTERACTION;
        try {
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
            for (var type : RenewableCoralType.values()) {
                LeavesConfig.modify.renewableCoral = type;
                level.setBlock(pos.above(), Blocks.WATER.defaultBlockState(), FLAGS);
                for (var block : List.of(Blocks.TUBE_CORAL, Blocks.TUBE_CORAL_FAN, Blocks.TUBE_CORAL_WALL_FAN)) {
                    var plant = (BonemealableBlock) block;
                    var wet = block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true);
                    boolean allowed = type == RenewableCoralType.EXPANDED || type == RenewableCoralType.TRUE && block == Blocks.TUBE_CORAL;
                    check(plant.isValidBonemealTarget(level, pos, wet, source) == allowed, type + " coral target " + block);
                    check(!plant.isValidBonemealTarget(level, pos, wet.setValue(BlockStateProperties.WATERLOGGED, false), source),
                        "dry coral accepted bonemeal");
                }
            }
            var plant = (BonemealableBlock) Blocks.TUBE_CORAL;
            var state = Blocks.TUBE_CORAL.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true);
            level.setBlock(pos, state, FLAGS);
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), FLAGS);
            check(!plant.isValidBonemealTarget(level, pos, state, source), "coral accepted without overhead water");
            level.setBlock(pos.above(), Blocks.WATER.defaultBlockState(), FLAGS);
            check(!plant.isBonemealSuccess(level, RandomSource.create(2), pos, state, source)
                && plant.isBonemealSuccess(level, RandomSource.create(4096), pos, state, source), "seeded coral success rolls");
            // Only this two-block water column is eligible. Use a deterministic coral tree.
            plant.performBonemeal(level, RandomSource.create(2), pos, state, source);
            var grown = level.getBlockState(pos);
            check(grown.is(BlockTags.CORAL_BLOCKS) || grown.is(Blocks.WET_SPONGE), "coral feature produced " + grown);
        } finally {
            LeavesConfig.modify.renewableCoral = previous;
            for (var at : List.of(pos.above(), pos, pos.below())) level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }

    private void guardian() throws Exception {
        boolean old = LeavesConfig.modify.renewableSponges;
        String command = GeneralCompatConfig.commandLifeTime;
        boolean cap = GeneralCompatConfig.lifeTimeTrackerConsidersMobcap;
        rules.set("commandLifeTime", "true");
        rules.set("lifeTimeTrackerConsidersMobcap", false);
        check(test.command("lifetime tracking start") == 1, "guardian lifetime start");
        Guardian guardian = new Guardian(EntityTypes.GUARDIAN, level);
        try {
            LeavesConfig.modify.renewableSponges = true;
            guardian.snapTo(Vec3.atCenterOf(pos));
            TisLifetimeTracker.markSpawn(guardian, "command");
            check(level.addFreshEntity(guardian), "guardian fixture");
            var bolt = new LightningBolt(EntityTypes.LIGHTNING_BOLT, level);
            veto = true;
            guardian.thunderHit(level, bolt);
            check(!guardian.isRemoved() && converted == null && test.command("lifetime guardian removal") == 1
                && !test.output().contains("mob_conversion"), "vetoed guardian conversion");
            veto = false;
            guardian.thunderHit(level, bolt);
            check(guardian.isRemoved() && converted != null, "guardian conversion");
            check(test.command("lifetime guardian removal") == 1 && test.output().contains("mob_conversion")
                && test.output().contains("minecraft:elder_guardian"), "guardian removal reason " + test.output());
            check(test.command("lifetime elder_guardian spawning") == 1 && test.output().contains("mob_conversion")
                && test.output().contains("minecraft:guardian"), "elder spawn reason " + test.output());
        } finally {
            veto = false;
            LeavesConfig.modify.renewableSponges = old;
            if (!guardian.isRemoved()) guardian.discard();
            if (converted != null) converted.remove();
            test.command("lifetime tracking stop");
            rules.set("lifeTimeTrackerConsidersMobcap", cap);
            rules.set("commandLifeTime", command);
        }
    }

    private boolean place(ServerPlayer player) {
        var stone = new ItemStack(Items.STONE);
        player.setItemInHand(InteractionHand.MAIN_HAND, stone);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        return stone.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction();
    }

    private void hiddenPlayer(ServerPlayer player) {
        var hidden = PhaseTwoPlayer.create(level, "VanishProbe", pos);
        var plugin = TestPlugin.getPlugin(TestPlugin.class);
        try {
            LeavesConfig.modify.creativeNoClip = true;
            player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 3.5, 180, 32);
            hidden.snapTo(Vec3.atBottomCenterOf(pos), 0, 0);
            check(!place(player), "visible occupant");
            player.getBukkitEntity().hidePlayer(plugin, hidden.getBukkitEntity());
            check(place(player), "survival player retains Paper's invisible occupant exception");
        } finally {
            player.getBukkitEntity().showPlayer(plugin, hidden.getBukkitEntity());
            PhaseTwoPlayer.remove(hidden);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }

    private void flying(ServerPlayer player) {
        player.setGameMode(GameType.CREATIVE);
        player.snapTo(Vec3.atBottomCenterOf(pos), 0, 0);
        for (boolean enabled : List.of(false, true)) {
            LeavesConfig.modify.creativeNoClip = enabled;
            player.getAbilities().flying = false;
            check(player.canUsePortal(false) && !place(player), "grounded creative");
            player.getAbilities().flying = true;
            check(player.canUsePortal(false) != enabled && player.canUsePortal(true) != enabled, "creative portal");
            veto = true;
            check(!place(player), "creative flight event veto");
            veto = false;
            check(place(player) == enabled, "creative flight placement");
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }
}
