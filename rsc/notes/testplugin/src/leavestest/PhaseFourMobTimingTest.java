package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TurtleEggBlock;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;

final class PhaseFourMobTimingTest implements Listener {
    private final PhaseOneTest rules;
    private boolean veto;
    private int grows, fades;

    PhaseFourMobTimingTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void grow(BlockGrowEvent event) {
        if (event.getBlock().getType() == org.bukkit.Material.TURTLE_EGG) {
            grows++;
            if (veto) event.setCancelled(true);
        }
    }

    @EventHandler public void fade(BlockFadeEvent event) {
        if (event.getBlock().getType() == org.bukkit.Material.TURTLE_EGG) {
            fades++;
            event.setCancelled(true);
        }
    }

    void run() throws Exception {
        var level = MinecraftServer.getServer().overworld();
        var pos = new BlockPos(7, 210, 7);
        check(level.isFlat() && Bukkit.getOnlinePlayers().isEmpty() && level.getChunkIfLoaded(pos) != null
            && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.below()), "timing fixture");
        var player = PhaseTwoPlayer.create(level, "PhaseTiming", pos);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            var cow = new Cow(EntityTypes.COW, level);
            rules.set("breedingCooldownDisabled", false);
            cow.setAge(6000);
            check(cow.getAge() == 6000, "normal breeding cooldown");
            rules.set("breedingCooldownDisabled", true);
            cow.setAge(5999);
            check(cow.getAge() == 5999, "existing cooldown");
            cow.setAge(-100);
            check(cow.isBaby(), "baby age");
            cow.setAge(0);
            cow.setAge(6000);
            check(cow.getAge() == 0 && !cow.isBaby(), "skip new breeding cooldown");
            rules.set("breedingCooldownDisabled", false);
            player.setGameMode(GameType.SURVIVAL);
            for (long time : new long[]{-1, 0, 1, 37, 1000}) {
                rules.set("customPiglinBarteringTime", time);
                var piglin = new Piglin(EntityTypes.PIGLIN, level);
                piglin.setBaby(false);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GOLD_INGOT, 3));
                check(PiglinAi.mobInteract(level, piglin, player, InteractionHand.MAIN_HAND).consumesAction(), "take gold");
                check(piglin.getBrain().getTimeUntilExpiry(MemoryModuleType.ADMIRING_ITEM) == (time == -1 ? 119 : time), "admire " + time);
                check(player.getMainHandItem().getCount() == 2 && piglin.getOffhandItem().is(Items.GOLD_INGOT), "gold transfer");
            }
            try {
                CarpetRuleRegistry.get("customPiglinBarteringTime").parse("-2");
                throw new AssertionError("negative barter duration");
            } catch (IllegalArgumentException expected) {}
            rules.set("customPiglinBarteringTime", -1);
            var egg = Blocks.TURTLE_EGG.defaultBlockState();
            var rng = RandomSource.create(42);
            rules.set("turtleEggFastHatch", true);
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos, egg, Block.UPDATE_CLIENTS);
            egg.randomTick(level, pos, rng);
            check(grows == 0 && level.getBlockState(pos) == egg, "non-sand");
            level.setBlock(pos.below(), Blocks.SAND.defaultBlockState(), Block.UPDATE_CLIENTS);
            veto = true;
            egg.randomTick(level, pos, rng);
            check(grows == 1 && level.getBlockState(pos) == egg, "egg veto");
            veto = false;
            for (int stage = 1; stage <= 2; stage++) {
                level.getBlockState(pos).randomTick(level, pos, rng);
                check(level.getBlockState(pos).getValue(TurtleEggBlock.HATCH) == stage && grows == stage+1, "egg stage " + stage);
            }
            level.getBlockState(pos).randomTick(level, pos, rng);
            check(fades == 1 && level.getBlockState(pos).is(Blocks.TURTLE_EGG), "hatch veto");
        } finally {
            HandlerList.unregisterAll(this);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            PhaseTwoPlayer.remove(player);
        }
        Bukkit.getLogger().info("[PHASE4] PASS breeding cooldown, piglin bartering memory, turtle egg stages and vetoes");
    }

    private static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
}
