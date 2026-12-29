package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;

final class PhaseFourFoodTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos = new BlockPos(7, 215, 7);
    private final AABB region = new AABB(pos).inflate(2);
    private boolean veto, suppressDrops;
    private int changes;

    PhaseFourFoodTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void change(EntityChangeBlockEvent event) {
        if (event.getBlock().getType() != org.bukkit.Material.CAKE) return;
        changes++;
        if (veto) event.setCancelled(true);
    }

    @EventHandler public void breaking(BlockBreakEvent event) {
        if (event.getBlock().getType() != org.bukkit.Material.CAKE) return;
        if (suppressDrops) event.setDropItems(false);
        if (veto) event.setCancelled(true);
    }

    void run() throws Exception {
        check(level.isFlat() && Bukkit.getOnlinePlayers().isEmpty() && level.getChunkIfLoaded(pos) != null
            && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.below()) && level.getEntitiesOfClass(ItemEntity.class, region).isEmpty(), "food fixture");
        boolean drops = level.getGameRules().get(GameRules.BLOCK_DROPS);
        var player = PhaseTwoPlayer.create(level, "PhaseFood", pos);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            player.setGameMode(GameType.SURVIVAL);
            var food = player.getFoodData();
            food.setFoodLevel(20);
            food.setSaturation(5);
            player.setHealth(player.getMaxHealth() - 1);
            rules.set("healthNotFullCanEat", false);
            check(!player.canEat(false) && player.canEat(true), "full baseline");
            rules.set("healthNotFullCanEat", true);
            check(player.canEat(false), "hurt player");
            food.setSaturation(5.1F);
            check(!player.canEat(false), "saturation guard");
            food.setSaturation(0);
            player.setHealth(player.getMaxHealth() - 0.2F);
            check(!player.canEat(false), "health guard");
            food.setFoodLevel(15);
            check(player.canEat(false), "normal hunger");
            rules.set("healthNotFullCanEat", false);
            for (boolean disabled : new boolean[]{false,true}) {
                rules.set("noEnchantedGoldenAppleEating", disabled);
                for (var item : new net.minecraft.world.item.Item[]{Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE}) {
                    var stack = new ItemStack(item);
                    player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                    var result = stack.use(level, player, InteractionHand.MAIN_HAND);
                    boolean blocked = disabled && item == Items.ENCHANTED_GOLDEN_APPLE;
                    check((result == InteractionResult.FAIL) == blocked && player.isUsingItem() != blocked, "apple " + item + " " + disabled);
                    player.stopUsingItem();
                }
            }
            rules.set("noEnchantedGoldenAppleEating", false);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.getGameRules().set(GameRules.BLOCK_DROPS, true, null);
            var cake = Blocks.CAKE.defaultBlockState();
            for (boolean disable : new boolean[]{false,true}) {
                rules.set("noCakeEating", disable);
                for (boolean sneakOnly : new boolean[]{false,true}) {
                    rules.set("sneakToEatCake", sneakOnly);
                    for (boolean sneak : new boolean[]{false,true}) {
                        player.setShiftKeyDown(sneak);
                        boolean allowed = !disable && (!sneakOnly || sneak);
                        eat(player, cake, allowed);
                        eat(player, Blocks.CANDLE_CAKE.defaultBlockState(), allowed);
                    }
                }
            }
            rules.set("noCakeEating", false);
            rules.set("sneakToEatCake", false);
            veto = true;
            eat(player, cake, false);
            veto = false;
            rules.set("cakeBlockDropOnBreak", false);
            mine(player, cake, 0);
            rules.set("cakeBlockDropOnBreak", true);
            mine(player, cake, 1);
            mine(player, cake.setValue(CakeBlock.BITES, 1), 0);
            suppressDrops = true;
            mine(player, cake, 0);
            suppressDrops = false;
            veto = true;
            mine(player, cake, 0);
            veto = false;
            level.getGameRules().set(GameRules.BLOCK_DROPS, false, null);
            mine(player, cake, 0);
            level.getGameRules().set(GameRules.BLOCK_DROPS, true, null);
            player.setGameMode(GameType.CREATIVE);
            mine(player, cake, 0);
        } finally {
            HandlerList.unregisterAll(this);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            clearItems();
            level.getGameRules().set(GameRules.BLOCK_DROPS, drops, null);
            PhaseTwoPlayer.remove(player);
        }
        Bukkit.getLogger().info("[PHASE4] PASS hunger, apples, plain and candle cakes, break drops and event vetoes");
    }

    private void eat(ServerPlayer player, BlockState state, boolean allowed) {
        player.getFoodData().setFoodLevel(10);
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        changes = 0;
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var result = state.useWithoutItem(level, player, hit);
        check(result.consumesAction() == allowed && player.getFoodData().getFoodLevel() == (allowed ? 12 : 10), "cake consumption " + state + " " + allowed);
        check(level.getBlockState(pos) == (allowed ? Blocks.CAKE.defaultBlockState().setValue(CakeBlock.BITES,1) : state), "cake state");
        if (state.is(Blocks.CAKE)) check(changes == (allowed || veto ? 1 : 0), "cake event");
        clearItems();
    }

    private void mine(ServerPlayer player, BlockState state, int expected) {
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        player.gameMode.destroyBlock(pos);
        check(veto ? level.getBlockState(pos) == state : level.isEmptyBlock(pos), "cake break veto");
        var drops = level.getEntitiesOfClass(ItemEntity.class, region);
        check(drops.size() == expected && drops.stream().allMatch(e -> e.getItem().is(Items.CAKE) && e.getItem().getCount() == 1),
            "cake drops expected " + expected + " got " + drops.size());
        clearItems();
    }

    private void clearItems() { for (var e : level.getEntitiesOfClass(ItemEntity.class, region)) e.discard(); }
    private static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
}
