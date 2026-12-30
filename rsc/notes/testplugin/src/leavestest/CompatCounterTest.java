package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetCounterCommand;
import org.leavesmc.leaves.carpet.tis.TisXpCounter;
import org.leavesmc.leaves.util.HopperCounter;

import java.util.ArrayList;
import java.util.List;

/** Disposable flat server only. Exercise real Paper commands, inventory moves and placement events. */
final class CompatCounterTest implements Listener, CommandSource {
    static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    final PhaseOneTest rules;
    final MinecraftServer server = MinecraftServer.getServer();
    final ServerLevel level = server.overworld();
    final BlockPos pos = new BlockPos(8, 245, 8);
    private final List<String> messages = new ArrayList<>();
    private boolean veto;
    private int moves, placements;

    CompatCounterTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    @Override public boolean acceptsSuccess() { return true; }
    @Override public boolean acceptsFailure() { return true; }
    @Override public boolean shouldInformAdmins() { return false; }
    @Override public CommandSender getBukkitSender(CommandSourceStack stack) { return Bukkit.getConsoleSender(); }
    @Override public void sendSystemMessage(Component message) { messages.add(message.getString()); }

    @EventHandler public void move(InventoryMoveItemEvent event) {
        moves++;
        if (veto) event.setCancelled(true);
    }

    @EventHandler public void place(BlockPlaceEvent event) {
        placements++;
        if (veto) event.setCancelled(true);
    }

    int command(String text) throws Exception {
        messages.clear();
        try {
            return server.getCommands().getDispatcher().execute(text, server.createCommandSourceStack().withSource(this));
        } catch (CommandSyntaxException denied) {
            messages.add(denied.getMessage());
            return 0;
        }
    }

    String output() { return String.join("\n", messages); }

