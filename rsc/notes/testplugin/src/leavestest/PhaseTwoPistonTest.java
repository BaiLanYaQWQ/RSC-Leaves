package leavestest;

import io.papermc.paper.event.block.BlockBreakBlockEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.block.BlockFace;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPistonEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.persistence.PersistentDataType;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.List;

/** Synchronous, isolated flat-world fixture. No server clock advance or global event queue drain. */
final class PhaseTwoPistonTest implements Listener {
    private static final BlockPos BASE = new BlockPos(5, 165, 6);
    private static final int LAST = 5; // Four pushed blocks plus their final destination.
    private static final AABB AREA = new AABB(BASE).minmax(new AABB(BASE.east(LAST))).inflate(2);
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
    private static final BlockState BARREL = Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP);
    private static final int FIRST = 7, SECOND = 19;
    private enum Action { ALLOW, CANCEL, REPLACE_SOURCE, FILL_TARGET, SAME_TYPE, EDIT, DISABLE, DURING_BREAK }

    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final NamespacedKey key = new NamespacedKey(TestPlugin.getPlugin(TestPlugin.class), "piston_payload");
    private String scenario = "preflight";
    private Action action;
    private boolean extending, broke;
    private int expectedBlocks, events;
    private AssertionError listenerFailure;

    PhaseTwoPistonTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && level.isFlat() && level.getWorld().isChunkLoaded(0, 0), "requires loaded flat spawn chunk");
        for (var p : BlockPos.betweenClosed(BASE.offset(-2, -2, -2), BASE.offset(LAST + 2, 2, 2))) {
            check(level.getBlockState(p).isAir() && level.getBlockEntity(p) == null, "occupied: " + p);
        }
        check(level.getEntities(null, AREA).isEmpty(), "entities in test space");
        boolean movable = GeneralCompatConfig.movableBlockEntities;
        int limit = GeneralCompatConfig.pushLimit;
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            rules.set("pushLimit", 12);
            rules.set("movableBlockEntities", false);
            setup("disabled: ordinary push", false);
            put(1, Blocks.STONE);
            extend(1);
            layout(Blocks.PISTON, Blocks.PISTON_HEAD, Blocks.STONE);

            setup("disabled: barrel", false);
            barrel(1, FIRST);
            check(!fire(true, Action.ALLOW, 0), "accepted barrel");
            layout(Blocks.PISTON, Blocks.BARREL);
            payload(1, FIRST);
            scenario = "enabled: same barrel";
            rules.set("movableBlockEntities", true);
            extend(1);
            layout(Blocks.PISTON, Blocks.PISTON_HEAD, Blocks.BARREL);
            payload(2, FIRST);

            mixedLine();
            blacklist();
            extraCases();
            for (Action test : List.of(Action.ALLOW, Action.CANCEL, Action.REPLACE_SOURCE, Action.FILL_TARGET)) {
                if (test != Action.ALLOW) extendConflict(test);
                stickyPull(test);
            }
        } finally {
            try {
                HandlerList.unregisterAll(this);
                clear();
            } finally {
                GeneralCompatConfig.movableBlockEntities = movable;
                GeneralCompatConfig.pushLimit = limit;
            }
        }
        Bukkit.getLogger().info("[PHASE2D] PASS movableBlockEntities toggle, payloads, mixed pushLimit, blacklist, furnace, sticky pull, piston vetoes, inventory edits, same-type and BlockBreakBlockEvent replacements");
    }

    private void extraCases() throws Exception {
        float hardness = GeneralCompatConfig.setBedrockHardness;
        try {
            rules.set("setBedrockHardness", 1);
            for (var block : List.of(Blocks.BEDROCK, Blocks.COMMAND_BLOCK, Blocks.TRIAL_SPAWNER, Blocks.VAULT)) {
                check(!PistonBaseBlock.isPushable(block.defaultBlockState(), level, BASE.east(), Direction.EAST, true, Direction.EAST),
                    "unprotected " + block);
            }
        } finally { GeneralCompatConfig.setBedrockHardness = hardness; }

        setup("furnace", false);
        put(1, Blocks.FURNACE);
        var oven = (FurnaceBlockEntity) level.getBlockEntity(BASE.east());
        oven.setItem(0, new ItemStack(Items.IRON_ORE, 8));
        oven.setItem(1, new ItemStack(Items.COAL, 4));
        oven.litTimeRemaining = 250;
        oven.cookingTimer = 17;
        oven.cookingTotalTime = 100;
        oven.cookSpeedMultiplier = 2;
        extend(1);
        var landed = (FurnaceBlockEntity) level.getBlockEntity(BASE.east(2));
        check(landed.litTimeRemaining == 250 && landed.cookingTimer == 17 && landed.cookingTotalTime == 100
            && landed.cookSpeedMultiplier == 2 && landed.getItem(0).getCount() == 8 && landed.getItem(1).getCount() == 4,
            "lost fuel or cooking progress");

        for (Action edit : List.of(Action.SAME_TYPE, Action.EDIT, Action.DISABLE, Action.DURING_BREAK)) {
            setup("listener " + edit, false);
            barrel(1, FIRST);
            if (edit == Action.DURING_BREAK) put(2, Blocks.TORCH);
            boolean moved = fire(true, edit, edit == Action.DURING_BREAK ? 2 : 1);
            check(moved == (edit == Action.EDIT), "event accepted=" + moved);
            if (edit == Action.DISABLE) rules.set("movableBlockEntities", true);
            if (edit == Action.DURING_BREAK) check(broke, "no break callback");
            if (moved) {
                settle();
                layout(Blocks.PISTON, Blocks.PISTON_HEAD, Blocks.BARREL);
                payload(2, SECOND);
            } else {
                layout(Blocks.PISTON, Blocks.BARREL);
                payload(1, edit == Action.DISABLE ? FIRST : SECOND);
            }
        }
    }

    @EventHandler public void breakEvent(BlockBreakBlockEvent event) {
        if (action != Action.DURING_BREAK || !event.getSource().equals(level.getWorld().getBlockAt(BASE.getX(), BASE.getY(), BASE.getZ()))) return;
        broke = true;
        event.getDrops().clear();
        put(1, Blocks.AIR);
        barrel(1, SECOND);
    }

    private void mixedLine() throws Exception {
        setup("mixed line: over limit", false);
        put(1, Blocks.STONE);
        barrel(2, FIRST);
        barrel(3, SECOND);
        put(4, Blocks.GOLD_BLOCK);
        rules.set("pushLimit", 3);
        check(!fire(true, Action.ALLOW, 0), "pushed four at limit three");
        layout(Blocks.PISTON, Blocks.STONE, Blocks.BARREL, Blocks.BARREL, Blocks.GOLD_BLOCK);
        payload(2, FIRST);
        payload(3, SECOND);
        scenario = "mixed line: exact limit";
        rules.set("pushLimit", 4);
        extend(4);
        layout(Blocks.PISTON, Blocks.PISTON_HEAD, Blocks.STONE, Blocks.BARREL, Blocks.BARREL, Blocks.GOLD_BLOCK);
        payload(3, FIRST);
        payload(4, SECOND);
    }

    private void blacklist() {
        for (var block : List.of(Blocks.ENDER_CHEST, Blocks.ENCHANTING_TABLE, Blocks.SPAWNER,
                Blocks.SCULK_SENSOR, Blocks.CALIBRATED_SCULK_SENSOR)) {
            setup("blacklist: " + block, false);
            barrel(1, FIRST);
            put(2, block);
            var original = level.getBlockEntity(BASE.east(2));
            check(original != null && !fire(true, Action.ALLOW, 0), "did not stop the line");
            layout(Blocks.PISTON, Blocks.BARREL, block);
            payload(1, FIRST);
            check(level.getBlockEntity(BASE.east(2)) == original && !original.isRemoved(), "detached blocked entity");
        }
        // Do not install portals or synthetic in-flight entities in the test world.
        for (var block : List.of(Blocks.END_GATEWAY, Blocks.END_PORTAL, Blocks.MOVING_PISTON)) {
            scenario = "blacklist: " + block;
            check(!PistonBaseBlock.isPushable(block.defaultBlockState(), level, BASE.east(), Direction.EAST, true, Direction.EAST),
                "pushable: " + block);
        }
    }

    private void extendConflict(Action test) {
        setup("extend: " + test, false);
        barrel(1, FIRST);
        check(!fire(true, test, 1), "accepted veto or stale extension");
        if (test == Action.REPLACE_SOURCE) {
            layout(Blocks.PISTON, Blocks.ENDER_CHEST);
            replacement(1);
        } else {
            layout(Blocks.PISTON, Blocks.BARREL, test == Action.FILL_TARGET ? Blocks.BARREL : Blocks.AIR);
            payload(1, FIRST);
            if (test == Action.FILL_TARGET) payload(2, SECOND);
        }
    }

    private void stickyPull(Action test) {
        setup("sticky: " + test, true);
        barrel(1, FIRST);
        extend(1);
        layout(Blocks.STICKY_PISTON, Blocks.PISTON_HEAD, Blocks.BARREL);
        payload(2, FIRST);
        // Paper starts retracting the base before moveBlocks fires the pull event. The
        // outer return value alone does not say whether the barrel was actually pulled.
        boolean accepted = fire(false, test, 1);
        if (test == Action.ALLOW) {
            check(accepted, "retraction rejected");
            moving(1, Blocks.BARREL, false);
        }
        settle();
        if (test == Action.ALLOW) {
            layout(Blocks.STICKY_PISTON, Blocks.BARREL);
            payload(1, FIRST);
        } else if (test == Action.FILL_TARGET) {
            layout(Blocks.STICKY_PISTON, Blocks.BARREL, Blocks.BARREL);
            payload(1, SECOND);
            payload(2, FIRST);
        } else {
            Block arm = state(0).getValue(PistonBaseBlock.EXTENDED) ? Blocks.PISTON_HEAD : Blocks.AIR;
            layout(Blocks.STICKY_PISTON, arm, test == Action.CANCEL ? Blocks.BARREL : Blocks.ENDER_CHEST);
            if (test == Action.CANCEL) payload(2, FIRST);
            else replacement(2);
        }
    }

    private void extend(int count) {
        check(fire(true, Action.ALLOW, count), "extension rejected");
        moving(1, Blocks.PISTON_HEAD, true);
        for (int i = 2; i <= count + 1; i++) moving(i, null, true);
        settle();
    }

    private boolean fire(boolean extend, Action mode, int count) {
        extending = extend;
        action = mode;
        expectedBlocks = count;
        events = 0;
        listenerFailure = null;
        put(-1, extend ? Blocks.REDSTONE_BLOCK : Blocks.AIR);
        int id = extend ? PistonBaseBlock.TRIGGER_EXTEND : PistonBaseBlock.TRIGGER_CONTRACT;
        boolean result = state(0).triggerEvent(level, BASE, id, Direction.EAST.get3DDataValue());
        if (listenerFailure != null) throw listenerFailure;
        check(events == (count == 0 ? 0 : 1), "Bukkit event count=" + events + ", expected moved blocks=" + count);
        noDrops();
        return result;
    }

    @EventHandler public void extendEvent(BlockPistonExtendEvent event) { observe(event, event.getBlocks()); }
    @EventHandler public void retractEvent(BlockPistonRetractEvent event) { observe(event, event.getBlocks()); }

    private void observe(BlockPistonEvent event, List<org.bukkit.block.Block> blocks) {
        if (!event.getBlock().equals(level.getWorld().getBlockAt(BASE.getX(), BASE.getY(), BASE.getZ()))) return;
        events++;
        try {
            check((event instanceof BlockPistonExtendEvent) == extending && !event.isCancelled(), "wrong or pre-cancelled event");
            check(event.getDirection() == (extending ? BlockFace.EAST : BlockFace.WEST), "event direction");
            check(blocks.size() == expectedBlocks, "event block count=" + blocks.size());
            int source = extending ? 1 : 2;
            for (int i = 0; i < blocks.size(); i++) {
                var p = BASE.east(source + i);
                check(blocks.get(i).equals(level.getWorld().getBlockAt(p.getX(), p.getY(), p.getZ())), "event order at " + i);
            }
            if (action != Action.ALLOW) payload(source, FIRST); // Still attached while plugins decide.
            switch (action) {
                case ALLOW, DURING_BREAK -> { }
                case SAME_TYPE -> { put(source, Blocks.AIR); barrel(source, SECOND); }
                case EDIT -> barrel(source, SECOND);
                case DISABLE -> GeneralCompatConfig.movableBlockEntities = false;
                case CANCEL -> event.setCancelled(true);
                case REPLACE_SOURCE -> {
                    // A plugin replaces the source, without cancelling. Do not carry stale data over it.
                    put(source, Blocks.ENDER_CHEST);
                    level.getBlockEntity(BASE.east(source)).persistentDataContainer.set(key, PersistentDataType.STRING, "plugin");
                }
                case FILL_TARGET -> barrel(extending ? 2 : 1, SECOND);
            }
        } catch (AssertionError | RuntimeException failure) {
            // Bukkit logs listener exceptions instead of throwing them to triggerEvent's caller.
            listenerFailure = new AssertionError(scenario + ": listener", failure);
            event.setCancelled(true);
        }
    }

    private void moving(int i, Block expected, boolean extend) {
        check(state(i).is(Blocks.MOVING_PISTON) && level.getBlockEntity(BASE.east(i)) instanceof PistonMovingBlockEntity mover
            && mover.isExtending() == extend && (expected == null || mover.getMovedState().is(expected)), "not moving at " + i);
    }

    private void settle() {
        // Two half-steps, then completion. Tick all live movers once per round, including the base/head.
        for (int tick = 0; tick < 3; tick++) {
            for (int i = 0; i <= LAST; i++) {
                var p = BASE.east(i);
                if (level.getChunkAt(p).getBlockEntities().get(p) instanceof PistonMovingBlockEntity mover) {
                    PistonMovingBlockEntity.tick(level, p, state(i), mover);
                }
            }
            noDrops();
        }
    }

    private void barrel(int i, int marker) {
        var p = BASE.east(i);
        level.setBlock(p, BARREL, QUIET);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(p);
        barrel.name = Component.literal("barrel-" + marker);
        barrel.persistentDataContainer.set(key, PersistentDataType.INTEGER, marker);
        barrel.setItem(0, new ItemStack(Items.DIAMOND, marker));
        barrel.setItem(26, new ItemStack(Items.EMERALD, 30 - marker));
        barrel.setChanged();
    }

    private void payload(int i, int marker) {
        var p = BASE.east(i);
        var entity = level.getChunkAt(p).getBlockEntities().get(p);
        check(state(i) == BARREL && entity instanceof BarrelBlockEntity && !entity.isRemoved() && entity.getLevel() == level
            && entity.getBlockPos().equals(p) && entity.getBlockState() == BARREL, "barrel registration/state at " + i);
        var barrel = (BarrelBlockEntity) entity;
        check(Component.literal("barrel-" + marker).equals(barrel.getCustomName()), "name at " + i);
        check(Integer.valueOf(marker).equals(barrel.persistentDataContainer.get(key, PersistentDataType.INTEGER)), "PDC at " + i);
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) {
            var stack = barrel.getItem(slot);
            check(switch (slot) {
                case 0 -> stack.is(Items.DIAMOND) && stack.getCount() == marker;
                case 26 -> stack.is(Items.EMERALD) && stack.getCount() == 30 - marker;
                default -> stack.isEmpty();
            }, "barrel " + i + " slot " + slot + ": " + stack);
        }
    }

    private void replacement(int i) {
        var entity = level.getBlockEntity(BASE.east(i));
        check(entity != null && !entity.isRemoved() && "plugin".equals(entity.persistentDataContainer.get(key, PersistentDataType.STRING)),
            "lost plugin replacement at " + i);
    }

    private void layout(Block... expected) {
        for (int i = 0; i <= LAST; i++) {
            Block block = i < expected.length ? expected[i] : Blocks.AIR;
            check(state(i).is(block), "at " + i + " expected " + block + ", got " + state(i));
            check(state(i).hasBlockEntity() == (level.getChunkAt(BASE).getBlockEntities().get(BASE.east(i)) != null), "entity mismatch at " + i);
        }
        check(state(0).getValue(PistonBaseBlock.EXTENDED) == state(1).is(Blocks.PISTON_HEAD), "base/head mismatch");
        noDrops();
    }

    private void setup(String label, boolean sticky) {
        clear();
        scenario = label;
        var block = sticky ? Blocks.STICKY_PISTON : Blocks.PISTON;
        level.setBlock(BASE, block.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST), QUIET);
    }

    private BlockState state(int i) { return level.getBlockState(BASE.east(i)); }
    private void put(int i, Block block) { level.setBlock(BASE.east(i), block.defaultBlockState(), QUIET); }
    private void noDrops() { check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected item drops"); }

    private void clear() {
        // Remove the base before its head. Limit both block and queued event cleanup to this test line.
        for (int i = -1; i <= LAST; i++) put(i, Blocks.AIR);
        level.clearBlockEvents(BoundingBox.fromCorners(BASE.west(), BASE.east(LAST)));
        level.getEntitiesOfClass(ItemEntity.class, AREA).forEach(ItemEntity::discard);
    }

    private void check(boolean ok, String message) {
        if (!ok) throw new AssertionError("piston " + scenario + ": " + message);
    }
}
