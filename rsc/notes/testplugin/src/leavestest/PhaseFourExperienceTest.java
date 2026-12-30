package leavestest;

import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExpEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerItemMendEvent;
import org.bukkit.inventory.EquipmentSlot;

/** Synchronous, isolated flat server only. PhaseOneTest restores the Carpet bindings. */
final class PhaseFourExperienceTest implements Listener {
    private static final String RANGE = "xpTrackingDistance";
    private static final String FURNACE = "disableFurnaceDropExperience";
    private static final String MENDING = "powerfulExpMending";
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private final AABB area;
    private ServerPlayer player;
    private ExperienceOrb orb;
    private boolean cancelTarget, cancelPickup, cancelMend;
    private int targets, forgotten, extractions, breaks, reward, mendEvents, cost, xp;
    private int override = -1;
    private EquipmentSlot slot;

    PhaseFourExperienceTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 48, (spawn.getBlockZ() & ~15) + 8);
        area = new AABB(pos).inflate(4);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        var original = level.getBlockState(pos);
        check(original.isAir() && orbs().isEmpty(), "occupied fixture");
        try {
            player = PhaseTwoPlayer.create(level, "XpFixture", pos);
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            tracking();
            furnaces();
            mending();
        } finally {
            HandlerList.unregisterAll(this);
            if (orb != null && !orb.isRemoved()) orb.discard();
            level.setBlock(pos, original, FLAGS);
            clearOrbs();
            PhaseTwoPlayer.remove(player);
        }
        Bukkit.getLogger().info("[PHASE4] PASS XP tracking, furnace extraction/removal, inventory mending and event overrides");
    }

    @EventHandler public void target(EntityTargetLivingEntityEvent event) {
        if (orb == null || event.getEntity() != orb.getBukkitEntity()) return;
        if (event.getTarget() == player.getBukkitEntity()) targets++;
        if (event.getTarget() == null) forgotten++;
        if (cancelTarget) event.setCancelled(true);
    }

    private double follow(double distance) {
        orb.setPos(player.getX() - distance, player.getY(), player.getZ());
        orb.setDeltaMovement(Vec3.ZERO);
        orb.tick();
        return orb.getDeltaMovement().x;
    }

    private void tracking() throws Exception {
        rules.set(RANGE, 8.0);
        orb = new ExperienceOrb(level, player.getX(), player.getY(), player.getZ(), 1);
        orb.setNoGravity(true);
        check(follow(10) == 0 && targets == 0, "vanilla radius");
        cancelTarget = true;
        check(follow(4) == 0 && targets == 1, "target cancellation");
        cancelTarget = false;
        double normal = follow(4);
        check(normal > 0 && targets == 2, "vanilla attraction");
        rules.set(RANGE, 16.0);
        check(follow(4) > normal && follow(10) > 0, "extended acceleration and retention");
        rules.set(RANGE, 0.0);
        check(follow(1) == 0 && forgotten == 1, "disabled tracking forgets previous target");
        check(follow(0) == 0 && targets == 2, "disabled tracking at player position");
        rules.set(RANGE, 0.001);
        follow(0);
        check(targets == 3 && orb.getDeltaMovement().lengthSqr() <= 0.01, "tiny radius near feet");
        rules.set(RANGE, 16.0);
        check(follow(14) > 0, "extended retention after reload");
        rules.set(RANGE, 8.0);
        check(follow(10) == 0 && forgotten == 2, "shrinking radius clears target");
        check(follow(10) == 0 && follow(4) == normal, "reset attraction");
        orb.discard();
    }

    @EventHandler public void experience(BlockExpEvent event) {
        var block = event.getBlock();
        if (block.getWorld() != level.getWorld() || block.getX() != pos.getX()
            || block.getY() != pos.getY() || block.getZ() != pos.getZ()) return;
        if (event instanceof FurnaceExtractEvent) extractions++;
        else breaks++;
        reward = event.getExpToDrop();
        event.setExpToDrop(5);
    }

    private java.util.List<ExperienceOrb> orbs() {
        return level.getEntitiesOfClass(ExperienceOrb.class, area);
    }

    private void clearOrbs() {
        for (var drop : orbs()) drop.discard();
    }

    private void furnaces() throws Exception {
        for (boolean disabled : new boolean[] {false, true}) {
            rules.set(FURNACE, disabled);
            for (var block : new Block[] {Blocks.FURNACE, Blocks.SMOKER, Blocks.BLAST_FURNACE}) {
                boolean smoker = block == Blocks.SMOKER;
                var input = new SingleRecipeInput(new ItemStack(smoker ? Items.BEEF : Items.RAW_IRON));
                var type = smoker ? RecipeType.SMOKING : block == Blocks.FURNACE ? RecipeType.SMELTING : RecipeType.BLASTING;
                var recipe = level.recipeAccess().getRecipeFor(type, input, level).orElseThrow();
                level.setBlock(pos, block.defaultBlockState(), FLAGS);
                var furnace = (AbstractFurnaceBlockEntity) level.getBlockEntity(pos);
                extractions = breaks = 0;
                furnace.recipesUsed.put(recipe.id(), 10);
                furnace.awardUsedRecipesAndPopExperience(player, new ItemStack(smoker ? Items.COOKED_BEEF : Items.IRON_INGOT), 10);
                check(extractions == 1 && breaks == 0 && furnace.recipesUsed.isEmpty(), "extraction metadata " + block);
                checkReward(disabled, "extract " + block);
                furnace.recipesUsed.put(recipe.id(), 10);
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                check(extractions == 1 && breaks == 1, "block removal event " + block);
                checkReward(disabled, "remove " + block);
            }
        }
        rules.set(FURNACE, false);
    }

    private void checkReward(boolean disabled, String action) {
        check(disabled ? reward == 0 : reward > 0, action + " event XP " + reward);
        int dropped = orbs().stream().mapToInt(drop -> drop.getValue() * drop.count).sum();
        check(dropped == (disabled ? 0 : 5), action + " plugin XP " + dropped);
        clearOrbs();
    }

    @EventHandler public void pickup(PlayerPickupExperienceEvent event) {
        if (event.getPlayer() == player.getBukkitEntity() && cancelPickup) event.setCancelled(true);
    }

    @EventHandler public void mend(PlayerItemMendEvent event) {
        if (event.getPlayer() != player.getBukkitEntity()) return;
        mendEvents++;
        slot = event.getSlot();
        cost += event.getConsumedExperience();
        if (cancelMend) event.setCancelled(true);
        if (override >= 0) event.setRepairAmount(override);
    }

    @EventHandler public void change(PlayerExpChangeEvent event) {
        if (event.getPlayer() == player.getBukkitEntity()) xp += event.getAmount();
    }

    private ItemStack tool(int index, int damage) {
        var tool = new ItemStack(Items.IRON_PICKAXE);
        tool.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MENDING), 1);
        tool.setDamageValue(damage);
        player.getInventory().setItem(index, tool);
        return tool;
    }

    private void collect(int value, int expected) {
        player.takeXpDelay = 0;
        int before = player.totalExperience;
        mendEvents = cost = xp = 0;
        orb = new ExperienceOrb(level, player.getX(), player.getY(), player.getZ(), value);
        orb.playerTouch(player);
        check(orb.isRemoved() != cancelPickup && xp == expected && player.totalExperience == before + expected,
            "pickup " + value + " expected " + expected + " remaining, got " + xp);
        if (!orb.isRemoved()) orb.discard();
    }

    private void mending() throws Exception {
        rules.set("xpNoCooldown", false);
        rules.set(MENDING, false);
        var inventory = player.getInventory();
        inventory.clearContent();
        var stored = tool(12, 8);
        collect(4, 4);
        check(stored.getDamageValue() == 8 && mendEvents == 0, "vanilla storage exclusion");
        rules.set(MENDING, true);
        cancelPickup = true;
        collect(4, 0);
        check(stored.getDamageValue() == 8 && mendEvents == 0, "pickup cancellation");
        cancelPickup = false;
        cancelMend = true;
        collect(4, 4);
        check(stored.getDamageValue() == 8 && mendEvents == 1, "mend cancellation");
        cancelMend = false;
        override = 2;
        collect(4, 3);
        check(stored.getDamageValue() == 6 && mendEvents == 1 && cost == 4, "plugin-adjusted repair");
        override = 0;
        collect(4, 4);
        check(stored.getDamageValue() == 6 && mendEvents == 1, "zero repair");
        override = -1;
        var offhand = tool(40, 4);
        var plain = new ItemStack(Items.IRON_PICKAXE);
        plain.setDamageValue(5);
        inventory.setItem(10, plain);
        collect(7, 2);
        check(stored.getDamageValue() == 0 && offhand.getDamageValue() == 0 && plain.getDamageValue() == 5
            && mendEvents == 2 && cost == 5, "shared inventory budget");
        offhand.setDamageValue(1);
        stored.setDamageValue(1);
        collect(1, 0);
        check(stored.getDamageValue() + offhand.getDamageValue() == 1 && mendEvents == 1 && cost == 1, "fractional XP");
        inventory.setItem(12, ItemStack.EMPTY);
        offhand.setDamageValue(4);
        rules.set("xpNoCooldown", true);
        collect(2, 0);
        check(offhand.getDamageValue() == 0 && slot == EquipmentSlot.OFF_HAND, "offhand event and instant pickup");
        rules.set("xpNoCooldown", false);
        rules.set(MENDING, false);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("experience: " + message);
    }
}
