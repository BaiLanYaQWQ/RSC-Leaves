package leavestest;

import io.papermc.paper.event.player.PlayerBedFailEnterEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;

/** Synchronous, isolated flat server with vanilla Overworld and Nether attributes. */
final class PhaseFourDimensionTest implements Listener {
    private static final String WATER = "netherWaterPlacement";
    private static final String CREATIVE = "creativeNetherWaterPlacement";
    private static final String PROTECT = "disableRespawnBlocksExplode";
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final Block BED = Blocks.BED.white();
    private final PhaseOneTest rules;
    private ServerLevel level;
    private ServerPlayer player;
    private BlockPos pos;
    private boolean vetoBucket, vetoBed, forceExplosion;
    private int empties, bedFailures, explosions;

    PhaseFourDimensionTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        var server = MinecraftServer.getServer();
        var nether = server.getLevel(Level.NETHER);
        check(Bukkit.isPrimaryThread() && server.overworld().isFlat() && server.getPlayerList().getPlayers().isEmpty()
            && nether != null, "isolated flat server with Nether required");
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            exercise(nether);
            exercise(server.overworld());
        } finally {
            HandlerList.unregisterAll(this);
        }
        Bukkit.getLogger().info("[PHASE4] PASS bucket evaporation, beds, respawn anchors and event overrides");
    }

    private void exercise(ServerLevel world) throws Exception {
        level = world;
        boolean nether = level.dimension().equals(Level.NETHER);
        pos = new BlockPos(8, level.getMaxY() - 16, 8);
        level.getChunk(0, 0);
        var original = level.getBlockState(pos);
        var other = level.getBlockState(pos.east());
        check(original.isAir() && other.isAir(), "dimension fixture occupied");
        try {
            player = PhaseTwoPlayer.create(level, "LeavesDimension", pos);
            rules.set(WATER, false);
            rules.set(CREATIVE, false);
            player.setGameMode(GameType.SURVIVAL);
            bucket(!nether);
            if (nether) {
                player.setGameMode(GameType.CREATIVE);
                bucket(false);
                rules.set(CREATIVE, true);
                bucket(true);
                player.setGameMode(GameType.SURVIVAL);
                bucket(false);
                rules.set(WATER, true);
                bucket(true);
                rules.set(CREATIVE, false);
                bucket(true);
                vetoBucket = true;
                bucket(false);
                vetoBucket = false;
                check(((BucketItem) Items.WATER_BUCKET).emptyContents(null, level, pos, null)
                    && level.isEmptyBlock(pos), "dispenser water must evaporate");
            }
            player.setGameMode(GameType.CREATIVE);
            if (nether) {
                netherBeds();
                anchor(true, true);
            } else {
                anchor(false, false);
                anchor(true, false);
                // A plugin can request an explosion on an otherwise safe bed after denying sleep.
                forceExplosion = true;
                bed(BED, false, true);
                check(player.getRespawnConfig() != null && player.getRespawnConfig().respawnData().pos().equals(pos.east()),
                    "ordinary bed should still set spawn");
            }
        } finally {
            try {
                PhaseTwoPlayer.remove(player);
            } finally {
                player = null;
                level.setBlock(pos, original, FLAGS);
                level.setBlock(pos.east(), other, FLAGS);
            }
        }
    }

    @EventHandler public void empty(PlayerBucketEmptyEvent event) {
        if (player == null || event.getPlayer() != player.getBukkitEntity()) return;
        empties++;
        if (vetoBucket) event.setCancelled(true);
    }

    @EventHandler public void enter(PlayerBedEnterEvent event) {
        if (forceExplosion && player != null && event.getPlayer() == player.getBukkitEntity()) event.setCancelled(true);
    }

    @EventHandler public void fail(PlayerBedFailEnterEvent event) {
        if (player == null || event.getPlayer() != player.getBukkitEntity()) return;
        bedFailures++;
        if (vetoBed) event.setCancelled(true);
        if (forceExplosion) event.setWillExplode(true);
    }

    @EventHandler public void explode(BlockExplodeEvent event) {
        if (event.getBlock().getWorld() != level.getWorld()) return;
        explosions++;
        event.setCancelled(true); // The source block has already been removed.
    }

    private void bucket(boolean placed) {
        empties = 0;
        var stack = new ItemStack(Items.WATER_BUCKET);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        boolean used = ((BucketItem) stack.getItem()).emptyContents(player, level, pos, null, Direction.UP, pos.below(),
            stack, InteractionHand.MAIN_HAND);
        check(empties == 1 && used != vetoBucket, "bucket event or cancellation");
        check(placed ? level.getBlockState(pos).is(Blocks.WATER) : level.isEmptyBlock(pos),
            "water placement in " + level.dimension() + " creative=" + player.isCreative() + " expected=" + placed);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
    }

    private void netherBeds() throws Exception {
        rules.set(PROTECT, false);
        vetoBed = true;
        bed(BED, false, true);
        vetoBed = false;
        bed(BED, true, true);
        rules.set(PROTECT, true);
        bed(BED, false, false);
        bed(Blocks.STRAW_BED, true, true);
    }

    private void bed(Block block, boolean destroyed, boolean failed) {
        var foot = block.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST).setValue(BedBlock.PART, BedPart.FOOT);
        var head = foot.setValue(BedBlock.PART, BedPart.HEAD);
        level.setBlock(pos, foot, FLAGS);
        check(use() == InteractionResult.CONSUME, "orphaned bed");
        level.setBlock(pos.east(), head, FLAGS);
        explosions = bedFailures = 0;
        check(use() == InteractionResult.SUCCESS_SERVER, "bed interaction " + block);
        check(bedFailures == (failed ? 1 : 0), "bed failure event " + block);
        check(explosions == (destroyed && block == BED ? 1 : 0), "bed explosion " + block);
        check(destroyed ? level.isEmptyBlock(pos) && level.isEmptyBlock(pos.east())
            : level.getBlockState(pos) == foot && level.getBlockState(pos.east()) == head, "bed halves " + block);
        if (!failed) {
            // Paper processes occupied exploding beds before the usual sleep-failure callback.
            level.setBlock(pos.east(), head.setValue(BedBlock.OCCUPIED, true), FLAGS);
            check(use() == InteractionResult.SUCCESS_SERVER && level.getBlockState(pos.east()).is(block)
                && explosions == 0 && bedFailures == 0, "occupied bed");
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        level.setBlock(pos.east(), Blocks.AIR.defaultBlockState(), FLAGS);
    }

    private void anchor(boolean protect, boolean valid) throws Exception {
        rules.set(PROTECT, protect);
        var anchor = Blocks.RESPAWN_ANCHOR.defaultBlockState();
        level.setBlock(pos, anchor, FLAGS);
        explosions = 0;
        check(use() == InteractionResult.PASS && level.getBlockState(pos) == anchor, "uncharged anchor");
        var charged = anchor.setValue(RespawnAnchorBlock.CHARGE, 2);
        level.setBlock(pos, charged, FLAGS);
        check(use() == InteractionResult.SUCCESS_SERVER, "charged anchor");
        check(protect ? explosions == 0 && level.getBlockState(pos) == charged
            : explosions == 1 && level.isEmptyBlock(pos), "anchor explosion");
        var spawn = player.getRespawnConfig();
        check(valid ? spawn != null && spawn.respawnData().pos().equals(pos) : spawn == null, "anchor spawn");
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
    }

    private InteractionResult use() {
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        return level.getBlockState(pos).useWithoutItem(level, player, hit);
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
