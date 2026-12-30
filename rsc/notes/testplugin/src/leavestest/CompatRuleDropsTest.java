package leavestest;

import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.leavesmc.leaves.LeavesConfig;

/** Compare actual Paper death lists, drops and killer credit on the isolated gameplay server. */
final class CompatRuleDropsTest implements Listener {
    private final ServerLevel level;
    private final ServerPlayer player;
    private final BiConsumer<String, Object> rule;
    private ServerPlayer victim;
    private Phantom phantom;
    private List<ItemStack> seen;
    private boolean veto;

    CompatRuleDropsTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        this.player = player;
        this.level = player.level();
        this.rule = rule;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    @EventHandler public void playerDeath(PlayerDeathEvent event) {
        if (victim == null || event.getEntity() != victim.getBukkitEntity()) return;
        seen = event.getDrops().stream().filter(i -> i.getType() == Material.PLAYER_HEAD).map(CraftItemStack::asNMSCopy).toList();
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setCancelled(veto);
    }

    private void kill(Creeper creeper, boolean cancel, int expected) {
        victim = PhaseTwoPlayer.create(level, "RscHeads", player.blockPosition());
        seen = null;
        veto = cancel;
        try {
            victim.die(level.damageSources().explosion(creeper, creeper));
            check(seen != null && seen.size() == expected, "charged creeper player head " + seen + ", expected " + expected);
            for (var head : seen) {
                var profile = head.get(DataComponents.PROFILE);
                check(profile != null && victim.getGameProfile().equals(profile.partialProfile()), "missing head profile");
            }
        } finally {
            PhaseTwoPlayer.remove(victim);
            victim = null;
        }
    }

