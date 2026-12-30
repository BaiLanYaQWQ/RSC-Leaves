package leavestest;

import carpet.script.utils.AppStoreManager;
import carpet.script.utils.AppStoreManager.StoreNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.carpet.CarpetRuleChanges;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;

/** Real game actions on verify.py's disposable world. All rule edits go through the server API. */
public final class CompatRuleGameplayTest extends JavaPlugin implements Listener {
    private static final BlockPos BASE = new BlockPos(54, 10, 54);
    private final List<String> changed = new ArrayList<>();
    private ServerLevel level;
    private ServerPlayer player;
    private boolean cancelTrample, cancelPortal;
    private int tramples, portals;

    @Override
    public void onEnable() {
        if (!Boolean.getBoolean("carpet.test.gameplay") || !Files.isRegularFile(Path.of("gameplay-test-only"))) return;
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskLater(this, this::run, 5L);
    }

    private void run() {
        check(Bukkit.getOnlinePlayers().isEmpty() && Bukkit.isPrimaryThread(), "isolated startup required");
        level = MinecraftServer.getServer().overworld();
        level.getChunkAt(BASE);
        player = PhaseTwoPlayer.create(level, "RscActions", BASE);
        var failures = new AssertionError("Gameplay checks failed");
        try {
            var entities = new CompatRuleEntityTest(player, this::rule);
            Bukkit.getPluginManager().registerEvents(entities, this);
            var dragons = new CompatRuleDragonTest(player, this::rule);
            Bukkit.getPluginManager().registerEvents(dragons, this);
            var packets = new CompatRulePacketTest(player, this::rule);
            var spawning = new CompatRuleSpawningTest(player, this::rule);
            Bukkit.getPluginManager().registerEvents(spawning, this);
            var diagnostics = new CompatRuleDiagnosticsTest(player, this::rule);
            var effects = new CompatRuleTisEffectsTest(player, this::rule);
            var updates = new CompatRuleUpdatesTest(player, this::rule);
            Bukkit.getPluginManager().registerEvents(updates, this);
            var travel = new CompatRuleTravelTest(player, this::rule);
            var drops = new CompatRuleDropsTest(player, this::rule);
            Bukkit.getPluginManager().registerEvents(drops, this);
            for (Runnable action : List.<Runnable>of(this::farming, this::containers, this::workstations, this::observers,
                    entities::enchantments, entities::taming, entities::villagers, entities::peaceful, entities::beacon,
                    entities::trident, drops::players, drops::elytra, drops::sheep, drops::piglin, drops::dragons,
                    dragons::walls, dragons::spikes, dragons::fights, packets::run, spawning::run,
                    diagnostics::run, effects::run, updates::run, this::appStore,
                    travel::boat, travel::eggs, travel::leash, travel::endPortal, this::portals)) {
                try {
                    player.setGameMode(GameType.SURVIVAL);
                    player.setShiftKeyDown(false);
                    player.snapTo(BASE.getX() + .5, BASE.getY() + 1, BASE.getZ() + 2.5, 180, 30);
                    action.run();
                } catch (AssertionError | RuntimeException problem) {
                    failures.addSuppressed(problem);
                } finally {
                    cancelPortal = cancelTrample = false;
                    player.getInventory().clearContent();
                    for (String name : changed.reversed()) CarpetRuleChanges.changeFromApi(name, null, false);
                    changed.clear();
                }
            }
        } finally {
            PhaseTwoPlayer.remove(player);
        }
        if (failures.getSuppressed().length != 0) throw failures;
        new CompatRuleTickTest(level).start(this);
    }

    private void appStore() {
        var source = level.getServer().createCommandSourceStack();
        try {
            var field = AppStoreManager.class.getDeclaredField("APP_STORE_ROOT");
            field.setAccessible(true);
            rule("scriptsAppStore", "rsc/fixture/contents/a");
            var first = (StoreNode) field.get(null);
            check(AppStoreManager.enabled(), "custom store disabled");
            // Seed a sealed local tree. Never query a remote store or download code.
            first.sealed = true;
            var folder = StoreNode.folder(first, "tools");
            first.children.put("tools", folder);
            folder.sealed = true;
            for (var name : List.of("demo.sc", "library.scl")) {
                folder.children.put(name, StoreNode.scriptFile(folder, name, "local-test"));
            }
            check(AppStoreManager.suggestionsFromPath("tools/", source).equals(List.of("tools/demo.sc")),
                "missing app or library returned as app");
            // Change the setting between selecting the root and reading its subfolder.
            // Alternate the same operations deterministically without blocking the server thread.
            first.children = new java.util.HashMap<>(first.children) {
                @Override public StoreNode get(Object name) {
                    rule("scriptsAppStore", "none");
                    return super.get(name);
                }
            };
            check(AppStoreManager.suggestionsFromPath("tools/", source).isEmpty(), "stale completion after switch");
            check(!AppStoreManager.enabled(), "disabled store not applied");
            check(folder.getPath().equals("tools/"), "old path lost on switch");
            check(AppStoreManager.suggestionsFromPath("tools/", source).isEmpty(), "disabled store suggestions");
            rule("scriptsAppStore", "rsc/fixture/contents/b");
            var second = (StoreNode) field.get(null);
            check(second != first && AppStoreManager.enabled() && second.children.isEmpty(), "old store cache leaked");
            second.sealed = true;
            check(AppStoreManager.suggestionsFromPath("tools/", source).isEmpty(), "old app in new suggestions");
            try {
                folder.getValue("demo.sc", source);
                throw new AssertionError("stale store allowed dependency lookup");
            } catch (java.io.IOException expected) {
                check(expected.getMessage().contains("changed"), "stale lookup: " + expected);
            }
        } catch (ReflectiveOperationException | java.io.IOException failure) {
            throw new AssertionError(failure);
        }
        getLogger().info("[ACTIONS] PASS Scarpet store suggestions, disable and replacement with isolated cached trees");
    }

