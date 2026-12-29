package leavestest;

import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundChangeGameModePacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.carpet.CarpetOrgFinder;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisProjectileVisualizer;
import org.leavesmc.leaves.protocol.CarpetLoggerProtocol;
import org.leavesmc.leaves.protocol.CarpetOrgHiddenPathProtocol;
import org.leavesmc.leaves.protocol.servux.PacketSplitter;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

final class CompatLogMovementTest {
    private final PhaseOneTest rules;

    CompatLogMovementTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run(ServerPlayer player, BlockPos pos) throws Exception {
        player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 0, 0);
        guards(player);
        pathPackets();
        movement(player);
        // The packet sink used for movement is untracked. Paper ignores inventory clicks from untracked players.
        var crafter = PhaseTwoPlayer.create(player.level(), "CtrlQProbe", pos);
        try {
            craft(crafter);
        } finally {
            PhaseTwoPlayer.remove(crafter);
        }
        wire(player.level(), pos.above(9).west(3));
        fragments();
        Bukkit.getLogger().info("[LOG-MOVEMENT] PASS F3+F4 permissions, fixed markers, path packets, five speed levels, dimension, reach, movement, elytra, native Ctrl+Q (both values, 2x2/3x3/stonecutter, Q, recipe change, buckets, CraftItemEvent veto), Carpet wire and upload cleanup");
    }

    private void guards(ServerPlayer player) throws Exception {
        var grant = player.getBukkitEntity().addAttachment(JavaPlugin.getProvidingPlugin(CompatLogTest.class), "minecraft.command.gamemode", true);
        var prior = player.gameMode.getGameModeForPlayer();
        var request = new ServerboundChangeGameModePacket(prior == GameType.CREATIVE ? GameType.SURVIVAL : GameType.CREATIVE);
        boolean opGuard = GeneralCompatConfig.opPlayerNoCheat;
        boolean adminGuard = GeneralCompatConfig.preventAdministratorCheat;
        try {
            rules.set("opPlayerNoCheat", false);
            rules.set("preventAdministratorCheat", false);
            for (String key : List.of("opPlayerNoCheat", "preventAdministratorCheat")) {
                rules.set(key, true);
                player.connection.handleChangeGameMode(request);
                check(player.gameMode.getGameModeForPlayer() == prior, "game mode switch " + key);
                rules.set(key, false);
            }
            player.connection.handleChangeGameMode(request);
            check(player.gameMode.getGameModeForPlayer() == request.mode(), "permitted game mode switch");
        } finally {
            if (grant != null) grant.remove();
            player.setGameMode(prior);
            rules.set("opPlayerNoCheat", opGuard);
            rules.set("preventAdministratorCheat", adminGuard);
        }
        var point = player.position().add(0, 2, 0);
        var marker = new Snowball(player.level(), point.x, point.y, point.z, new ItemStack(Items.SNOWBALL));
        try {
            marker.addTag(TisProjectileVisualizer.TAG);
            marker.move(MoverType.SELF, new Vec3(0.5, 0, 0));
            check(marker.position().equals(point), "stationary tagged projectile");
            marker.removeTag(TisProjectileVisualizer.TAG);
            marker.move(MoverType.SELF, new Vec3(0.5, 0, 0));
            check(!marker.position().equals(point), "ordinary projectile can move");
        } finally {
            marker.discard();
        }
    }

    private static void pathPackets() throws Exception {
        check(CarpetLoggerProtocol.loggerNames().contains("fakePlayerPathfinding") == CarpetOrgFinder.hidden(),
                "optional fake player path logger");
        var encode = CarpetOrgHiddenPathProtocol.class.getDeclaredMethod("encode", int.class, List.class);
        encode.setAccessible(true);
        var path = List.of(Vec3.ZERO, new Vec3(1, 0, 0), new Vec3(2, 0, 0), new Vec3(2, 1, 0));
        var payload = ByteBuffer.wrap((byte[]) encode.invoke(null, 21, path));
        check(payload.getInt() == 21 && payload.getInt() == 3, "compressed path header");
        for (int index : new int[]{0, 2, 3}) {
            check(new Vec3(payload.getDouble(), payload.getDouble(), payload.getDouble()).equals(path.get(index)),
                    "compressed path node " + index);
        }
        check(!payload.hasRemaining(), "compressed path length");
        payload = ByteBuffer.wrap((byte[]) encode.invoke(null, -1, List.of()));
        check(payload.getInt() == -1 && payload.getInt() == 0 && !payload.hasRemaining(), "clear path packet");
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

    private static final class CraftVeto implements Listener {
        private final ServerPlayer player;
        private int denied;

        CraftVeto(ServerPlayer player) {
            this.player = player;
        }

        @EventHandler
        public void cancel(CraftItemEvent event) {
            if (event.getWhoClicked() == player.getBukkitEntity() && event.getClick() == ClickType.CONTROL_DROP) {
                event.setCancelled(true);
                denied++;
            }
        }
    }

    private static void craft(ServerPlayer player) {
        boolean previous = GeneralCompatConfig.ctrlQCraftingFix;
        var area = new AABB(player.blockPosition()).inflate(3);
        var menu = player.inventoryMenu;
        var grid = menu.getCraftSlots();
        var level = player.level();
        check(player.containerMenu == menu && menu.getCarried().isEmpty() && grid.isEmpty()
                && !menu.getSlot(0).hasItem() && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "empty crafting fixture");
        try {
            for (boolean enabled : new boolean[]{false, true}) {
                GeneralCompatConfig.ctrlQCraftingFix = enabled;
                grid.setItem(0, new ItemStack(Items.OAK_LOG, 3));
                check(menu.getSlot(0).getItem().is(Items.OAK_PLANKS), "crafting output");
                var ctrlQ = new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(),
                        (short) 0, (byte) 1, ContainerInput.THROW, Int2ObjectMaps.emptyMap(), HashedStack.EMPTY);
                var veto = new CraftVeto(player);
                Bukkit.getPluginManager().registerEvents(veto, JavaPlugin.getProvidingPlugin(CompatLogTest.class));
                try {
                    player.connection.handleContainerClick(ctrlQ);
                    check(veto.denied == 1 && grid.getItem(0).getCount() == 3 && menu.getSlot(0).hasItem()
                            && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(),
                            "cancelled Ctrl+Q " + enabled + ", vetoes=" + veto.denied + ", input=" + grid.getItem(0)
                                    + ", result=" + menu.getSlot(0).getItem() + ", immobile=" + player.isImmobile());
                } finally {
                    HandlerList.unregisterAll(veto);
                }
                menu.clicked(0, 0, ContainerInput.THROW, player);
                check(grid.getItem(0).getCount() == 2, "Q takes one recipe");
                expectDrops(player, area, Items.OAK_PLANKS, 4);
                menu.clicked(0, 1, ContainerInput.THROW, player);
                check(grid.isEmpty() && !menu.getSlot(0).hasItem(), "2x2 Ctrl+Q " + enabled);
                expectDrops(player, area, Items.OAK_PLANKS, 8);

                // After two crafting tables the remaining vertical pair makes sticks.
                for (int i = 0; i < 4; i++) grid.setItem(i, new ItemStack(Items.OAK_PLANKS, i % 2 == 0 ? 3 : 2));
                check(menu.getSlot(0).getItem().is(Items.CRAFTING_TABLE), "initial table recipe");
                menu.clicked(0, 1, ContainerInput.THROW, player);
                check(menu.getSlot(0).getItem().is(Items.STICK) && menu.getSlot(0).getItem().getCount() == 4,
                        "stop at changed recipe " + enabled);
                expectDrops(player, area, Items.CRAFTING_TABLE, 2);
                menu.clicked(0, 1, ContainerInput.THROW, player);
                check(grid.isEmpty() && !menu.getSlot(0).hasItem(), "second recipe");
                expectDrops(player, area, Items.STICK, 4);

                workbench(player, area);
                stonecutter(player, area);
            }
        } finally {
            GeneralCompatConfig.ctrlQCraftingFix = previous;
            grid.clearContent();
            grid.setCurrentRecipe(null);
            menu.resultSlots.clearContent();
            for (var item : level.getEntitiesOfClass(ItemEntity.class, area)) item.discard();
        }
    }

    private static void workbench(ServerPlayer player, AABB area) {
        var menu = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(player.level(), player.blockPosition()));
        var grid = menu.craftSlots;
        for (int i = 0; i < 9; i++) grid.setItem(i, new ItemStack(Items.IRON_INGOT, 3));
        check(menu.getSlot(0).getItem().is(Items.IRON_BLOCK), "3x3 crafting output");
        menu.clicked(0, 1, ContainerInput.THROW, player);
        check(grid.isEmpty() && !menu.getSlot(0).hasItem(), "3x3 Ctrl+Q");
        expectDrops(player, area, Items.IRON_BLOCK, 3);

        var cake = List.of(Items.MILK_BUCKET, Items.MILK_BUCKET, Items.MILK_BUCKET,
                Items.SUGAR, Items.EGG, Items.SUGAR, Items.WHEAT, Items.WHEAT, Items.WHEAT);
        for (int i = 0; i < cake.size(); i++) grid.setItem(i, new ItemStack(cake.get(i)));
        check(menu.getSlot(0).getItem().is(Items.CAKE), "cake recipe");
        menu.clicked(0, 1, ContainerInput.THROW, player);
        check(!menu.getSlot(0).hasItem(), "cake result cleared");
        for (int i = 0; i < 9; i++) {
            var stack = grid.getItem(i);
            check(i < 3 ? stack.is(Items.BUCKET) && stack.getCount() == 1 : stack.isEmpty(), "cake remainder " + i);
        }
        expectDrops(player, area, Items.CAKE, 1);
    }

    private static void stonecutter(ServerPlayer player, AABB area) {
        var menu = new StonecutterMenu(2, player.getInventory());
        menu.getSlot(0).set(new ItemStack(Items.STONE, 3));
        for (int i = 0; i < menu.getNumberOfVisibleRecipes(); i++) {
            if (menu.clickMenuButton(player, i) && menu.getSlot(1).getItem().is(Items.STONE_SLAB)) break;
        }
        check(menu.getSlot(1).getItem().is(Items.STONE_SLAB), "stone slab recipe");
        menu.clicked(1, 1, ContainerInput.THROW, player);
        check(!menu.getSlot(0).hasItem() && !menu.getSlot(1).hasItem(), "stonecutter Ctrl+Q");
        expectDrops(player, area, Items.STONE_SLAB, 6);
    }

    private static void expectDrops(ServerPlayer player, AABB area, Item expected, int total) {
        var drops = player.level().getEntitiesOfClass(ItemEntity.class, area);
        int count = drops.stream().map(ItemEntity::getItem).mapToInt(ItemStack::getCount).sum();
        check(count == total && drops.stream().allMatch(item -> item.getItem().is(expected)),
                "expected " + total + " " + expected + ", got " + count + " items, Ctrl+Q " + GeneralCompatConfig.ctrlQCraftingFix);
        drops.forEach(ItemEntity::discard);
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
