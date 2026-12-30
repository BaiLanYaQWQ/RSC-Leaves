package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChainBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.bukkit.Bukkit;
import org.bukkit.entity.Parrot;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.util.ArrayList;
import java.util.List;

/** Uses real damage, shoulder entity and piston paths, not a mock of the rule predicates. */
final class PhaseTwoInteractionTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final List<Parrot> parrots = new ArrayList<>();
    private ServerBot bot;
    private boolean vetoDamage, vetoSpawn;
    private int hits, releases;

    PhaseTwoInteractionTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void onDamage(EntityDamageEvent event) {
        if (bot != null && event.getEntity() == bot.getBukkitEntity()) {
            hits++;
            if (vetoDamage) event.setCancelled(true);
        }
    }
    @EventHandler public void onSpawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.SHOULDER_ENTITY && event.getEntity() instanceof Parrot parrot) {
            releases++;
            if (vetoSpawn) event.setCancelled(true); else parrots.add(parrot);
        }
    }

    void run() throws Exception {
        chains();
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            var spawn = level.getWorld().getSpawnLocation().clone().add(6,0,5);
            bot = BotList.INSTANCE.createNewBot(BotCreateState.builder("P2Shoulder",spawn).build(),true);
            check(bot != null,"damage fixture");
            damage();
            shoulders();
            Bukkit.getLogger().info("[PHASE2B] PASS chain modes, axes, push limits, damage cooldown, immunity/veto, shoulder release and veto");
        } finally {
            HandlerList.unregisterAll(this);
            if (bot != null) {
                bot.setShoulderEntityLeft(new CompoundTag());
                bot.setShoulderEntityRight(new CompoundTag());
                BotList.INSTANCE.removeBot(bot,BotRemoveEvent.RemoveReason.INTERNAL,null,false,false);
            }
            parrots.forEach(Parrot::remove);
        }
    }

    private void damage() throws Exception {
        rules.set("disableDamageImmunity",false);
        var source = bot.damageSources().generic();
        float before = bot.getHealth();
        check(bot.hurtServer(level,source,2) && !bot.hurtServer(level,source,2),"normal damage window");
        check(hits == 1 && bot.getHealth() == before - 2,"second hit suppressed");
        rules.set("disableDamageImmunity",true);
        check(bot.hurtServer(level,source,2) && bot.hurtServer(level,source,2),"bypass cooldown");
        check(hits == 3 && bot.getHealth() == before - 6,"full damage twice");
        vetoDamage = true;
        check(!bot.hurtServer(level,source,2) && hits == 4 && bot.getHealth() == before-6,"damage veto");
        vetoDamage = false;
        bot.getAbilities().invulnerable = true;
        check(!bot.hurtServer(level,source,2) && hits == 4,"invulnerability retained");
        bot.getAbilities().invulnerable = false;
        bot.setHealth(before);
    }

    private void shoulders() throws Exception {
        var tag = new CompoundTag(); tag.putString("id","minecraft:parrot");
        bot.setShoulderEntityLeft(tag.copy());
        bot.fallDistance = 2;
        rules.set("persistentParrots",true);
        bot.handleShoulderEntities();
        check(releases == 0 && !bot.getShoulderEntityLeft().isEmpty(),"ordinary fall retained parrot");
        rules.set("persistentParrots",false);
        bot.handleShoulderEntities();
        check(releases == 1 && bot.getShoulderEntityLeft().isEmpty(),"normal fall release");
        rules.set("persistentParrots",true);
        bot.fallDistance = 0;
        bot.setShoulderEntityLeft(tag.copy()); bot.setShoulderEntityRight(tag.copy());
        var source = bot.damageSources().generic();
        bot.setShiftKeyDown(true);
        check(bot.hurtServer(level,source,15) && releases == 1,"sneak retained parrots");
        bot.setShiftKeyDown(false); bot.setHealth(20);
        vetoDamage = true;
        check(!bot.hurtServer(level,source,15) && releases == 1,"vetoed damage retained parrots");
        vetoDamage = false; vetoSpawn = true;
        check(bot.hurtServer(level,source,15) && releases == 3,"two cancelled spawns");
        check(!bot.getShoulderEntityLeft().isEmpty() && !bot.getShoulderEntityRight().isEmpty(),"veto kept tags");
        vetoSpawn = false; bot.setHealth(20);
        check(bot.hurtServer(level,source,15) && releases == 5 && parrots.size() == 3,"both parrots released");
        check(bot.getShoulderEntityLeft().isEmpty() && bot.getShoulderEntityRight().isEmpty(),"released tags cleared");
    }

    private void chains() throws Exception {
        var p = new BlockPos(7,160,7);
        var area = List.of(p,p.above(),p.above(2),p.below(),p.north(),p.south());
        for (var q : area) check(level.getBlockState(q).isAir(),"chain fixture occupied");
        try {
            rules.set("pushLimit",12);
            var chain = Blocks.IRON_CHAIN.defaultBlockState().setValue(ChainBlock.AXIS,Direction.Axis.Y);
            level.setBlock(p,chain,Block.UPDATE_CLIENTS);
            level.setBlock(p.above(),chain,Block.UPDATE_CLIENTS);
            level.setBlock(p.above(2),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
            level.setBlock(p.below(),Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING,Direction.DOWN),Block.UPDATE_CLIENTS);
            level.setBlock(p.north(),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
            rules.set("chainStone","false"); plan(p,List.of(p));
            rules.set("chainStone","true"); plan(p,List.of(p,p.above(),p.above(2),p.below()));
            rules.set("pushLimit",3);
            check(!new PistonStructureResolver(level,p.west(),Direction.EAST,true).resolve(),"chain respects pushLimit");
            rules.set("pushLimit",12);
            level.setBlock(p.above(),chain.setValue(ChainBlock.AXIS,Direction.Axis.X),Block.UPDATE_CLIENTS);
            level.setBlock(p.below(),Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING,Direction.NORTH),Block.UPDATE_CLIENTS);
            plan(p,List.of(p));
            rules.set("chainStone","stick_to_all"); plan(p,List.of(p,p.above(),p.below()));
            level.setBlock(p,Blocks.SLIME_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS);
            level.setBlock(p.south(),Blocks.HONEY_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS);
            plan(p,List.of(p,p.north(),p.above(),p.below()));
            try { CarpetRuleRegistry.get("chainStone").parse("all"); throw new AssertionError("invalid chain mode"); }
            catch (IllegalArgumentException expected) { /* expected */ }
        } finally { for (var q : area) level.setBlock(q,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS); }
    }

    private void plan(BlockPos p, List<BlockPos> expected) {
        var resolver = new PistonStructureResolver(level,p.west(),Direction.EAST,true);
        check(resolver.resolve() && resolver.getToPush().size() == expected.size() && resolver.getToPush().containsAll(expected),
            "push set: wanted " + expected + ", got " + resolver.getToPush());
    }
    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
}