    private void rule(String name, Object value) {
        if (!changed.contains(name)) changed.add(name);
        CarpetRuleChanges.changeFromApi(name, value.toString(), false);
        check(CarpetRuleRegistry.get(name).value().toString().equals(value.toString()), name + " failed to change");
    }

    private static void check(boolean pass, String detail) {
        if (!pass) throw new AssertionError(detail);
    }

    @EventHandler public void trample(EntityChangeBlockEvent event) {
        if (event.getEntity() == player.getBukkitEntity() && event.getBlock().getType() == org.bukkit.Material.FARMLAND) {
            tramples++;
            if (cancelTrample) event.setCancelled(true);
        }
    }

    private void farming() {
        var soil = BASE.below();
        var farmland = Blocks.FARMLAND.defaultBlockState();
        level.setBlockAndUpdate(soil, farmland);
        rule("farmlandPreventStepping", true);
        Blocks.FARMLAND.fallOn(level, farmland, soil, player, 2);
        check(level.getBlockState(soil).is(Blocks.FARMLAND) && tramples == 0, "protected farmland");
        rule("farmlandPreventStepping", false);
        cancelTrample = true;
        Blocks.FARMLAND.fallOn(level, farmland, soil, player, 2);
        check(level.getBlockState(soil).is(Blocks.FARMLAND) && tramples == 1, "trample veto");
        cancelTrample = false;
        Blocks.FARMLAND.fallOn(level, farmland, soil, player, 2);
        check(level.getBlockState(soil).is(Blocks.DIRT) && tramples == 2, "vanilla trample");

        var cow = new Cow(EntityTypes.COW, level);
        cow.setAge(6000);
        check(cow.getAge() == 6000, "normal breeding cooldown");
        rule("noFamilyPlanning", true);
        check(cow.getAge() == 0, "adult cooldown");
        rule("noFamilyPlanning", false);
        check(cow.getAge() == 6000, "stored cooldown");
        cow.setAge(-1200);
        rule("noFamilyPlanning", true);
        check(cow.isBaby() && cow.getAge() == -1200, "juvenile age");

        var villager = new Villager(EntityTypes.VILLAGER, level);
        villager.snapTo(85, 12, 85, 0, 0);
        villager.setTradingPlayer(player);
        check(!villager.stillValid(player), "vanilla trading distance");
        rule("villagerVoidTrading", true);
        check(villager.stillValid(player), "remote trading");
        villager.setTradingPlayer(null);
        check(!villager.stillValid(player), "unowned trade");
        getLogger().info("[ACTIONS] PASS farmland, plugin veto, breeding cooldown, juvenile age and void trading");
    }

