package leavestest;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.script.LeavesScriptHost;

import java.util.List;

final class PhaseThreeInventoryTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final CommandSourceStack console = server.createCommandSourceStack().withSuppressedOutput();
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    PhaseThreeInventoryTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        var level = server.overworld();
        check(Bukkit.isPrimaryThread() && level.isFlat() && Bukkit.getOnlinePlayers().isEmpty(), "requires isolated server");
        rules.set("commandScript", "true");
        rules.set("commandScriptACE", "ops");
        var pos = new BlockPos(8, 239, 8);
        var far = new BlockPos(12000000, 64, -12000000);
        check(level.getChunkIfLoaded(pos) != null && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.east()), "fixture occupied");
        check(level.getChunkIfLoaded(far) == null, "far chunk loaded");
        var chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
        try {
            level.setBlock(pos, chest.setValue(ChestBlock.TYPE, ChestType.LEFT), FLAGS);
            level.setBlock(pos.east(), chest.setValue(ChestBlock.TYPE, ChestType.RIGHT), FLAGS);
            var left = (RandomizableContainer) level.getBlockEntity(pos);
            var right = (RandomizableContainer) level.getBlockEntity(pos.east());
            expect("!inventory_has_items(8,239,8) && inventory_find([9,239,8])==0");
            right.setItem(0, new ItemStack(Items.APPLE, 3));
            left.setItem(26, new ItemStack(Items.STONE, 7));
            for (boolean optimize : List.of(true, false)) {
                rules.set("scriptsOptimization", optimize);
                for (String code : List.of(
                    "stack_limit('minecraft:stone')==64 && stack_limit('ender_pearl')==16 && stack_limit('wooden_axe')==1",
                    "stack_limit('stone[max_stack_size=12]')==12",
                    "length(item_list())>100 && length(item_tags())>1",
                    "item_tags('oak_log','logs') && !item_tags('dirt','logs') && length(item_tags('oak_log'))>0",
                    "length(item_list('minecraft:logs'))>0 && item_list('missing:tag')==null && item_tags('dirt','missing:tag')==null",
                    "get(crafting_remaining_item('milk_bucket'),0)=='bucket' && crafting_remaining_item('stone')==null",
                    "inventory_size(block(8,239,8))==54 && inventory_has_items([9,239,8]) && length(inventory_get(8,239,8))==54",
                    "inventory_find([8,239,8],'apple')==0 && inventory_find(9,239,8,'stone',-2)==53",
                    "inventory_find(8,239,8,null)==1 && inventory_find(9,239,8,'apple',1)==null",
                    "inventory_find(8,239,8,'apple',-55)==null && inventory_find(9,239,8,'apple',4294967296)==null",
                    "get(inventory_get([9,239,8],-1),1)==7 && get(inventory_get(block(8,239,8),0),0)=='apple'",
                    "inventory_get(8,239,8,-55)==null && inventory_get(8,239,8,54)==null && inventory_get(8,239,8,1)==null",
                    "inventory_size(8,240,8)==null && inventory_size(p)==null && inventory_size('Missing_123')==null",
                    "type(get(inventory_get(8,239,8,0),2))=='nbt'")) expect(code);
                for (String code : List.of("inventory_get(8,239,8,0,0)", "inventory_set(8,239,8,0,null)",
                    "inventory_remove(8,239,8,'apple',1)", "inventory_get(12000000,64,-12000000)", "stack_limit('stone trailing')",
                    "stack_limit('missing:item')", "inventory_size('enderchest')")) check(command(code) == 0, code);
            }
            check(level.getChunkIfLoaded(far) == null && right.getItem(0).getCount() == 3, "query modified world");
            var host = new LeavesScriptHost(null);
            LeavesScriptHost.execute(console, () -> host.run("global_stack=inventory_get(9,239,8,0)"));
            right.getItem(0).setCount(6);
            check(LeavesScriptHost.execute(console, () -> host.run("info=get(global_stack,2);"
                + "get(info,'id')=='minecraft:apple' && has(info,'count') && get(info,'count')==3 && get(info,'missing')==null"
                + " && !put(info,'count',1) && get(info,'count')==3 && get(inventory_get(9,239,8,0),1)==6")).getBoolean(), "NBT snapshot");
            left.clearContent();
            left.setLootTable(BuiltInLootTables.SIMPLE_DUNGEON, 1234L);
            expect("inventory_get(8,239,8)==null && inventory_has_items(9,239,8)==null && inventory_find(9,239,8)==null");
            check(left.getLootTable() == BuiltInLootTables.SIMPLE_DUNGEON && left.getLootTableSeed() == 1234L, "loot unpacked");
        } finally {
            for (var at : List.of(pos, pos.east())) {
                if (level.getBlockEntity(at) instanceof RandomizableContainer inventory) {
                    inventory.setLootTable(null);
                    inventory.clearContent();
                }
                level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
            }
            rules.set("scriptsOptimization", true);
        }
        Bukkit.getLogger().info("[PHASE3] PASS item registry, tags, crafting remainders, double chest ordering, NBT snapshots and untouched loot");
    }

    private void expect(String code) throws Exception {
        check(command("if(" + code + ",1,throw('condition'))") == 1, code);
    }

    private int command(String code) throws Exception {
        return server.getCommands().getDispatcher().execute("script run " + code, console);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
