package leavestest;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockCanBuildEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.tis.TisLifetimeTracker;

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
        Bukkit.getLogger().info("[COUNTER] PASS shared amethyst piston and silk drops, guardian lifetime, creative flight portal gate, Paper vanish and placement veto");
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

    private void guardian() throws Exception {
        boolean old = LeavesConfig.modify.renewableSponges;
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
            rules.set("lifeTimeTrackerConsidersMobcap", true);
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