    private void containers() {
        for (int pass = 0; pass < 3; pass++) {
            boolean creative = pass != 2;
            player.setGameMode(creative ? GameType.CREATIVE : GameType.SURVIVAL);
            rule("disableCreativeContainerDrops", pass != 0);
            var pos = BASE.east(2 + 5 * pass);
            level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
            var chest = (ChestBlockEntity) level.getBlockEntity(pos);
            chest.setItem(0, new ItemStack(Items.QUARTZ, 13));
            check(player.gameMode.destroyBlock(pos) && level.getBlockState(pos).isAir(), "break chest " + pass);
            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1.5));
            int count = drops.stream().map(ItemEntity::getItem).filter(s -> s.is(Items.QUARTZ)).mapToInt(ItemStack::getCount).sum();
            drops.forEach(ItemEntity::discard);
            check(count == (pass == 1 ? 0 : 13), "pass " + pass + " chest contents " + count);
        }
        getLogger().info("[ACTIONS] PASS creative and survival chest breaking, actual content drops");
    }

    private void workstations() {
        var pos = BASE.west();
        level.setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        var access = ContainerLevelAccess.create(level, pos);
        for (String mode : List.of("false", "upgrade", "true")) {
            rule("reusableSmithingTemplate", mode);
            for (boolean upgrade : List.of(true, false)) {
                var menu = new SmithingMenu(12, player.getInventory(), access);
                var template = upgrade ? Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE : Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE;
                menu.getSlot(0).set(new ItemStack(template, 2));
                menu.getSlot(1).set(new ItemStack(Items.DIAMOND_CHESTPLATE));
                menu.getSlot(2).set(new ItemStack(upgrade ? Items.NETHERITE_INGOT : Items.GOLD_INGOT, 2));
                var output = menu.getSlot(3);
                check(output.mayPickup(player) && output.getItem().is(upgrade ? Items.NETHERITE_CHESTPLATE : Items.DIAMOND_CHESTPLATE),
                    "smithing result " + mode + " upgrade=" + upgrade);
                var product = output.remove(1);
                output.onTake(player, product);
                boolean keep = mode.equals("true") || upgrade && mode.equals("upgrade");
                check(menu.getSlot(0).getItem().getCount() == (keep ? 2 : 1) && !menu.getSlot(1).hasItem()
                    && menu.getSlot(2).getItem().getCount() == 1 && !output.hasItem(), "smithing consumption " + mode + " upgrade=" + upgrade);
            }
        }
        level.setBlockAndUpdate(pos, Blocks.ANVIL.defaultBlockState());
        for (int limit : List.of(5, 6, -1)) {
            rule("setAnvilExperienceConsumptionLimit", limit);
            var anvil = new AnvilMenu(13, player.getInventory(), access);
            var item = new ItemStack(Items.DIAMOND_SWORD);
            item.set(DataComponents.REPAIR_COST, 4);
            anvil.getSlot(0).set(item);
            anvil.setItemName("RSC");
            check(anvil.getCost() == 5 && anvil.getSlot(2).hasItem() == (limit != 5),
                "anvil limit " + limit + ", cost=" + anvil.getCost() + " result=" + anvil.getSlot(2).getItem());
        }
        getLogger().info("[ACTIONS] PASS anvil cutoff, smithing upgrade and trim consumption in all three modes");
    }

    private void observers() {
        for (int pass = 0; pass < 4; pass++) {
            var pos = BASE.north(2 + pass * 2);
            rule("canActivatesObserver", pass != 0);
            player.setShiftKeyDown(pass == 1);
            var state = Blocks.OBSERVER.defaultBlockState();
            level.setBlockAndUpdate(pos, state);
            var hand = InteractionHand.MAIN_HAND;
            var tool = pass == 3 ? new ItemStack(Items.FLINT_AND_STEEL) : new ItemStack(Items.FIRE_CHARGE, 2);
            player.setItemInHand(hand, tool);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
            var result = state.useItemOn(tool, level, player, hand, hit);
            boolean pulse = pass >= 2;
            check(result.consumesAction() == pulse && level.getBlockTicks().hasScheduledTick(pos, Blocks.OBSERVER) == pulse,
                "observer activation " + pass);
            check(pass == 3 ? tool.getDamageValue() == 1 : tool.getCount() == (pulse ? 1 : 2),
                "observer cost " + pass + " remaining=" + tool.getCount());
        }
        getLogger().info("[ACTIONS] PASS observer pulse scheduling, sneak bypass, charge count and flint durability");
    }

    @EventHandler public void portal(PortalCreateEvent event) {
        if (event.getReason() != PortalCreateEvent.CreateReason.NETHER_PAIR) return;
        portals++;
        if (cancelPortal) event.setCancelled(true);
    }

    private void portals() {
        var source = BASE.east(4);
        var block = (NetherPortalBlock) Blocks.NETHER_PORTAL;
        var drop = new ItemEntity(level, source.getX() + .5, 70, source.getZ() + .5, new ItemStack(Items.STONE));
        check(level.addFreshEntity(drop), "portal item fixture");
        try {
            rule("onlyPlayerCanCreateNetherPortal", true);
            check(block.getPortalDestination(level, drop, source) == null && portals == 0, "player-only exit");
            rule("onlyPlayerCanCreateNetherPortal", false);
            rule("itemEntityCreateNetherPortalDisabled", true);
            check(block.getPortalDestination(level, drop, source) == null && portals == 0, "item-created exit");
            rule("itemEntityCreateNetherPortalDisabled", false);
            cancelPortal = true;
            check(block.getPortalDestination(level, drop, source) == null && portals == 1, "vanilla item exit veto");
            cancelPortal = false;
            rule("onlyPlayerCanCreateNetherPortal", true);
            rule("itemEntityCreateNetherPortalDisabled", true);
            player.snapTo(drop.getX(), drop.getY(), drop.getZ(), 0, 0);
            var exit = block.getPortalDestination(level, player, source);
            check(exit != null && portals == 2, "player creates portal pair, events=" + portals);
            var reused = block.getPortalDestination(level, drop, source);
            check(reused != null && reused.newLevel() == exit.newLevel() && portals == 2, "item reuses existing exit");
        } finally {
            drop.discard();
        }
        getLogger().info("[ACTIONS] PASS portal creation permissions, plugin cancellation and existing portal reuse");
    }
}
