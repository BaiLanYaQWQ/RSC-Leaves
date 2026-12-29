package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Silverfish;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;

final class PhaseFourResourceTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos = new BlockPos(6, 243, 6);
    private final AABB area = new AABB(pos).inflate(2);
    private boolean cancelMob, cancelDrop;
    private int mobs, drops;

    PhaseFourResourceTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void creature(CreatureSpawnEvent event) {
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.SILVERFISH_BLOCK) return;
        mobs++;
        if (cancelMob) event.setCancelled(true);
    }

    @EventHandler public void drop(ItemSpawnEvent event) {
        if (event.getEntity().getItemStack().getType() != org.bukkit.Material.GRAVEL) return;
        drops++;
        if (cancelDrop) event.setCancelled(true);
    }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && level.isFlat() && Bukkit.getOnlinePlayers().isEmpty(), "requires isolated server");
        check(level.getChunkIfLoaded(pos) != null && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.below()), "occupied resource fixture");
        check(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty() && level.getEntitiesOfClass(Silverfish.class, area).isEmpty(), "occupied area");
        var game = level.getGameRules();
        var oldDrops = game.get(GameRules.BLOCK_DROPS);
        var oldDifficulty = level.getDifficulty();
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            level.serverLevelData.setDifficulty(Difficulty.NORMAL);
            game.set(GameRules.BLOCK_DROPS, true, null);
            rules.set("silverFishDropGravel", false);
            infestation(ItemStack.EMPTY, 1, 0);
            rules.set("silverFishDropGravel", true);
            infestation(ItemStack.EMPTY, 1, 1);
            cancelMob = true;
            infestation(ItemStack.EMPTY, 1, 0);
            cancelMob = false;
            cancelDrop = true;
            infestation(ItemStack.EMPTY, 1, 1);
            cancelDrop = false;
            var pick = new ItemStack(Items.DIAMOND_PICKAXE);
            pick.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
            infestation(pick, 0, 0);
            game.set(GameRules.BLOCK_DROPS, false, null);
            infestation(ItemStack.EMPTY, 0, 0);
            rules.set("silverFishDropGravel", false);
            var biomes = level.registryAccess().lookupOrThrow(Registries.BIOME);
            var cold = biomes.getOrThrow(Biomes.SNOWY_PLAINS).value();
            var warm = biomes.getOrThrow(Biomes.DESERT).value();
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (boolean flag : new boolean[]{false, true, false}) {
                rules.set("disableWaterFreezes", flag);
                check(cold.shouldFreeze(level, pos) == !flag && cold.shouldFreeze(level, pos, false) == !flag, "cold freeze " + flag);
                check(!warm.shouldFreeze(level, pos), "hot freeze " + flag);
            }
        } finally {
            HandlerList.unregisterAll(this);
            cleanupEntities();
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            game.set(GameRules.BLOCK_DROPS, oldDrops, null);
            level.serverLevelData.setDifficulty(oldDifficulty);
        }
        Bukkit.getLogger().info("[PHASE4] PASS silverfish gravel, silk touch, drop rule, spawn vetoes and biome water freezing");
    }

    private void infestation(ItemStack tool, int expectedMobs, int expectedDrops) {
        mobs = drops = 0;
        Blocks.INFESTED_STONE.defaultBlockState().spawnAfterBreak(level, pos, tool, false);
        check(mobs == expectedMobs && drops == expectedDrops, "spawn events " + mobs + "/" + drops + " expected " + expectedMobs + "/" + expectedDrops);
        check(level.getEntitiesOfClass(Silverfish.class, area).size() == (cancelMob ? 0 : expectedMobs), "silverfish count");
        var items = level.getEntitiesOfClass(ItemEntity.class, area);
        check(items.size() == (cancelDrop ? 0 : expectedDrops), "drop count");
        for (var item : items) check(item.getItem().is(Items.GRAVEL) && item.getItem().getCount() == 1, "gravel stack");
        cleanupEntities();
    }

    private void cleanupEntities() {
        for (var entity : level.getEntitiesOfClass(Silverfish.class, area)) entity.discard();
        for (var item : level.getEntitiesOfClass(ItemEntity.class, area)) item.discard();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
