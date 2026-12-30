package leavestest;

import io.papermc.paper.configuration.GlobalConfiguration;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.MoonPhase;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.FurnaceStartSmeltEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetBlockRotator;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterAmsTest implements Listener {
    private final ServerLevel level;
    private final PhaseOneTest rules;
    private final BlockPos pos;
    private final AABB area;
    private final List<ItemStack> heads = new ArrayList<>();
    private int deaths, startCookTime;

    CompatCounterAmsTest(CompatCounterTest test) {
        level = test.level;
        rules = test.rules;
        pos = test.pos;
        area = new AABB(pos).inflate(3);
    }

    @EventHandler public void die(PlayerDeathEvent event) {
        event.setCancelled(true);
        deaths++;
        for (var drop : event.getDrops()) {
            var stack = CraftItemStack.asNMSCopy(drop);
            if (stack.is(Items.PLAYER_HEAD)) heads.add(stack);
        }
    }

    @EventHandler public void smelt(FurnaceStartSmeltEvent event) {
        startCookTime = event.getTotalCookTime();
        event.setTotalCookTime(7);
    }

    void run(ServerPlayer player) throws Exception {
        var game = level.getGameRules();
        var updates = GlobalConfiguration.get().blockUpdates;
        var legacy = LeavesConfig.modify.oldMC.tripwire;
        boolean oldKeep = game.get(GameRules.KEEP_INVENTORY);
        boolean oldDuping = legacy.stringTripwireHookDuplicate;
        boolean oldDisable = updates.disableTripwireUpdates;
        for (var p : positions()) check(level.isEmptyBlock(p), "AMS occupied " + p);
        check(items().isEmpty(), "AMS unexpected items");
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 3.5, 180, 32);
            collisionsAndResistance();
            beaconAndFurnace();
            flowers(player);
            foliage();
            redstone(player);
            updates.disableTripwireUpdates = false;
            legacy.stringTripwireHookDuplicate = false;
            wire();
            stringFarm(player);
            dropHeads(player);
        } finally {
            HandlerList.unregisterAll(this);
            game.set(GameRules.KEEP_INVENTORY, oldKeep, null);
            legacy.stringTripwireHookDuplicate = oldDuping;
            updates.disableTripwireUpdates = oldDisable;
            clear();
        }
        Bukkit.getLogger().info("[COUNTER] PASS AMS collision and resistance, moon, beacon, bow, smelting events, flowers and pods, foliage, cactus flips, redstone, tripwire and head veto");
    }

    private List<BlockPos> positions() { return List.of(pos, pos.east(), pos.west(), pos.east(2), pos.west(2), pos.below(), pos.above()); }
    private void put(BlockPos p, Block block) { level.setBlock(p, block.defaultBlockState(), FLAGS); }
    private List<ItemEntity> items() { return level.getEntitiesOfClass(ItemEntity.class, area); }

    private void clear() {
        for (var p : positions()) {
            if (level.getBlockEntity(p) instanceof AbstractFurnaceBlockEntity furnace) furnace.recipesUsed.clear();
            if (level.getBlockEntity(p) instanceof Container container) container.clearContent();
            put(p, Blocks.AIR);
        }
        for (var item : items()) item.discard();
    }

    private void collisionsAndResistance() throws Exception {
        var enchants = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var infinity = enchants.getOrThrow(Enchantments.INFINITY);
        var mending = enchants.getOrThrow(Enchantments.MENDING);
        var bamboo = Blocks.BAMBOO.defaultBlockState();
        var shoot = Blocks.BAMBOO_SAPLING.defaultBlockState();
        for (boolean disabled : List.of(false, true, false)) {
            rules.set("bambooCollisionBoxDisabled", disabled);
            rules.set("pointedDripstoneCollisionBoxDisabled", disabled);
            rules.set("bambooModelNoOffset", disabled);
            for (var state : List.of(bamboo, Blocks.POINTED_DRIPSTONE.defaultBlockState())) {
                check(state.getCollisionShape(level, pos).isEmpty() == disabled
                    && state.getCollisionShape(level, pos, CollisionContext.empty()).isEmpty() == disabled
                    && !state.getShape(level, pos).isEmpty(), "dynamic collision " + state + "/" + disabled);
            }
            check(bamboo.getOffset(pos).equals(Vec3.ZERO) == disabled && shoot.getOffset(pos).equals(Vec3.ZERO) == disabled,
                "bamboo offset");
            rules.set("fullMoonEveryDay", disabled);
            check(MoonPhase.NEW_MOON.index() == (disabled ? 0 : 4), "moon phase");
            rules.set("superBow", disabled);
            check(Enchantment.areCompatible(infinity, mending) == disabled && Enchantment.areCompatible(mending, infinity) == disabled
                && !Enchantment.areCompatible(mending, mending), "bow enchantments");
        }
        rules.set("blowUpEverything", false);
        rules.set("enhancedWorldEater", -1);
        float glass = Blocks.GLASS.getExplosionResistance(), anvil = Blocks.ANVIL.getExplosionResistance();
        float obsidian = Blocks.OBSIDIAN.getExplosionResistance(), bedrock = Blocks.BEDROCK.getExplosionResistance();
        rules.set("enhancedWorldEater", 4.5);
        check(Blocks.OBSIDIAN.getExplosionResistance() == 4.5F && Blocks.GLASS.getExplosionResistance() == glass
            && Blocks.ANVIL.getExplosionResistance() == anvil && Blocks.BEDROCK.getExplosionResistance() == bedrock, "world eater exclusions");
        rules.set("blowUpEverything", true);
        check(Blocks.OBSIDIAN.getExplosionResistance() == 0 && Blocks.GLASS.getExplosionResistance() == 0, "explosion precedence");
        rules.set("blowUpEverything", false);
        rules.set("enhancedWorldEater", -1);
        check(Blocks.OBSIDIAN.getExplosionResistance() == obsidian, "blast resistance restored");
    }

    private void beaconAndFurnace() throws Exception {
        var base = BeaconBlockEntity.class.getDeclaredMethod("updateBase", Level.class, int.class, int.class, int.class);
        base.setAccessible(true);
        put(pos.below(), Blocks.IRON_BLOCK);
        for (boolean enabled : List.of(true, false)) {
            rules.set("easyMaxLevelBeacon", enabled);
            check((int) base.invoke(null, level, pos.getX(), pos.getY(), pos.getZ()) == (enabled ? 4 : 0), "single-base beacon");
        }
        put(pos, Blocks.FURNACE);
        var furnace = (AbstractFurnaceBlockEntity) level.getBlockEntity(pos);
        furnace.cookSpeedMultiplier = 2;
        furnace.setItem(0, new ItemStack(Items.IRON_ORE));
        furnace.setItem(1, new ItemStack(Items.COAL));
        rules.set("furnaceSmeltingTimeController", -1);
        check(AbstractFurnaceBlockEntity.getTotalCookTime(level, furnace) == 100, "Paper furnace speed");
        rules.set("furnaceSmeltingTimeController", 3);
        check(AbstractFurnaceBlockEntity.getTotalCookTime(level, furnace) == 3, "AMS smelting time");
        AbstractFurnaceBlockEntity.serverTick(level, pos, level.getBlockState(pos), furnace);
        check(startCookTime == 3 && furnace.cookingTotalTime == 7, "smelting plugin override " + startCookTime + "/" + furnace.cookingTotalTime);
        for (int i = 1; i < 7; i++) AbstractFurnaceBlockEntity.serverTick(level, pos, level.getBlockState(pos), furnace);
        check(furnace.getItem(2).is(Items.IRON_INGOT), "smelting completion");
        rules.set("furnaceSmeltingTimeController", -1);
        clear();
    }

    private void flowers(ServerPlayer player) throws Exception {
        for (var flower : List.of(Blocks.POPPY, Blocks.SPORE_BLOSSOM)) {
            put(flower == Blocks.POPPY ? pos.below() : pos.above(), Blocks.DIRT);
            put(pos, flower);
            var bone = new ItemStack(Items.BONE_MEAL, 2);
            rules.set("fertilizableSmallFlower", false);
            check(!BoneMealItem.growCrop(bone, level, pos), "normal flower");
            rules.set("fertilizableSmallFlower", true);
            check(BoneMealItem.growCrop(bone, level, pos) && bone.getCount() == 1
                && items().stream().anyMatch(item -> item.getItem().is(flower.asItem())), "flower copy " + flower);
            clear();
        }
        rules.set("fertilizableSmallFlower", false);
        rules.set("easyGetPitcherPod", 2);
        for (boolean allow : List.of(false, true)) {
            Blocks.PITCHER_CROP.playerDestroy(level, player, pos, Blocks.PITCHER_CROP.defaultBlockState(), null, ItemStack.EMPTY, allow, false);
            int pods = items().stream().map(ItemEntity::getItem).filter(i -> i.is(Items.PITCHER_POD)).mapToInt(ItemStack::getCount).sum();
            check(pods == (allow ? 2 : 0), "pitcher pod capture " + pods);
            clear();
        }
        rules.set("easyGetPitcherPod", 0);
    }

    private void foliage() throws Exception {
        TreeFeature tree = (TreeFeature) level.registryAccess().lookupOrThrow(Registries.FEATURE).getOrThrow(TreeFeatures.OAK).value();
        for (boolean disabled : List.of(true, false)) {
            rules.set("foliageGenerateDisabled", disabled);
            var leaves = new ArrayList<BlockPos>();
            var setter = new FoliagePlacer.FoliageSetter() {
                @Override public void set(BlockPos p, BlockState state) { leaves.add(p.immutable()); }
                @Override public boolean isSet(BlockPos p) { return leaves.contains(p); }
            };
            tree.foliagePlacer().createFoliage(level, setter, RandomSource.create(315), tree, 6,
                new FoliagePlacer.FoliageAttachment(pos, 0, false), 3, 2);
            check(leaves.isEmpty() == disabled, "oak foliage");
        }
    }

    private void redstone(ServerPlayer player) throws Exception {
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CACTUS));
        rules.set("flippinCactus", true);
        rules.set("flippinCactusExtras", false);
        put(pos, Blocks.BARREL);
        check(!CarpetBlockRotator.flipBlockWithCactus(level.getBlockState(pos), level, player, InteractionHand.MAIN_HAND, hit), "base cactus");
        rules.set("flippinCactusExtras", true);
        int effect = 0;
        for (var block : List.of(Blocks.BARREL, Blocks.CRAFTER, Blocks.CHISELED_BOOKSHELF, Blocks.OAK_SHELF, Blocks.BARREL)) {
            rules.set("flippinCactusSoundEffect", ++effect);
            put(pos, block);
            BlockState state = level.getBlockState(pos);
            BlockState expected = block == Blocks.BARREL ? state.setValue(BarrelBlock.FACING, state.getValue(BarrelBlock.FACING).getOpposite())
                : state.rotate(block == Blocks.OAK_SHELF ? Rotation.CLOCKWISE_90 : Rotation.CLOCKWISE_180);
            check(CarpetBlockRotator.flipBlockWithCactus(state, level, player, InteractionHand.MAIN_HAND, hit)
                && level.getBlockState(pos) == expected, "extra rotation " + block);
        }
        rules.set("flippinCactusSoundEffect", 0);
        rules.set("flippinCactusExtras", false);
        rules.set("flippinCactus", false);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        rules.set("redstoneComponentSound", true);
        put(pos.below(), Blocks.STONE);
        for (var block : List.of(Blocks.REPEATER, Blocks.DAYLIGHT_DETECTOR, Blocks.REDSTONE_WIRE)) {
            put(pos, block);
            var state = level.getBlockState(pos);
            check(state.useWithoutItem(level, player, hit).consumesAction() && level.getBlockState(pos) != state, "redstone interaction " + block);
        }
        rules.set("redstoneComponentSound", false);
        clear();
    }

    private void wire() throws Exception {
        var source = Blocks.TRIPWIRE_HOOK.defaultBlockState().setValue(TripWireHookBlock.FACING, Direction.EAST);
        var receiver = source.setValue(TripWireHookBlock.FACING, Direction.WEST);
        for (int mode = 0; mode < 3; mode++) {
            rules.set("stringDupeReintroduced", mode != 0);
            put(pos.west(2), Blocks.STONE);
            put(pos.east(2), Blocks.STONE);
            level.setBlock(pos.west(), source, FLAGS);
            level.setBlock(pos.east(), receiver, FLAGS);
            if (mode == 2) put(pos, Blocks.GLASS);
            TripWireHookBlock.calculateState(level, pos.west(), source, false, false, 1, Blocks.TRIPWIRE.defaultBlockState());
            check(level.getBlockState(pos).is(mode == 0 ? Blocks.AIR : mode == 1 ? Blocks.TRIPWIRE : Blocks.GLASS), "tripwire restoration " + mode);
            clear();
        }
        rules.set("stringDupeReintroduced", false);
    }

    private void stringFarm(ServerPlayer player) throws Exception {
        var legacy = LeavesConfig.modify.oldMC.tripwire;
        var source = Blocks.TRIPWIRE_HOOK.defaultBlockState().setValue(TripWireHookBlock.FACING, Direction.EAST);
        var receiver = source.setValue(TripWireHookBlock.FACING, Direction.WEST);
        var water = pos.above();
        var oldHand = player.getMainHandItem();
        rules.set("liquidDamageDisabled", false);
        rules.set("fluidDestructionDisabled", false);
        try {
            for (int mode = 0; mode <= 2; mode++) {
                boolean enabled = mode != 0;
                legacy.stringTripwireHookDuplicate = mode == 2;
                rules.set("stringDupeReintroduced", mode == 1);
                put(pos.west(2), Blocks.STONE);
                put(pos.east(2), Blocks.STONE);
                put(pos.below(), Blocks.STONE);
                level.setBlock(pos.west(), source, FLAGS);
                level.setBlock(pos.east(), receiver, FLAGS);
                level.setBlockAndUpdate(pos, Blocks.TRIPWIRE.defaultBlockState());
                check(level.getBlockState(pos.west()).getValue(TripWireHookBlock.ATTACHED), "unattached farm " + mode);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
                player.gameMode.destroyBlock(pos);
                var disarmed = level.getBlockState(pos);
                check(enabled ? disarmed.is(Blocks.TRIPWIRE) && disarmed.getValue(TripWireBlock.DISARMED)
                    : disarmed.isAir(), "shear tripwire " + mode + " " + disarmed);
                if (enabled) {
                    items().forEach(ItemEntity::discard);
                    for (int i = 1; i <= 3; i++) {
                        // Tick the actual hook and vertical water flow, without waiting ten real ticks.
                        level.getBlockState(pos.west()).tick(level, pos.west(), RandomSource.create(42));
                        check(level.getBlockState(pos.west()).getValue(TripWireHookBlock.ATTACHED),
                            "hook not rearmed " + mode + "/" + i);
                        put(water, Blocks.WATER);
                        level.getFluidState(water).tick(level, water, level.getBlockState(water));
                        put(water, Blocks.AIR);
                        var restored = level.getBlockState(pos);
                        int drops = items().stream().filter(e -> e.getItem().is(Items.STRING)).mapToInt(e -> e.getItem().getCount()).sum();
                        check(restored.is(Blocks.TRIPWIRE) && restored.getValue(TripWireBlock.DISARMED) && drops == i,
                            "water tripwire " + mode + "/" + i + " state=" + restored + " drops=" + drops);
                    }
                }
                clear();
            }
        } finally {
            legacy.stringTripwireHookDuplicate = false;
            rules.set("stringDupeReintroduced", false);
            player.setItemInHand(InteractionHand.MAIN_HAND, oldHand);
            clear();
        }
        Bukkit.getLogger().info("[COUNTER] PASS string farm shears, three water cycles and independent Leaves switch");
    }

    private void dropHeads(ServerPlayer player) throws Exception {
        for (int mode = 0; mode < 3; mode++) {
            rules.set("headHunter", mode != 0);
            level.getGameRules().set(GameRules.KEEP_INVENTORY, mode == 2, null);
            heads.clear();
            player.die(level.damageSources().generic());
            check(deaths == mode + 1 && player.isAlive() && heads.size() == (mode == 1 ? 1 : 0) && items().isEmpty(), "player head death veto " + mode);
            if (!heads.isEmpty()) {
                var profile = heads.getFirst().get(DataComponents.PROFILE);
                check(profile != null && profile.partialProfile().id().equals(player.getUUID()), "head owner");
            }
        }
        rules.set("headHunter", false);
    }
}
