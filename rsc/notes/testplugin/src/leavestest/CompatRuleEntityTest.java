package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.gossip.GossipContainer;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityTameEvent;
import org.leavesmc.leaves.LeavesConfig;

/** Extra gameplay cases. The parent plugin restores the temporary settings between cases. */
final class CompatRuleEntityTest implements Listener {
    private final ServerLevel level;
    private final ServerPlayer player;
    private final BiConsumer<String, Object> rule;
    private boolean cancelTame;
    private int attempts;

    CompatRuleEntityTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        this.player = player;
        this.level = player.level();
        this.rule = rule;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    void enchantments() {
        var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var knockback = registry.getOrThrow(Enchantments.KNOCKBACK);
        var pos = player.blockPosition().west();
        level.setBlockAndUpdate(pos, Blocks.ANVIL.defaultBlockState());
        for (boolean enabled : List.of(false, true, false)) {
            rule.accept("knockbackStick", enabled);
            var menu = new AnvilMenu(15, player.getInventory(), ContainerLevelAccess.create(level, pos));
            var book = new ItemStack(Items.ENCHANTED_BOOK);
            book.enchant(knockback, 2);
            menu.getSlot(0).set(new ItemStack(Items.STICK));
            menu.getSlot(1).set(book);
            var result = menu.getSlot(2).getItem();
            check(enabled ? result.is(Items.STICK) && EnchantmentHelper.getItemEnchantmentLevel(knockback, result) == 2
                : result.isEmpty(), "knockback stick " + enabled + " result=" + result);
        }

        var helmet = new ItemStack(Items.IRON_HELMET);
        helmet.enchant(registry.getOrThrow(Enchantments.BINDING_CURSE), 1);
        helmet.enchant(registry.getOrThrow(Enchantments.VANISHING_CURSE), 1);
        for (boolean enabled : List.of(false, true, false)) {
            rule.accept("bindingCurseInvalidation", enabled);
            check(EnchantmentHelper.has(helmet, EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE) != enabled
                && EnchantmentHelper.has(helmet, EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP), "curse separation " + enabled);
        }

        var item = new ItemStack(Items.COAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, item);
        var source = player.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER).withSuppressedOutput();
        for (boolean enabled : List.of(false, true, false)) {
            rule.accept("enchantCommandNoRestriction", enabled);
            boolean applied;
            try {
                applied = level.getServer().getCommands().getDispatcher().execute("enchant @s knockback 9", source) == 1;
            } catch (CommandSyntaxException rejected) {
                applied = false;
            }
            check(applied == enabled, "enchant command permission " + enabled);
        }
        check(EnchantmentHelper.getItemEnchantmentLevel(knockback, item) == 9, "unrestricted /enchant did not edit coal");
        Bukkit.getLogger().info("[ACTIONS] PASS knockback stick, curse isolation and unrestricted /enchant");
    }

    void trident() {
        var trident = new ItemStack(Items.TRIDENT);
        trident.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.RIPTIDE), 1);
        var hand = InteractionHand.MAIN_HAND;
        player.setItemInHand(hand, trident);
        player.setDeltaMovement(Vec3.ZERO);
        check(!player.isInWaterOrRain() && !player.isInLava(), "dry trident fixture");
        rule.accept("riptideIgnoreConditions", false);
        check(!trident.use(level, player, hand).consumesAction() && !player.isUsingItem(), "dry vanilla Riptide");
        rule.accept("riptideIgnoreConditions", true);
        check(trident.use(level, player, hand).consumesAction() && player.isUsingItem(), "dry Riptide charge");
        try {
            check(Items.TRIDENT.releaseUsing(trident, level, player, trident.getUseDuration(player) - 20)
                && player.isAutoSpinAttack() && player.getDeltaMovement().lengthSqr() > .5, "dry Riptide launch");
        } finally {
            player.stopUsingItem();
            player.setDeltaMovement(Vec3.ZERO);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS dry Riptide start, launch and actual motion");
    }

    void beacon() {
        var pos = player.blockPosition().east(9);
        var beacon = new BeaconBlockEntity(pos, Blocks.BEACON.defaultBlockState());
        beacon.setEffectRange(5);
        check(!inRange(beacon), "vanilla beacon horizontal limit");
        rule.accept("beaconRangeExpand", 6);
        check(inRange(beacon), "extended beacon horizontal range");
        rule.accept("beaconRangeExpand", -4);
        check(!inRange(beacon), "reduced beacon horizontal range");
        rule.accept("beaconRangeExpand", 0);
        player.snapTo(pos.getX() + .5, pos.getY() - 16, pos.getZ() + .5, 0, 0);
        check(!inRange(beacon), "vanilla beacon below base");
        rule.accept("beaconWorldHeight", true);
        check(inRange(beacon), "height-expanded beacon");
        player.setGameMode(GameType.SPECTATOR);
        check(!inRange(beacon), "spectator beacon");
        Bukkit.getLogger().info("[ACTIONS] PASS horizontal beacon expansion, height and spectator exclusion");
    }

    private boolean inRange(BeaconBlockEntity beacon) {
        return BeaconBlockEntity.getHumansInRange(level, beacon.getBlockPos(), 4, beacon).contains(player);
    }

    @EventHandler public void tame(EntityTameEvent event) {
        if (event.getOwner() != player.getBukkitEntity()) return;
        attempts++;
        if (cancelTame) event.setCancelled(true);
    }

    void taming() {
        boolean vanilla = LeavesConfig.modify.useVanillaRandom;
        Wolf wolf;
        try {
            // A private RNG allows us to replay a failed roll without modifying Paper's shared RNG.
            LeavesConfig.modify.useVanillaRandom = true;
            wolf = new Wolf(EntityTypes.WOLF, level);
        } finally {
            LeavesConfig.modify.useVanillaRandom = vanilla;
        }
        wolf.snapTo(player.position());
        check(wolf.random != Entity.SHARED_RANDOM && level.addFreshEntity(wolf), "taming fixture");
        var hand = InteractionHand.MAIN_HAND;
        try {
            for (int pass = 0; pass < 4; pass++) {
                player.setGameMode(pass == 1 ? GameType.SURVIVAL : GameType.CREATIVE);
                rule.accept("creativeInstantTame", pass != 0);
                player.setItemInHand(hand, new ItemStack(Items.BONE, 3));
                cancelTame = pass == 2;
                wolf.random.setSeed(2);
                check(wolf.random.nextInt(3) != 0, "expected a losing taming roll");
                wolf.random.setSeed(2);
                wolf.interact(player, hand, Vec3.ZERO);
                check(wolf.isTame() == (pass == 3) && attempts == Math.max(0, pass - 1),
                    "wolf tame " + pass + ", tame=" + wolf.isTame() + ", events=" + attempts);
                check(player.getMainHandItem().getCount() == (pass == 1 ? 2 : 3), "bone count " + pass);
            }
        } finally {
            cancelTame = false;
            wolf.discard();
        }
        Bukkit.getLogger().info("[ACTIONS] PASS deterministic tame roll, creative-only override and plugin veto");
    }

    void villagers() {
        var gossip = new GossipContainer();
        var first = player.getUUID();
        var next = UUID.randomUUID();
        gossip.add(first, GossipType.MAJOR_POSITIVE, 20);
        gossip.add(next, GossipType.MINOR_NEGATIVE, 10);
        int positive = gossip.getReputation(first, type -> true);
        int own = gossip.getReputation(next, type -> true);
        check(positive > 0 && own < 0, "gossip control");
        rule.accept("sharedVillagerDiscounts", true);
        check(gossip.getReputation(next, type -> true) == positive + own
            && gossip.getReputation(next, type -> type == GossipType.MINOR_NEGATIVE) == own, "gossip ownership");
        rule.accept("sharedVillagerDiscounts", false);
        check(gossip.getReputation(next, type -> true) == own, "discount rollback");

        var villager = new Villager(EntityTypes.VILLAGER, level) {
            void step() { super.customServerAiStep(CompatRuleEntityTest.this.level); }
        };
        long original = level.getGameTime();
        try {
            villager.snapTo(player.position());
            villager.setHealth(12);
            level.serverLevelData.setGameTime(4000L);
            villager.step();
            check(villager.getHealth() == 12, "disabled villager healing");
            rule.accept("villagerHeal", true);
            level.serverLevelData.setGameTime(4001L);
            villager.step();
            check(villager.getHealth() == 12, "off-cycle villager healing");
            level.serverLevelData.setGameTime(4080L);
            villager.step();
            check(villager.getHealth() == 13, "80-tick villager healing");
        } finally {
            level.serverLevelData.setGameTime(original);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS villager healing and shared cure discounts without sharing penalties");
    }

    void peaceful() {
        for (int pass = 0; pass < 3; pass++) {
            var zombie = new Zombie(level);
            zombie.snapTo(player.position());
            if (pass != 1) zombie.setPersistenceRequired();
            rule.accept("disableMobPeacefulDespawn", pass != 0);
            zombie.checkDespawn();
            check(zombie.isRemoved() == (pass != 2), "peaceful despawn " + pass);
        }
        var patient = new ZombieVillager(EntityTypes.ZOMBIE_VILLAGER, level);
        patient.snapTo(player.position());
        patient.setPersistenceRequired();
        patient.setNoAi(true);
        var area = patient.getBoundingBox().inflate(2);
        check(level.addFreshEntity(patient), "patient placement");
        try {
            patient.startConverting(null, 2400, false);
            patient.tick();
            check(!patient.isRemoved() && patient.isConverting() && patient.villagerConversionTime > 2000, "vanilla conversion");
            rule.accept("superZombieDoctor", true);
            patient.tick();
            check(patient.isRemoved() && level.getEntitiesOfClass(Villager.class, area).size() == 1, "fast zombie cure");
        } finally {
            if (!patient.isRemoved()) patient.discard();
            level.getEntitiesOfClass(Villager.class, area).forEach(Entity::discard);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS persistent and ordinary peaceful despawn, zombie villager conversion");
    }
}
