package leavestest;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;
import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import io.papermc.paper.event.player.PlayerItemGroupCooldownEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.util.ElytraAeronauticsHelper;

import java.util.List;

final class PhaseFourCooldownTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos = new BlockPos(7, 218, 7);
    private final AABB area = new AABB(pos).inflate(5);
    private boolean vetoFlight, vetoTimer;
    private int cooldownCalls, launches, boosts, override;

    PhaseFourCooldownTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void timer(PlayerItemGroupCooldownEvent event) {
        cooldownCalls++;
        if (override > 0) event.setCooldown(override);
        if (vetoTimer) event.setCancelled(true);
    }

    @EventHandler public void launch(PlayerLaunchProjectileEvent event) {
        launches++;
        event.setShouldConsume(false);
        if (vetoFlight) event.setCancelled(true);
    }

    @EventHandler public void boost(PlayerElytraBoostEvent event) {
        boosts++;
        if (vetoFlight) event.setCancelled(true);
    }

    void run() throws Exception {
        var proxy = ElytraAeronauticsHelper.globalTickingFireworks;
        boolean hadList = proxy.containsKey(level);
        check(level.isFlat() && Bukkit.getOnlinePlayers().isEmpty() && level.getChunkIfLoaded(pos) != null
            && level.getEntitiesOfClass(FireworkRocketEntity.class, area).isEmpty() && proxy.getOrDefault(level,List.of()).isEmpty(),
            "rocket fixture");
        var flight = LeavesConfig.modify.elytraAeronautics;
        boolean old = flight.enableNoChunkLoad;
        var player = PhaseTwoPlayer.create(level, "PhaseCooldown", pos);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            rules.set("creativeNoItemCooldown", false);
            rules.set("useItemCooldownDisabled", false);
            player.setGameMode(GameType.SURVIVAL);
            var timers = player.getCooldowns();
            var pearl = new ItemStack(Items.ENDER_PEARL);
            var group = timers.getCooldownGroup(pearl);
            override = 7;
            timers.addCooldown(pearl, 10);
            check(timers.isOnCooldown(pearl) && timers.getRemainingCooldown(group) == 7 && cooldownCalls == 1, "item event override");
            override = 0;
            rules.set("useItemCooldownDisabled", true);
            timers.tick();
            check(!timers.isOnCooldown(pearl) && timers.getRemainingCooldown(group) == 6, "read bypass");
            rules.set("useItemCooldownDisabled", false);
            check(timers.isOnCooldown(pearl), "restored existing cooldown");
            timers.removeCooldown(group);
            vetoTimer = true;
            timers.addCooldown(group, 3);
            check(cooldownCalls == 2 && !timers.isOnCooldown(pearl), "group veto");
            vetoTimer = false;
            player.setGameMode(GameType.CREATIVE);
            rules.set("creativeNoItemCooldown", true);
            timers.addCooldown(pearl, 8);
            timers.addCooldown(group, 9);
            check(cooldownCalls == 4 && timers.getRemainingCooldown(group) == 0, "creative cooldown writes");
            player.setGameMode(GameType.SURVIVAL);
            timers.addCooldown(pearl, 5);
            check(timers.getRemainingCooldown(group) == 5, "survival cooldown");
            timers.removeCooldown(group);
            var stack = new ItemStack(Items.FIREWORK_ROCKET, 12);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            var rocket = timers.getCooldownGroup(stack);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            var ctx = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);
            rules.set("fireworkRocketUseCooldown", false);
            Items.FIREWORK_ROCKET.useOn(ctx);
            check(launches == 1 && timers.getRemainingCooldown(rocket) == 0, "default launch");
            rules.set("fireworkRocketUseCooldown", true);
            vetoFlight = true;
            Items.FIREWORK_ROCKET.useOn(ctx);
            check(launches == 2 && timers.getRemainingCooldown(rocket) == 0, "vetoed launch");
            vetoFlight = false;
            Items.FIREWORK_ROCKET.useOn(ctx);
            check(launches == 3 && timers.getRemainingCooldown(rocket) == 5 && stack.getCount() == 12, "no-cost launch");
            timers.removeCooldown(rocket);
            vetoTimer = true;
            Items.FIREWORK_ROCKET.useOn(ctx);
            check(launches == 4 && timers.getRemainingCooldown(rocket) == 0, "vetoed timer");
            vetoTimer = false;
            player.setGameMode(GameType.CREATIVE);
            Items.FIREWORK_ROCKET.useOn(ctx);
            check(launches == 5 && timers.getRemainingCooldown(rocket) == 0, "creative priority");
            player.setGameMode(GameType.SURVIVAL);
            player.startFallFlying();
            check(player.isFallFlying(), "start gliding");
            flight.enableNoChunkLoad = true;
            for (boolean noChunk : new boolean[]{false,true}) {
                player.elytraAeronauticsNoChunk = noChunk;
                int before = stack.getCount();
                vetoFlight = true;
                Items.FIREWORK_ROCKET.use(level, player, InteractionHand.MAIN_HAND);
                check(timers.getRemainingCooldown(rocket) == 0 && stack.getCount() == before, "vetoed boost");
                vetoFlight = false;
                Items.FIREWORK_ROCKET.use(level, player, InteractionHand.MAIN_HAND);
                check(timers.getRemainingCooldown(rocket) == 5 && stack.getCount() == before - 1, "successful boost " + noChunk);
                timers.removeCooldown(rocket);
            }
            check(boosts == 4 && proxy.get(level).size() == 1, "boost paths");
        } finally {
            HandlerList.unregisterAll(this);
            player.elytraAeronauticsNoChunk = false;
            flight.enableNoChunkLoad = old;
            for (var rocket : level.getEntitiesOfClass(FireworkRocketEntity.class, area)) rocket.discard();
            if (proxy.containsKey(level)) {
                for (var rocket : proxy.get(level)) rocket.discard();
                if (hadList) proxy.get(level).clear();
                else proxy.remove(level);
            }
            PhaseTwoPlayer.remove(player);
        }
        Bukkit.getLogger().info("[PHASE4] PASS cooldown checks, creative writes, callbacks, rocket launch and both elytra paths");
    }

    private static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
}
