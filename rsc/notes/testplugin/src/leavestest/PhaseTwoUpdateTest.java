package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.leavesmc.leaves.carpet.CarpetBlockUpdates;

import java.util.List;

/** Single-tick fixtures in the force-loaded spawn chunk of the isolated flat world. */
final class PhaseTwoUpdateTest implements Listener {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final ServerLevel level = server.overworld();
    private final BlockPos pos = new BlockPos(8, 140, 8);
    private final BlockPos sample = pos.west(3);
    private final AABB area = new AABB(pos).inflate(4);
    private ServerPlayer player;
    private boolean veto;
    private int placed, sequence;

    PhaseTwoUpdateTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void place(BlockPlaceEvent event) {
        if (player != null && event.getPlayer() == player.getBukkitEntity()) {
            placed++;
            if (veto) event.setCancelled(true);
        }
    }

    void run() throws Exception {
        for (var p : BlockPos.betweenClosed(sample.below(),pos.east().above())) check(level.getBlockState(p).isAir(), "space occupied: " + p);
        check(items().isEmpty(), "items in test space");
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            for (boolean updates : new boolean[]{false,true}) {
                rules.set("interactionUpdates", !updates);
                rules.set("fillUpdates", updates);
                commands(updates);
            }
            player = PhaseTwoPlayer.create(level, "P2Updates", pos);
            player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
            for (boolean updates : new boolean[]{false,true}) {
                rules.set("fillUpdates", !updates);
                rules.set("interactionUpdates", updates);
                interaction(updates);
                bucketAndDelayedBreak(updates);
            }
            rules.set("fillUpdates", true);
        } finally {
            HandlerList.unregisterAll(this);
            PhaseTwoPlayer.remove(player);
            for (var p : BlockPos.betweenClosed(sample.below(),pos.east().above())) put(p,Blocks.AIR);
            clearItems();
        }
        Bukkit.getLogger().info("[PHASE2C] PASS fill/setblock/clone/structure, strict, destroy drops, placement/break packets, water ticks, delayed barrel drops, event veto, nested scopes");
    }

    private void commands(boolean updates) throws Exception {
        for (String command : List.of("execute run setblock 8 140 8 redstone_block", "fill 8 140 8 8 140 8 redstone_block", "clone 5 140 8 5 140 8 8 140 8 replace move")) {
            fixture();
            put(sample, Blocks.REDSTONE_BLOCK);
            runCommand(command);
            lamp(updates,command);
            if (command.startsWith("clone")) check(level.getBlockState(sample).isAir(), "clone move source");
        }
        fixture();
        runCommand("setblock 8 140 8 redstone_block strict");
        lamp(false,"explicit strict");
        fixture();
        put(pos.east(),Blocks.STONE);
        runCommand("setblock 8 140 8 oak_fence");
        check(level.getBlockState(pos).getValue(FenceBlock.EAST) == updates, "fence neighbour shape");
        fixture();
        put(sample,Blocks.REDSTONE_BLOCK);
        var template = new StructureTemplate();
        template.fillFromWorld(level,sample,new Vec3i(1,1,1),false,List.of());
        put(sample,Blocks.STRUCTURE_BLOCK);
        var controller = (StructureBlockEntity)level.getBlockEntity(sample);
        controller.setStructurePos(pos.subtract(sample));
        var place = StructureBlockEntity.class.getDeclaredMethod("placeStructure",ServerLevel.class,StructureTemplate.class);
        place.setAccessible(true);
        place.invoke(controller,level,template);
        lamp(updates,"structure load");
        for (String cmd : List.of("setblock 8 140 8 air destroy", "fill 8 140 8 8 140 8 air destroy")) {
            fixture();
            put(pos,Blocks.BARREL);
            ((BarrelBlockEntity)level.getBlockEntity(pos)).setItem(0,new ItemStack(Items.DIAMOND,3));
            put(pos.above(),Blocks.TORCH);
            runCommand(cmd);
            check(level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null, "destroy barrel");
            check(level.getBlockState(pos.above()).isAir() == updates, "torch " + cmd);
            check(items().stream().filter(e -> e.getItem().is(Items.DIAMOND)).mapToInt(e -> e.getItem().getCount()).sum() == 3, "barrel drops " + cmd);
            clearItems();
        }
        fixture();
        level.setBlockAndUpdate(pos,Blocks.REDSTONE_BLOCK.defaultBlockState());
        lamp(true,"outside command");
    }

    private void interaction(boolean updates) {
        try (var outer = CarpetBlockUpdates.interaction()) {
            try (var inner = CarpetBlockUpdates.interaction()) {
                check(CarpetBlockUpdates.suppressed() != updates, "nested state");
                throw new IllegalStateException("test");
            } catch (IllegalStateException expected) {
                check(CarpetBlockUpdates.suppressed() != updates, "exception recovery");
            }
        }
        check(!CarpetBlockUpdates.suppressed(), "scope leak");
        fixture();
        put(pos.below(),Blocks.STONE);
        player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.REDSTONE_BLOCK));
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos),Direction.UP,pos.below(),false);
        int before = placed;
        veto = true;
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit,++sequence));
        check(placed == before + 1 && level.getBlockState(pos).isAir() && !CarpetBlockUpdates.suppressed(), "event rollback: placed=" + placed + " before=" + before + " state=" + level.getBlockState(pos));
        veto = false;
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit,++sequence));
        check(placed == before + 2, "place accepted");
        lamp(updates,"useItemOn packet");
        put(pos,Blocks.STONE);
        put(pos.above(),Blocks.TORCH);
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,pos,Direction.SOUTH,++sequence));
        check(level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir() == updates, "creative break");
        check(!CarpetBlockUpdates.suppressed(), "post packet state");
    }

    private void bucketAndDelayedBreak(boolean updates) throws Exception {
        fixture();
        // Use the air-use packet: BucketItem obtains its own target by ray tracing the stone below.
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
        player.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, ++sequence, 180, 39));
        check(level.getBlockState(pos).is(Blocks.WATER), "bucket target");
        check(level.getFluidTicks().hasScheduledTick(pos, Fluids.WATER) == updates, "water scheduled tick");
        check(!CarpetBlockUpdates.suppressed(), "bucket scope leak");
        put(pos, Blocks.BARREL);
        ((BarrelBlockEntity)level.getBlockEntity(pos)).setItem(0, new ItemStack(Items.DIAMOND, 3));
        put(pos.above(), Blocks.TORCH);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, Direction.SOUTH, ++sequence));
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, Direction.SOUTH, ++sequence));
        check(player.gameMode.hasDelayedDestroy && !CarpetBlockUpdates.suppressed(), "waiting for delayed dig");
        // Age only this player's dig, not the server clock. The actual removal happens from tick().
        var start = player.gameMode.getClass().getDeclaredField("delayedTickStart");
        start.setAccessible(true);
        start.setInt(player.gameMode, start.getInt(player.gameMode) - 1000);
        player.gameMode.tick();
        check(!player.gameMode.hasDelayedDestroy && level.getBlockState(pos).isAir(), "delayed barrel break");
        check(level.getBlockState(pos.above()).isAir() == updates, "delayed torch update");
        check(items().stream().filter(e -> e.getItem().is(Items.DIAMOND)).mapToInt(e -> e.getItem().getCount()).sum() == 3, "survival barrel contents");
        check(!CarpetBlockUpdates.suppressed(), "delayed scope leak");
        clearItems();
        player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
    }

    private void fixture() {
        put(pos.above(),Blocks.AIR);
        put(pos,Blocks.AIR);
        put(pos.east(),Blocks.REDSTONE_LAMP);
    }
    private void lamp(boolean lit, String label) {
        check(level.getBlockState(pos).is(Blocks.REDSTONE_BLOCK) && level.getBlockState(pos.east()).getValue(RedstoneLampBlock.LIT) == lit, label + " lit=" + lit);
    }
    private void runCommand(String command) throws Exception {
        server.getCommands().getDispatcher().execute(command,server.createCommandSourceStack().withSuppressedOutput());
        check(!CarpetBlockUpdates.suppressed(), "command leak");
    }
    private void put(BlockPos p, Block block) { level.setBlock(p,block.defaultBlockState(),Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS); }
    private List<ItemEntity> items() { return level.getEntitiesOfClass(ItemEntity.class,area); }
    private void clearItems() { items().forEach(ItemEntity::discard); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
