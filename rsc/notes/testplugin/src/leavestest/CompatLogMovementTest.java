package leavestest;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.protocol.servux.PacketSplitter;

import java.util.concurrent.ThreadLocalRandom;

final class CompatLogMovementTest {
    private final PhaseOneTest rules;

    CompatLogMovementTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run(ServerPlayer player, BlockPos pos) throws Exception {
        player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 0, 0);
        movement(player);
        craft(player);
        wire(player.level(), pos.above(9).west(3));
        fragments();
        Bukkit.getLogger().info("[LOG-MOVEMENT] PASS five speed levels, dimension, reach, movement, elytra, native Ctrl+Q, Carpet wire and upload cleanup");
    }

    private void movement(ServerPlayer player) throws Exception {
        var checkMovement = ServerGamePacketListenerImpl.class.getDeclaredMethod("shouldCheckPlayerMovement", boolean.class);
        checkMovement.setAccessible(true);
        var speed = player.getSpeed();
        var initialChest = player.getItemBySlot(EquipmentSlot.CHEST);
        var near = player.blockPosition().east(26);
        var far = player.blockPosition().east(35);
        try {
            String[] values = {"Ⅰ", "Ⅱ", "Ⅲ", "Ⅳ", "Ⅴ"};
            rules.set("fasterMovementController", "overworld");
            for (int n = 0; n < values.length; n++) {
                rules.set("fasterMovement", values[n]);
                check(Math.abs(player.getSpeed() - (n + 2) / 10.0F) < 0.0001F, "speed " + values[n]);
            }
            rules.set("fasterMovementController", "nether");
            check(player.getSpeed() == speed, "other dimension");
            rules.set("fasterMovementController", "all");
            check(player.getSpeed() == 0.6F, "all dimensions");
            rules.set("fasterMovement", "VANILLA");
            check(player.getSpeed() == speed, "speed reset");
            rules.set("antiCheatDisabled", false);
            check(!player.isWithinBlockInteractionRange(near, 0) && !player.isWithinEntityInteractionRange(new AABB(near), 0), "default reach");
            rules.set("antiCheatDisabled", true);
            check(!(boolean) checkMovement.invoke(player.connection, false), "movement threshold");
            check(player.isWithinBlockInteractionRange(near, 0) && player.isWithinEntityInteractionRange(new AABB(near), 0), "extended reach");
            check(!player.isWithinBlockInteractionRange(far, 0) && !player.isWithinEntityInteractionRange(new AABB(far), 0), "limited reach");
            player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
            player.setOnGround(true);
            check(player.tryToStartFallFlying() && player.isFallFlying(), "elytra");
        } finally {
            player.stopFallFlying();
            player.setItemSlot(EquipmentSlot.CHEST, initialChest);
            rules.set("fasterMovementController", "all");
            rules.set("fasterMovement", "VANILLA");
            rules.set("antiCheatDisabled", false);
        }
    }

    private void craft(ServerPlayer player) {
        // 26.3 already loops over the result slot for Ctrl+Q. The upstream value is synchronization only.
        boolean previous = GeneralCompatConfig.ctrlQCraftingFix;
        var area = new AABB(player.blockPosition()).inflate(3);
        var menu = player.inventoryMenu;
        var grid = menu.getCraftSlots();
        var level = player.level();
        check(grid.isEmpty() && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "empty crafting fixture");
        try {
            for (boolean enabled : new boolean[]{false, true}) {
                GeneralCompatConfig.ctrlQCraftingFix = enabled;
                grid.setItem(0, new ItemStack(Items.OAK_LOG, 3));
                menu.slotsChanged(grid);
                check(menu.getSlot(0).getItem().is(Items.OAK_PLANKS), "crafting output");
                menu.clicked(0, 1, ContainerInput.THROW, player);
                var drops = level.getEntitiesOfClass(ItemEntity.class, area);
                int planks = drops.stream().map(ItemEntity::getItem).filter(s -> s.is(Items.OAK_PLANKS)).mapToInt(ItemStack::getCount).sum();
                check(grid.isEmpty() && !menu.getSlot(0).hasItem() && planks == 12, "Ctrl+Q " + enabled + " count " + planks);
                drops.forEach(ItemEntity::discard);
            }
        } finally {
            GeneralCompatConfig.ctrlQCraftingFix = previous;
            grid.clearContent();
            for (var item : level.getEntitiesOfClass(ItemEntity.class, area)) item.discard();
        }
    }

    private static final class RedstoneProbe implements Listener {
        private boolean carpet;

        @EventHandler
        public void changed(BlockRedstoneEvent event) {
            if (event.getNewCurrent() > 0 && !carpet) {
                carpet = StackWalker.getInstance().walk(frames ->
                        frames.anyMatch(frame -> frame.getClassName().endsWith(".CarpetRedstoneWireTurbo")));
            }
        }
    }

    private void wire(ServerLevel level, BlockPos start) throws Exception {
        var probe = new RedstoneProbe();
        for (int n = 0; n <= 6; n++) {
            check(level.isEmptyBlock(start.east(n)) && level.isEmptyBlock(start.east(n).below()), "empty wire fixture");
        }
        Bukkit.getPluginManager().registerEvents(probe, JavaPlugin.getProvidingPlugin(CompatLogTest.class));
        try {
            for (int n = 1; n <= 6; n++) {
                level.setBlock(start.east(n).below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(start.east(n), Blocks.REDSTONE_WIRE.defaultBlockState(), Block.UPDATE_ALL);
            }
            for (boolean enabled : new boolean[]{false, true, false}) {
                probe.carpet = false;
                rules.set("fastRedstoneDust", enabled);
                level.setBlock(start, Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
                for (int n = 1; n <= 6; n++) {
                    check(level.getBlockState(start.east(n)).getValue(RedstoneWireBlock.POWER) == 16 - n, "wire on " + n);
                }
                check(probe.carpet == enabled, "redstone event implementation " + enabled);
                level.setBlock(start, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                for (int n = 1; n <= 6; n++) {
                    check(level.getBlockState(start.east(n)).getValue(RedstoneWireBlock.POWER) == 0, "wire off " + n);
                }
            }
        } finally {
            HandlerList.unregisterAll(probe);
            rules.set("fastRedstoneDust", false);
            for (int n = 0; n <= 6; n++) {
                level.setBlock(start.east(n), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(start.east(n).below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }

    private void fragments() {
        var key = ThreadLocalRandom.current().nextLong();
        var part = new FriendlyByteBuf(Unpooled.buffer());
        try {
            part.writeVarInt(8);
            part.writeInt(3);
            check(PacketSplitter.receive(key, part) == null, "partial upload");
            PacketSplitter.discard(key);
            part.clear();
            part.writeVarInt(4);
            part.writeInt(7);
            var complete = PacketSplitter.receive(key, part);
            check(complete != null, "upload restart");
            try {
                PacketSplitter.discard(key);
                check(complete.readInt() == 7 && !complete.isReadable(), "completed buffer ownership");
            } finally {
                complete.release();
            }
        } finally {
            PacketSplitter.discard(key);
            part.release();
        }
    }

    private static void check(boolean result, String detail) {
        if (!result) throw new AssertionError("[LOG-MOVEMENT] " + detail);
    }
}
