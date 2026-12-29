package leavestest;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.PortalShape;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.world.PortalCreateEvent;
import org.leavesmc.leaves.carpet.ams.CarpetPortalCommand;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterPortalTest implements Listener {
    private final CompatCounterTest test;
    private final ServerLevel level;
    private final PhaseOneTest rules;
    private final BlockPos pos;
    private final List<BlockPos> area = new ArrayList<>();
    private int events;
    private boolean veto;

    CompatCounterPortalTest(CompatCounterTest test) {
        this.test = test;
        level = test.level;
        rules = test.rules;
        pos = test.pos;
    }

    @EventHandler public void create(PortalCreateEvent event) {
        events++;
        if (veto) event.setCancelled(true);
    }

    void run(ServerPlayer player) throws Exception {
        for (var at : BlockPos.betweenClosed(pos.offset(-1, -1, 0), pos.offset(2, 22, 0))) {
            check(level.isEmptyBlock(at), "portal fixture occupied");
            area.add(at.immutable());
        }
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            frames(player);
            commands(player);
            rules.set("sandDupingFix", true);
            var falling = new FallingBlockEntity(level, pos.getX(), pos.getY(), pos.getZ(), Blocks.SAND.defaultBlockState());
            falling.forceTickAfterTeleportToDuplicate = true;
            falling.discard();
            int time = falling.time;
            falling.tick();
            check(falling.time == time, "removed falling block tick");
            rules.set("sandDupingFix", false);
        } finally {
            HandlerList.unregisterAll(this);
            CarpetPortalCommand.reset();
            clear();
        }
        Bukkit.getLogger().info("[COUNTER] PASS crying and extended portals, replacement modes, portal vetoes, global and individual travel restrictions, removed falling blocks");
    }

    private void clear() {
        for (var at : area) level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
    }

    private void frame(Block block, int height) {
        clear();
        for (int y = -1; y <= height; y++) {
            for (int x = -1; x <= 2; x++) {
                if (y == -1 || y == height || x == -1 || x == 2) {
                    level.setBlock(pos.offset(x, y, 0), block.defaultBlockState(), FLAGS);
                }
            }
        }
    }

    private boolean valid() {
        return PortalShape.findEmptyPortalShape(level, pos, Direction.Axis.X).isPresent();
    }

    private void frames(ServerPlayer player) throws Exception {
        rules.set("violentNetherPortalCreation", "false");
        rules.set("netherPortalMaxSize", 21);
        rules.set("cryingObsidianNetherPortal", false);
        frame(Blocks.CRYING_OBSIDIAN, 3);
        check(!valid(), "crying frame disabled");
        rules.set("cryingObsidianNetherPortal", true);
        check(valid(), "crying frame");
        level.setBlock(pos.above(), Blocks.WATER.defaultBlockState(), FLAGS);
        check(!valid(), "default water opening");
        rules.set("violentNetherPortalCreation", "replaceable");
        check(valid(), "replaceable water");
        level.setBlock(pos.above(), Blocks.STONE.defaultBlockState(), FLAGS);
        check(!valid(), "solid replacement");
        rules.set("violentNetherPortalCreation", "all");
        var shape = PortalShape.findEmptyPortalShape(level, pos, Direction.Axis.X).orElseThrow();
        veto = true;
        check(!shape.createPortalBlocks(level, player) && events == 1 && level.getBlockState(pos.above()).is(Blocks.STONE),
            "portal creation cancelled");
        veto = false;
        shape = PortalShape.findEmptyPortalShape(level, pos, Direction.Axis.X).orElseThrow();
        check(shape.createPortalBlocks(level, player) && events == 2 && level.getBlockState(pos.above()).is(Blocks.NETHER_PORTAL)
            && PortalShape.findAnyShape(level, pos, Direction.Axis.X).isComplete(), "portal replacement and accounting");
        rules.set("violentNetherPortalCreation", "false");
        rules.set("cryingObsidianNetherPortal", false);
        rules.set("customizedNetherPortal", true);
        var state = level.getBlockState(pos);
        var neighbor = pos.below();
        level.setBlock(neighbor, Blocks.AIR.defaultBlockState(), FLAGS);
        check(state.updateShape(level, level, pos, Direction.DOWN, neighbor, level.getBlockState(neighbor), level.getRandom()).is(Blocks.NETHER_PORTAL),
            "custom portal frame update");
        rules.set("customizedNetherPortal", false);
        check(state.updateShape(level, level, pos, Direction.DOWN, neighbor, level.getBlockState(neighbor), level.getRandom()).isAir(),
            "default portal frame update");
        frame(Blocks.OBSIDIAN, 22);
        check(!valid(), "default portal height");
        rules.set("netherPortalMaxSize", 22);
        check(valid(), "extended portal");
        rules.set("netherPortalMaxSize", 21);
    }

    private void commands(ServerPlayer player) throws Exception {
        var dispatcher = test.server.getCommands().getDispatcher();
        var source = test.server.createCommandSourceStack().withEntity(player).withSource(test);
        String name = "playerNoNetherPortalTeleport ";
        rules.set("commandPlayerNoNetherPortalTeleport", "false");
        check(test.command(name + "list") == 0, "portal command disabled");
        rules.set("commandPlayerNoNetherPortalTeleport", "ops");
        check(dispatcher.execute(name + "add @s", source) == 1 && CarpetPortalCommand.blocked(player), "disable player portal");
        check(test.command(name + "list") == 1 && test.output().contains(player.getUUID().toString()), "portal restriction list");
        check(dispatcher.execute(name + "remove @s", source) == 1 && !CarpetPortalCommand.blocked(player), "remove player restriction");
        check(test.command(name + "globalMode true") == 1 && CarpetPortalCommand.blocked(player), "global restriction");
        check(test.command(name + "clear") == 1 && CarpetPortalCommand.blocked(player), "global survives list clear");
        rules.set("commandPlayerNoNetherPortalTeleport", "false");
        check(!CarpetPortalCommand.blocked(player), "portal permissions after disable");
    }
}