    static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError("Carpet counter: " + message);
    }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && Bukkit.getOnlinePlayers().isEmpty() && level.isFlat() && level.getChunkIfLoaded(pos) != null,
            "requires empty flat server with loaded fixture chunk");
        for (var p : List.of(pos.below(), pos, pos.above())) check(level.isEmptyBlock(p), "fixture occupied " + p);
        var player = PhaseTwoPlayer.create(level, "CounterProbe", pos);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            counters(player);
            Bukkit.getLogger().info("[COUNTER] PASS item and merged XP counters, HUD, unlimited drain, no-cost transfer, vetoes and carpet placement");
            new CompatCounterSpawnTest(this).run(player);
            new CompatCounterBlocksTest(this).run(player);
            new CompatCounterMobTest(this).run(player);
            new CompatCounterRecipesTest(this).run(player);
            new CompatCounterPlacementTest(this).run(player);
            new CompatCounterPortalTest(this).run(player);
            new CompatCounterTisTest(this).run(player);
            new CompatCounterBarrelTest(this).run(player);
            new CompatCounterAmsTest(this).run(player);
            new CompatCounterSharedTest(this).run(player);
            new CompatAmsManagementTest(this).run();
        } finally {
            HandlerList.unregisterAll(this);
            PhaseTwoPlayer.remove(player);
            clear();
        }
    }

    private void clear() {
        for (var p : List.of(pos.above(), pos, pos.below())) {
            if (level.getBlockEntity(p) instanceof Container container) container.clearContent();
            level.setBlock(p, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }

    private HopperBlockEntity hopper() {
        level.setBlock(pos, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN), FLAGS);
        return (HopperBlockEntity) level.getBlockEntity(pos);
    }

    private Container barrel(BlockPos at) {
        level.setBlock(at, Blocks.BARREL.defaultBlockState(), FLAGS);
        return (Container) level.getBlockEntity(at);
    }

    private void tick(HopperBlockEntity hopper) {
        hopper.setCooldown(0);
        HopperBlockEntity.pushItemsTick(level, pos, level.getBlockState(pos), hopper);
    }

    private void counters(ServerPlayer player) throws Exception {
        var config = LeavesConfig.modify.hopperCounter;
        boolean enabled = config.enable, unlimited = config.unlimitedSpeed;
        boolean skip = HopperBlockEntity.skipHopperEvents;
        int amount = level.spigotConfig.hopperAmount;
        config.enable = true;
        boolean running = HopperCounter.isEnabled();
        var counter = HopperCounter.getCounter(DyeColor.PINK);
        var wool = Blocks.WOOL.pick(DyeColor.PINK).defaultBlockState();
        ExperienceOrb orb = null;
        try {
            check(counter.getTotalItems() == 0, "test requires unused pink counter");
            level.spigotConfig.hopperAmount = 1;
            HopperBlockEntity.skipHopperEvents = false;
            rules.set("hopperSuctionDisabled", false);
            rules.set("hopperXpCounters", false);
            rules.set("hopperNoItemCost", false);
            config.enable = false;
            check(command("counter enable") == 0 && command("xcounter pink") == 0, "disabled counter commands");
            config.enable = true;
            config.unlimitedSpeed = false;
            check(command("counter toggle true") == 1 && HopperCounter.isEnabled(), "counter enable " + output());
            check(command("counter reset pink") == 1, "reset pink");
            var hopper = hopper();
            level.setBlock(pos.below(), wool, FLAGS);
            hopper.setItem(0, new ItemStack(Items.IRON_INGOT, 7));
            var above = barrel(pos.above());
            above.setItem(0, new ItemStack(Items.GOLD_INGOT, 8));
            tick(hopper);
            check(counter.getTotalItems() == 7 && hopper.getItem(0).getCount() == 1 && above.getItem(0).getCount() == 7,
                "one normal pass");
            config.unlimitedSpeed = true;
            veto = true;
            moves = 0;
            tick(hopper);
            check(moves == 1 && hopper.isEmpty() && above.getItem(0).getCount() == 7 && counter.getTotalItems() == 8,
                "vetoed pull repeated or counted " + moves);
            veto = false;
            rules.set("hopperSuctionDisabled", true);
            tick(hopper);
            check(counter.getTotalItems() == 8 && above.getItem(0).getCount() == 7, "suction-disabled counter");
            rules.set("hopperSuctionDisabled", false);
            tick(hopper);
            check(counter.getTotalItems() == 15 && above.isEmpty() && hopper.isEmpty(), "unlimited drain");
            check(command("counter display pink gametick") == 1 && output().contains("15")
                && !output().contains("Infinity") && !output().contains("NaN"), "zero tick rate " + output());
            check(command("counter pink realtime") == 1 && output().contains("15"), "real-time command");
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), FLAGS);
            orb = new ExperienceOrb(level, pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 7);
            orb.count = 3;
            check(level.addFreshEntity(orb), "XP fixture");
            tick(hopper);
            check(!orb.isRemoved(), "XP disabled");
            rules.set("hopperXpCounters", true);
            rules.set("hopperSuctionDisabled", true);
            tick(hopper);
            check(!orb.isRemoved(), "XP suction disabled");
            rules.set("hopperSuctionDisabled", false);
            tick(hopper);
            check(orb.isRemoved() && command("xcounter pink") == 1 && output().contains("pink XP: 21,"), "merged orb XP " + output());
            String hud = TisXpCounter.hud("pink", server).getFirst().getString();
            check(hud.startsWith("pink: 21,"), "XP HUD " + hud);
            check(command("xcounter pink reset") == 1 && TisXpCounter.hud("pink", server).getFirst().getString().equals("pink: N/A (X)"), "XP reset");
            clear();

            level.setBlock(pos.below(), wool, FLAGS);
            rules.set("carpets", true);
            veto = true;
            placeCarpet(player);
            check(placements == 1 && level.isEmptyBlock(pos) && counter.getTotalItems() == 15, "cancelled carpet");
            veto = false;
            rules.set("carpets", false);
            placeCarpet(player);
            check(level.getBlockState(pos).is(Blocks.CARPET.pick(DyeColor.RED)) && counter.getTotalItems() == 15, "disabled carpet");
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            rules.set("carpets", true);
            placeCarpet(player);
            check(placements == 3 && counter.getTotalItems() == 0, "red carpet reset");
            clear();

            hopper = hopper();
            var below = barrel(pos.below());
            level.setBlock(pos.above(), wool, FLAGS);
            hopper.setItem(0, new ItemStack(Items.DIAMOND, 5));
            rules.set("hopperNoItemCost", true);
            veto = true;
            moves = 0;
            tick(hopper);
            check(moves == 1 && below.isEmpty() && hopper.getItem(0).getCount() == 5, "free transfer veto");
            veto = false;
            tick(hopper);
            check(below.getItem(0).getCount() == 1 && hopper.getItem(0).getCount() == 5, "free transfer");
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), FLAGS);
            tick(hopper);
            check(below.getItem(0).getCount() == 2 && hopper.getItem(0).getCount() == 4, "transfer without wool");
            check(command("counter disable") == 1 && !HopperCounter.isEnabled(), "counter disable");
        } finally {
            if (orb != null && !orb.isRemoved()) orb.discard();
            veto = false;
            clear();
            HopperBlockEntity.skipHopperEvents = skip;
            level.spigotConfig.hopperAmount = amount;
            CarpetCounterCommand.reset();
            config.enable = enabled;
            config.unlimitedSpeed = unlimited;
            HopperCounter.setEnabled(running);
            rules.set("hopperSuctionDisabled", false);
            rules.set("hopperNoItemCost", false);
            rules.set("hopperXpCounters", false);
            rules.set("carpets", false);
        }
    }

    private void placeCarpet(ServerPlayer player) {
        var held = new ItemStack(Items.CARPET.pick(DyeColor.RED));
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        held.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
    }
}