    void players() {
        Creeper creeper = new Creeper(EntityTypes.CREEPER, level);
        creeper.setPos(player.position());
        creeper.setPowered(true);
        var game = level.getGameRules();
        boolean drops = game.get(GameRules.MOB_DROPS);
        boolean keep = game.get(GameRules.KEEP_INVENTORY);
        try {
            game.set(GameRules.MOB_DROPS, true, null);
            game.set(GameRules.KEEP_INVENTORY, false, null);
            rule.accept("headHunter", false);
            rule.accept("superChargedCreeper", false);
            rule.accept("playerDropHead", false);
            kill(creeper, false, 0);
            rule.accept("playerDropHead", true);
            kill(creeper, true, 1);
            check(!creeper.droppedSkulls, "cancelled death consumed head");
            kill(creeper, false, 1);
            check(creeper.droppedSkulls, "accepted kill did not consume head");
            kill(creeper, false, 0);
            rule.accept("superChargedCreeper", true);
            kill(creeper, false, 1);
            rule.accept("headHunter", true);
            kill(creeper, false, 1);
            rule.accept("headHunter", false);
            game.set(GameRules.KEEP_INVENTORY, true, null);
            kill(creeper, false, 1);
            creeper.setPowered(false);
            kill(creeper, false, 0);
            creeper.setPowered(true);
            game.set(GameRules.MOB_DROPS, false, null);
            kill(creeper, false, 0);
        } finally {
            game.set(GameRules.MOB_DROPS, drops, null);
            game.set(GameRules.KEEP_INVENTORY, keep, null);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS charged creeper player heads, profile, Paper veto and skull limit");
    }

    @EventHandler public void phantomDeath(EntityDeathEvent event) {
        if (phantom == null || event.getEntity() != phantom.getBukkitEntity()) return;
        seen = event.getDrops().stream().filter(i -> i.getType() == Material.ELYTRA).map(CraftItemStack::asNMSCopy).toList();
        event.getDrops().clear();
        event.setDroppedExp(0);
    }

    private void elytra(boolean shulker, int damage) {
        phantom = new Phantom(EntityTypes.PHANTOM, level);
        phantom.setPos(player.position());
        seen = null;
        try {
            var source = level.damageSources();
            phantom.die(shulker ? source.mobAttack(new Shulker(EntityTypes.SHULKER, level)) : source.playerAttack(player));
            check(seen != null && seen.size() == (damage == -1 ? 0 : 1), "elytra count " + seen + " expected damage " + damage);
            if (damage != -1) check(seen.getFirst().getDamageValue() == damage, "wrong elytra durability");
        } finally {
            phantom = null;
        }
    }

    void elytra() {
        double leaves = LeavesConfig.modify.renewableElytra;
        try {
            LeavesConfig.modify.renewableElytra = 0;
            rule.accept("renewableElytra", 0.0);
            elytra(true, -1);
            LeavesConfig.modify.renewableElytra = 1;
            elytra(true, 431);
            rule.accept("renewableElytra", 1.0);
            elytra(true, 0);
            elytra(false, -1);
            LeavesConfig.modify.renewableElytra = 0;
            elytra(true, 0);
            rule.accept("renewableElytra", 0.0);
            elytra(true, -1);
        } finally {
            LeavesConfig.modify.renewableElytra = leaves;
        }
        Bukkit.getLogger().info("[ACTIONS] PASS phantom loot, full and worn elytra, no double drop");
    }

    void sheep() {
        boolean vanilla = LeavesConfig.modify.useVanillaRandom;
        Sheep sheep;
        try {
            LeavesConfig.modify.useVanillaRandom = true;
            sheep = new Sheep(EntityTypes.SHEEP, level);
        } finally {
            LeavesConfig.modify.useVanillaRandom = vanilla;
        }
        check(sheep.random != Entity.SHARED_RANDOM, "do not reseed Paper's shared RNG");
        sheep.setColor(DyeColor.BLACK);
        var tool = new ItemStack(Items.SHEARS);
        for (boolean enabled : List.of(false, true, false)) {
            rule.accept("jebSheepDropRandomColorWool", enabled);
            for (String name : List.of("jeb_", "jeb")) {
                sheep.setCustomName(Component.literal(name));
                sheep.random.setSeed(376);
                var colors = new java.util.HashSet<>();
                for (int count = 0; count < 8; count++) {
                    var items = sheep.generateDefaultDrops(level, tool);
                    check(!items.isEmpty() && items.size() <= 3, "shearing yield " + items);
                    for (ItemStack item : items) {
                        check(item.getCount() == 1 && item.is(net.minecraft.tags.ItemTags.WOOL), "non-wool drop " + item);
                        colors.add(item.getItem());
                    }
                }
                check(enabled && name.equals("jeb_") ? colors.size() > 1 : colors.equals(java.util.Set.of(net.minecraft.world.level.block.Blocks.WOOL.pick(DyeColor.BLACK).asItem())),
                    "sheared colors " + name + " " + enabled + " " + colors);
            }
        }
        Bukkit.getLogger().info("[ACTIONS] PASS jeb_ sheep wool colors, quantities, exact name and rollback");
    }

    void piglin() {
        var difficulty = level.getDifficulty();
        try {
            level.getServer().setDifficulty(level, net.minecraft.world.Difficulty.NORMAL, null, true);
            for (boolean enabled : List.of(false, true, false)) {
                rule.accept("zombifiedPiglinDropLootIfAngryReintroduced", enabled);
                var mob = new ZombifiedPiglin(EntityTypes.ZOMBIFIED_PIGLIN, level);
                mob.setPos(player.position());
                mob.setTarget(player, org.bukkit.event.entity.EntityTargetEvent.TargetReason.TARGET_ATTACKED_NEARBY_ENTITY);
                check(mob.getTarget() == player && (mob.getLastHurtByPlayer() == player) == enabled
                    && mob.lastHurtByPlayerMemoryTime == (enabled ? 100 : 0), "angry piglin player credit");
            }
        } finally {
            level.getServer().setDifficulty(level, difficulty, null, true);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS angry piglin kill credit and timeout");
    }

    void dragons() {
        class Dragon extends EnderDragon {
            Dragon(ServerLevel world) { super(EntityTypes.ENDER_DRAGON, world); }
            void finish() {
                dragonDeathTime = 199;
                tickDeath();
            }
        }
        var origin = player.blockPosition().above(20);
        var area = new AABB(origin).inflate(4);
        for (boolean enabled : List.of(false, true, false)) {
            rule.accept("renewableDragonHead", enabled);
            var dragon = new Dragon(level);
            dragon.setPos(net.minecraft.world.phys.Vec3.atCenterOf(origin));
            dragon.getPhaseManager().setPhase(EnderDragonPhase.HOLDING_PATTERN);
            var killer = new Creeper(EntityTypes.CREEPER, level);
            killer.setPowered(true);
            killer.setPos(net.minecraft.world.phys.Vec3.atCenterOf(origin));
            try {
                var source = level.damageSources().explosion(killer, killer);
                check(dragon.hurt(level, dragon.head, source, 500), "dragon damage");
                check(dragon.getPhaseManager().getCurrentPhase().getPhase() == EnderDragonPhase.DYING, "lethal explosion");
                check(killer.droppedSkulls == enabled, "creeper head budget");
                dragon.finish();
                var heads = level.getEntitiesOfClass(ItemEntity.class, area, item -> item.getItem().is(Items.DRAGON_HEAD));
                check(heads.size() == (enabled ? 1 : 0), "dragon head " + heads);
            } finally {
                level.getEntitiesOfClass(ItemEntity.class, area).forEach(Entity::discard);
                if (!dragon.isRemoved()) dragon.discard();
            }
        }
        Bukkit.getLogger().info("[ACTIONS] PASS dragon death sequence, head budget and actual item");
    }
}
