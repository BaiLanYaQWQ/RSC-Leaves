package leavestest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.storage.TagValueInput;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.CarpetOrgExperience;
import org.leavesmc.leaves.carpet.CarpetOrgFinder;
import org.leavesmc.leaves.carpet.CarpetOrgGameplay;
import org.leavesmc.leaves.carpet.CarpetOrgLocations;
import org.leavesmc.leaves.carpet.CarpetOrgNavigation;
import org.leavesmc.leaves.carpet.CarpetOrgPages;
import org.leavesmc.leaves.carpet.CarpetOrgShulker;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;
import org.leavesmc.leaves.util.ItemOverstackUtils;

final class CompatFakeOrgTest {
    private final PhaseOneTest rules;

    CompatFakeOrgTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        var server = MinecraftServer.getServer();
        var level = server.overworld();
        var pos = new BlockPos(7, 224, 7);
        var player = PhaseTwoPlayer.create(level, "CFOrg", pos);
        try {
            var source = player.createCommandSourceStack();
            var commands = server.getCommands().getDispatcher().getRoot();
            for (boolean enabled : new boolean[] { false, true }) {
                rules.set("openSeedPermission", enabled);
                rules.set("openGameRulePermission", enabled);
                check(commands.getChild("seed").canUse(source) == enabled, "seed " + enabled);
                check(commands.getChild("gamerule").canUse(source) == enabled, "gamerule " + enabled);
                rules.set("maxBlockPlaceDistance", enabled ? 9.5D : -1.0D);
                rules.set("maxBlockPlaceDistanceReferToEntity", enabled);
                check((player.blockInteractionRange() == 9.5D) == enabled && (player.entityInteractionRange() == 9.5D) == enabled, "reach " + enabled);
                rules.set("softDeepslate", enabled);
                rules.set("softObsidian", enabled);
                rules.set("softOres", enabled);
                rules.set("softNetherite", enabled);
                check((Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState().getDestroySpeed(level, pos) == Blocks.STONE.defaultDestroyTime()) == enabled, "deepslate " + enabled);
                check((Blocks.CRYING_OBSIDIAN.defaultBlockState().getDestroySpeed(level, pos) == Blocks.END_STONE.defaultDestroyTime()) == enabled, "obsidian " + enabled);
                check((Blocks.ANCIENT_DEBRIS.defaultBlockState().getDestroySpeed(level, pos) == Blocks.ANCIENT_DEBRIS.defaultDestroyTime() / 18) == enabled, "debris " + enabled);
                rules.set("damageEnchantmentCompatible", enabled);
                rules.set("protectionEnchantmentCompatible", enabled);
                var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                var sharpness = registry.getOrThrow(Enchantments.SHARPNESS);
                check(Enchantment.areCompatible(sharpness, registry.getOrThrow(Enchantments.SMITE)) == enabled
                    && !Enchantment.areCompatible(sharpness, sharpness), "damage enchantment " + enabled);
                check(Enchantment.areCompatible(registry.getOrThrow(Enchantments.PROTECTION),
                    registry.getOrThrow(Enchantments.FIRE_PROTECTION)) == enabled, "protection " + enabled);
                rules.set("channelingIgnoreConditions", enabled ? "ignore_weather_and_sky" : "false");
                check(!CarpetOrgGameplay.channelingIgnoresSky() && !CarpetOrgGameplay.channelingIgnoresWeather(), "unscoped weather");
                ScopedValue.where(CarpetOrgGameplay.CHANNELING_TRIDENT, true).run(() -> {
                    check(CarpetOrgGameplay.channelingIgnoresSky() == enabled && CarpetOrgGameplay.channelingIgnoresWeather() == enabled, "channeling");
                });
            }
            new CompatFakeMailTest(rules).run();
            finder(player);
            locations(player);
            utility(player);
            shulkers(player);
            bundles(player);
            amsPlayer(player);
            amsReach(player);
            items(player);
            Bukkit.getLogger().info("[FAKE] PASS Org permissions, reach, hardness, enchantment compatibility and scoped channeling");
        } finally {
            rules.set("openSeedPermission", false);
            rules.set("openGameRulePermission", false);
            rules.set("maxBlockPlaceDistance", -1.0D);
            rules.set("maxBlockPlaceDistanceReferToEntity", false);
            PhaseTwoPlayer.remove(player);
        }
    }

    private void amsReach(ServerPlayer player) throws Exception {
        var block = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_INTERACTION_RANGE);
        var entity = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ENTITY_INTERACTION_RANGE);
        double originalBlock = block.getBaseValue();
        double originalEntity = entity.getBaseValue();
        try {
            rules.set("maxBlockPlaceDistance", -1.0D);
            rules.set("maxBlockPlaceDistanceReferToEntity", false);
            rules.set("maxPlayerBlockInteractionRange", 12.0D);
            rules.set("maxPlayerEntityInteractionRange", 11.0D);
            var pos = player.blockPosition().east(9);
            for (String scope : List.of("server", "global")) {
                rules.set("maxPlayerBlockInteractionRangeScope", scope);
                rules.set("maxPlayerEntityInteractionRangeScope", scope);
                block.carpetRefreshInteractionRange();
                entity.carpetRefreshInteractionRange();
                check(player.blockInteractionRange() == 12.0 && player.entityInteractionRange() == 11.0, "server reach " + scope);
                check(player.isWithinBlockInteractionRange(pos, 0) && player.isWithinEntityInteractionRange(new net.minecraft.world.phys.AABB(pos), 0),
                    "server reach validation " + scope);
                var packet = new net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket(player.getId(), List.of(block, entity));
                check(packet.getValues().get(0).base() == (scope.equals("global") ? 12.0 : originalBlock)
                    && packet.getValues().get(1).base() == (scope.equals("global") ? 11.0 : originalEntity), "client reach " + scope);
                check(block.pack().baseValue() == originalBlock && entity.pack().baseValue() == originalEntity, "saved attribute unaffected");
            }
            var dispatcher = player.level().getServer().getCommands().getDispatcher();
            var source = player.createCommandSourceStack().withPermission(net.minecraft.server.permissions.PermissionSet.ALL_PERMISSIONS).withSuppressedOutput();
            check(dispatcher.execute("attribute @s minecraft:block_interaction_range base set 1", source) == 1
                    && block.pack().baseValue() == originalBlock, "range command blocked");
            rules.set("maxPlayerBlockInteractionRange", -1.0D);
            rules.set("maxPlayerEntityInteractionRange", -1.0D);
            check(player.blockInteractionRange() == originalBlock && player.entityInteractionRange() == originalEntity,
                "disabled range restores base");
            Bukkit.getLogger().info("[FAKE] PASS AMS interaction range, server and global scopes, packets, attribute command and saved base");
        } finally {
            rules.set("maxPlayerBlockInteractionRange", -1.0D);
            rules.set("maxPlayerEntityInteractionRange", -1.0D);
            rules.set("maxPlayerBlockInteractionRangeScope", "server");
            rules.set("maxPlayerEntityInteractionRangeScope", "server");
            block.setBaseValue(originalBlock);
            entity.setBaseValue(originalEntity);
        }
    }

    private void amsPlayer(ServerPlayer player) throws Exception {
        var level = player.level();
        var pos = player.blockPosition().north(2);
        var state = level.getBlockState(pos);
        var oldMode = player.gameMode();
        var pig = net.minecraft.world.entity.EntityTypes.PIG.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        try {
            var tool = new ItemStack(Items.DIAMOND_PICKAXE);
            for (boolean enabled : new boolean[] { true, false }) {
                rules.set("invulnerable", false);
                rules.set("safeFlight", enabled);
                check(player.isInvulnerableTo(level, level.damageSources().flyIntoWall()) == enabled, "safe flight");
                rules.set("invulnerable", enabled);
                check(player.isInvulnerableTo(level, level.damageSources().generic()) == enabled
                        && !player.isInvulnerableTo(level, level.damageSources().fellOutOfWorld()), "void exemption");
                rules.set("kirinArm", enabled);
                check((player.getDestroySpeed(Blocks.STONE.defaultBlockState()) == Float.MAX_VALUE) == enabled, "kirin arm");
                rules.set("infiniteDurability", enabled);
                tool.hurtAndBreak(2, level, player, ignored -> {});
                check(tool.getDamageValue() == (enabled ? 0 : 2), "item durability");
            }
            rules.set("sendPlayerDeathLocation", "realPlayerOnly");
            var message = org.leavesmc.leaves.carpet.CarpetAmsPlayer.deathMessage(player);
            check(message != null && message.getString().contains(player.getScoreboardName())
                    && message.getString().contains(level.dimension().identifier().toString()), "real death coordinates");
            rules.set("sendPlayerDeathLocation", "fakePlayerOnly");
            check(org.leavesmc.leaves.carpet.CarpetAmsPlayer.deathMessage(player) == null, "fake death coordinates");
            rules.set("sneakToEditSign", true);
            level.setBlock(pos, Blocks.OAK_SIGN.defaultBlockState(), 2 | 16);
            var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.core.Direction.SOUTH, pos, false);
            player.setShiftKeyDown(false);
            check(level.getBlockState(pos).useWithoutItem(level, player, hit) == net.minecraft.world.InteractionResult.PASS,
                "ordinary sign click");
            player.setShiftKeyDown(true);
            check(level.getBlockState(pos).useWithoutItem(level, player, hit) == net.minecraft.world.InteractionResult.SUCCESS_SERVER,
                "sneaking sign click");
            player.setShiftKeyDown(false);
            rules.set("creativeOneHitKill", true);
            player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            pig.setBaby(true); // No drops left for later mount or inventory tests.
            pig.snapTo(player.getX() + 1, player.getY(), player.getZ(), 0, 0);
            check(level.addFreshEntity(pig), "creative attack fixture");
            player.attack(pig);
            check(!pig.isAlive(), "creative instant kill");
            Bukkit.getLogger().info("[FAKE] PASS AMS player immunity, void, durability, instant mining, death positions, sign editing and creative attacks");
        } finally {
            player.setShiftKeyDown(false);
            if (pig != null && !pig.isRemoved()) pig.discard();
            player.setGameMode(oldMode);
            level.setBlock(pos, state, 2 | 16);
            for (var name : List.of("safeFlight", "invulnerable", "kirinArm", "infiniteDurability", "sneakToEditSign", "creativeOneHitKill")) rules.set(name, false);
            rules.set("sendPlayerDeathLocation", "false");
        }
    }

    private void bundles(ServerPlayer player) throws Exception {
        var saved = player.getMainHandItem();
        var bundle = new ItemStack(Items.BUNDLE);
        int currentSlot = player.getInventory().getSelectedSlot();
        boolean oldLeaves = net.minecraft.world.entity.ai.gossip.GossipType.MAJOR_POSITIVE.max == 100;
        boolean oldCarpet = org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig.stackableDiscounts;
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, bundle);
            rules.set("largeBundle", "9x3");
            bundle.use(player.level(), player, InteractionHand.MAIN_HAND);
            var menu = player.containerMenu;
            check(menu.getType() == MenuType.GENERIC_9x3, "small bundle menu");
            check(!menu.getSlot(0).mayPlace(new ItemStack(Items.BUNDLE)) && !menu.getSlot(0).mayPlace(new ItemStack(Items.SHULKER_BOX))
                && menu.getSlot(0).mayPlace(new ItemStack(Items.APPLE)), "nested bundle restrictions");
            menu.clicked(54 + currentSlot, 0, ContainerInput.PICKUP, player);
            check(menu.getCarried().isEmpty() && player.getMainHandItem() == bundle, "bundle movement lock");
            menu.setCarried(new ItemStack(Items.GOLD_INGOT, 3));
            menu.clicked(4, 0, ContainerInput.PICKUP, player);
            player.closeContainer();
            rules.set("largeBundle", "9x6");
            bundle.use(player.level(), player, InteractionHand.MAIN_HAND);
            menu = player.containerMenu;
            check(menu.getType() == MenuType.GENERIC_9x6 && menu.getSlot(4).getItem().getCount() == 3, "large bundle retained");
            menu.setCarried(new ItemStack(Items.APPLE, 7));
            menu.clicked(53, 0, ContainerInput.PICKUP, player);
            player.closeContainer();
            rules.set("largeBundle", "9x3");
            bundle.use(player.level(), player, InteractionHand.MAIN_HAND);
            menu = player.containerMenu;
            check(menu.getType() == MenuType.GENERIC_9x6 && menu.getSlot(53).getItem().getCount() == 7, "bundle high slots");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            check(!menu.stillValid(player), "detached bundle");
            menu.clicked(53, 0, ContainerInput.PICKUP, player);
            check(menu.getCarried().isEmpty() && menu.getSlot(53).getItem().getCount() == 7, "detached bundle clicks");
            player.closeContainer();
            var major = net.minecraft.world.entity.ai.gossip.GossipType.MAJOR_POSITIVE;
            var minor = net.minecraft.world.entity.ai.gossip.GossipType.MINOR_POSITIVE;
            org.leavesmc.leaves.carpet.CarpetCompatCommand.run(Bukkit.getConsoleSender(), "stackableDiscounts true",
                org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause.COMMAND, line -> {});
            check(major.max == 100 && minor.max == 200 && major.decayPerTransfer == 100, "AMS discounts");
            org.leavesmc.leaves.util.VillagerInfiniteDiscountHelper.doVillagerInfiniteDiscount(true);
            org.leavesmc.leaves.carpet.CarpetCompatCommand.run(Bukkit.getConsoleSender(), "stackableDiscounts false",
                org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause.COMMAND, line -> {});
            check(major.max == 100 && minor.max == 200, "Leaves discounts retained");
            org.leavesmc.leaves.util.VillagerInfiniteDiscountHelper.doVillagerInfiniteDiscount(false);
            check(major.max == 20 && minor.max == 25 && major.decayPerTransfer == 20, "vanilla discounts restored");
            Bukkit.getLogger().info("[FAKE] PASS bundle rows, migration, source lock, invalidation and combined discounts");
        } finally {
            if (player.containerMenu != player.inventoryMenu) player.closeContainer();
            player.setItemInHand(InteractionHand.MAIN_HAND, saved);
            rules.set("largeBundle", "false");
            org.leavesmc.leaves.util.VillagerInfiniteDiscountHelper.doVillagerInfiniteDiscount(oldLeaves && !oldCarpet);
            org.leavesmc.leaves.carpet.CarpetCompatCommand.run(Bukkit.getConsoleSender(), "stackableDiscounts " + oldCarpet,
                org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause.COMMAND, line -> {});
        }
    }

    private void finder(ServerPlayer player) throws Exception {
        var level = player.level();
        var dispatcher = level.getServer().getCommands().getDispatcher();
        var source = player.createCommandSourceStack().withSuppressedOutput();
        var pos = new BlockPos(6, 226, 6);
        var old = level.getBlockState(pos);
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.APPLE, 7))));
        var drop = new ItemEntity(level, 6.25, 226.0, 6.5, box);
        try {
            rules.set("commandFinder", "true");
            level.setBlock(pos, Blocks.DIAMOND_BLOCK.defaultBlockState(), 2 | 16);
            check(dispatcher.execute("finder block diamond_block from 5 226 5 to 7 226 7", source) == 1, "finder block start");
            check(result(player) == 1, "finder exact range");
            var packet = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try {
                packet.writeInt(1);
                packet.writeUtf("block").writeUtf("ore").writeUtf("{\"range\":3,\"blocks\":[\"minecraft:diamond_block\",\"minecraft:emerald_block\"]}");
                check(org.leavesmc.leaves.protocol.CarpetOrgFinderProtocol.receive(player, packet)
                        && result(player) == 1, "finder protocol multi-block");
                packet.clear();
                packet.writeInt(1);
                packet.writeUtf("block").writeUtf("ore").writeUtf("{\"range\":513,\"blocks\":[\"minecraft:diamond_block\"]}");
                check(org.leavesmc.leaves.protocol.CarpetOrgFinderProtocol.receive(player, packet)
                        && !CarpetOrgFinder.running(player), "finder oversized packet range");
            } finally {
                packet.release();
            }
            level.setBlock(pos, old, 2 | 16);
            check(level.addFreshEntity(drop), "finder item spawn");
            check(dispatcher.execute("finder item apple from 5 226 5 to 7 226 7", source) == 1 && result(player) == 7, "finder nested items");
            check(dispatcher.execute("finder block diamond_block 512", source) == 1 && CarpetOrgFinder.running(player), "finder large search");
            check(dispatcher.execute("finder stop", source) == 1 && !CarpetOrgFinder.running(player), "finder stop");
            check(dispatcher.execute("finder block stone from 0 1 0 to 1025 1 0", source) == 0, "finder excessive search");
            var offline = dispatcher.getRoot().getChild("finder").getChild("item").getChild("itemStack").getChild("from").getChild("offline_player");
            check(!offline.canUse(source), "finder private inventories");
            rules.set("commandFinder", "false");
            check(!dispatcher.getRoot().getChild("finder").canUse(source), "finder disabled");
            Bukkit.getLogger().info("[FAKE] PASS finder bounds, nested items, cancellation, permission and private inventories");
        } finally {
            if (!drop.isRemoved()) drop.discard();
            level.setBlock(pos, old, 2 | 16);
            rules.set("commandFinder", "true");
            if (CarpetOrgFinder.running(player)) dispatcher.execute("finder stop", source);
        }
    }

    private static int result(ServerPlayer player) {
        for (int i = 0; i < 40; i++) {
            int count = CarpetOrgFinder.tick(player);
            if (count >= 0) return count;
        }
        throw new AssertionError("finder timeout");
    }

    private void locations(ServerPlayer player) throws Exception {
        var server = player.level().getServer();
        var dispatcher = server.getCommands().getDispatcher();
        var source = player.createCommandSourceStack().withSuppressedOutput();
        var name = "cf_" + java.util.UUID.randomUUID().toString().replace("-", "");
        var store = CarpetOrgLocations.store(server);
        try {
            rules.set("commandLocations", "true");
            rules.set("commandNavigate", "true");
            rules.set("maxLinesPerPage", 1);
            check(dispatcher.execute("locations add " + name + " 100 230 7", source) == 1, "waypoint add");
            check(dispatcher.execute("locations supplement " + name + " comment test", source) == 1, "waypoint comment");
            check(dispatcher.execute("locations supplement " + name + " another_pos 15 231 9", source) == 1, "waypoint pair");
            check(dispatcher.execute("locations list " + name, source) == 1, "waypoint list");
            var saved = store.load(name);
            check(saved.comment().equals("test") && saved.another().equals(new BlockPos(15, 231, 9)), "waypoint metadata");
            check(dispatcher.execute("navigate waypoint " + name, source) == 1 && CarpetOrgNavigation.navigating(player), "navigation start");
            CarpetOrgNavigation.tick(player);
            check(dispatcher.execute("navigate stop", source) == 1 && !CarpetOrgNavigation.navigating(player), "navigation stop");
            check(dispatcher.execute("navigate blockPos 7 224 7", source) == 1 && !CarpetOrgNavigation.navigating(player), "waypoint arrival");
            check(dispatcher.execute("locations remove " + name, source) == 1 && !store.names().contains(name), "waypoint delete");
            for (String invalid : List.of("../escape", "COM1", "com¹", "LPT².json", "CoM³ .extra", "lpt¹", "COM²", "LPT³")) {
                try {
                    store.load(invalid);
                    throw new AssertionError("accepted reserved waypoint " + invalid);
                } catch (IllegalArgumentException expected) {
                    // This must fail during name validation, before any I/O.
                }
            }
            CarpetOrgPages.print(source, List.of(net.minecraft.network.chat.Component.literal("a"), net.minecraft.network.chat.Component.literal("b")));
            Bukkit.getLogger().info("[FAKE] PASS waypoint add, paired coordinates, filter, navigation, arrival, pagination and path validation");
        } finally {
            if (CarpetOrgNavigation.navigating(player)) dispatcher.execute("navigate stop", source);
            store.remove(name);
            rules.set("commandLocations", "ops");
            rules.set("commandNavigate", "true");
            rules.set("maxLinesPerPage", 10);
        }
    }

    private void utility(ServerPlayer player) throws Exception {
        var server = player.level().getServer();
        var commands = server.getCommands().getDispatcher();
        var source = player.createCommandSourceStack().withSuppressedOutput();
        var admin = server.createCommandSourceStack().withSuppressedOutput();
        ServerBot receiver = null;
        try {
            rules.set("commandItemShadowing", "true");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 5));
            check(commands.execute("itemshadowing", source) == 1 && player.getOffhandItem() == player.getMainHandItem(), "same shadow stack");
            var copy = player.getMainHandItem().copy();
            player.getOffhandItem().shrink(1);
            player.getMainHandItem().set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("shared"));
            check(player.getMainHandItem().getCount() == 4 && player.getOffhandItem().has(DataComponents.CUSTOM_NAME)
                && copy.getCount() == 5 && !copy.has(DataComponents.CUSTOM_NAME), "shadow count, components and detached copy");
            check(commands.execute("itemshadowing", source) == 0, "two hands denied");
            player.getInventory().clearContent();
            rules.set("commandSpectator", "true");
            rules.set("commandRuleSearch", "true");
            rules.set("commandXpTransfer", "true");
            check(commands.execute("ruleSearch fakePlayerHeal", source) >= 1, "search key");
            check(commands.execute("spectator teleport location 1 2 3", source) == 0, "survival teleport denied");
            var previous = player.position();
            commands.execute("spectator", source);
            check(player.isSpectator(), "enter spectator");
            check(commands.execute("spectator teleport location 5 225 5", source) == 1, "viewer teleport");
            commands.execute("spectator", source);
            check(!player.isSpectator() && player.position().distanceToSqr(previous) < 0.01, "restore spectator location");
            check(commands.execute("player CFReceiver spawn at 7 224 7 facing 0 0 in minecraft:overworld in survival", admin) == 1, "XP receiver");
            receiver = server.getBotList().getBotByName("CFReceiver");
            restockBot(receiver);
            receiver.createPlayer = player.getUUID();
            CarpetOrgExperience.write(player, java.math.BigInteger.valueOf(101));
            CarpetOrgExperience.write(receiver, java.math.BigInteger.ZERO);
            check(commands.execute("xpTransfer CFOrg CFReceiver half", source) == 50, "half XP");
            check(CarpetOrgExperience.read(player).intValueExact() == 51 && CarpetOrgExperience.read(receiver).intValueExact() == 50, "conserved XP");
            check(commands.execute("xpTransfer CFOrg CFReceiver points 52", source) == 0 && CarpetOrgExperience.read(player).intValueExact() == 51, "insufficient XP");
            check(commands.execute("xpTransfer CFReceiver CFOrg points 7", source) == 7 && CarpetOrgExperience.read(player).intValueExact() == 58, "reverse XP");
            receiver.createPlayer = java.util.UUID.randomUUID();
            check(commands.execute("xpTransfer CFReceiver CFOrg all", source) == 0 && CarpetOrgExperience.read(receiver).intValueExact() == 43, "XP ownership");
            Bukkit.getLogger().info("[FAKE] PASS Org item shadowing, translated search, spectator origin, XP transfer, insufficient funds and ownership");
        } finally {
            rules.set("commandItemShadowing", "ops");
            rules.set("commandSpectator", "ops");
            rules.set("commandRuleSearch", "ops");
            rules.set("commandXpTransfer", "ops");
            if (receiver != null) {
                CarpetOrgExperience.write(receiver, java.math.BigInteger.ZERO);
                server.getBotList().removeBot(receiver, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false);
            }
        }
    }

    private void restockBot(ServerBot bot) throws Exception {
        var inventory = bot.getInventory();
        try {
            rules.set("fakePlayerAutoReplenishment", false);
            for (boolean network : List.of(false, true)) {
                rules.set("fakePlayerTicksLikeRealPlayer", network);
                rules.set("forceRestock", false);
                inventory.clearContent();
                inventory.setItem(2, new ItemStack(Items.STONE, 3));
                inventory.setItem(11, new ItemStack(Items.STONE, 40));
                bot.tick();
                bot.networkTick();
                check(inventory.getItem(2).getCount() == 3 && inventory.getItem(11).getCount() == 40,
                    "disabled fake-player restock, network=" + network);
                rules.set("forceRestock", true);
                bot.tick();
                bot.networkTick();
                check(inventory.getItem(2).getCount() == 43 && inventory.getItem(11).isEmpty()
                    && inventory.countItem(Items.STONE) == 43, "fake-player restock, network=" + network);
            }
            Bukkit.getLogger().info("[FAKE] PASS Carpet forceRestock in entity and network tick modes");
        } finally {
            inventory.clearContent();
            rules.set("forceRestock", false);
            rules.set("fakePlayerTicksLikeRealPlayer", false);
        }
    }

    private void shulkers(ServerPlayer player) throws Exception {
        var access = player.registryAccess();
        var pos = player.blockPosition().immutable();
        try {
            rules.set("largeShulkerBox", true);
            var block = new ShulkerBoxBlockEntity(pos, Blocks.SHULKER_BOX.defaultBlockState());
            check(block.getContainerSize() == 54 && block.getSlotsForFace(net.minecraft.core.Direction.UP).length == 54, "large box");
            block.setItem(53, new ItemStack(Items.GOLD_INGOT, 6));
            var tag = block.saveWithoutMetadata(access);
            var packed = new ItemStack(Items.SHULKER_BOX);
            packed.applyComponents(block.collectComponents());
            rules.set("largeShulkerBox", false);
            var restored = new ShulkerBoxBlockEntity(pos, Blocks.SHULKER_BOX.defaultBlockState());
            check(restored.getContainerSize() == 27, "default box");
            restored.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, access, tag));
            check(restored.getContainerSize() == 54 && restored.getItem(53).getCount() == 6, "restart block data");
            var placed = new ShulkerBoxBlockEntity(pos, Blocks.SHULKER_BOX.defaultBlockState());
            placed.applyComponentsFromItemStack(packed);
            check(placed.getContainerSize() == 54 && placed.getItem(53).getCount() == 6, "restart item data");

            rules.set("stackableShulkerBoxes", "false");
            rules.set("shulkerBoxStackable", true);
            var empty = new ItemStack(Items.SHULKER_BOX);
            check(empty.getMaxStackSize() == 64 && packed.getMaxStackSize() == 1, "empty only stacking");
            var single = new SimpleContainer(1);
            check(HopperBlockEntity.addItem(null, single, empty.copyWithCount(3), null).getCount() == 2
                && single.getItem(0).getCount() == 1 && AbstractContainerMenu.getRedstoneSignalFromContainer(single) == 15,
                "ORG hopper and comparator");
            rules.set("stackableShulkerBoxes", "8");
            check(empty.getMaxStackSize() == 8 && packed.getMaxStackSize() == 1, "Carpet stacking precedence");
            var wire = ItemOverstackUtils.encodeMaxStackSize(empty.copy());
            check(wire.get(DataComponents.MAX_STACK_SIZE) == 8, "wire limit");
            var decoded = ItemOverstackUtils.decodeMaxStackSize(wire);
            check(decoded.get(DataComponents.MAX_STACK_SIZE) == 1 && decoded.getMaxStackSize() == 8 && !decoded.has(DataComponents.CUSTOM_DATA), "wire cleanup");

            player.setItemInHand(InteractionHand.MAIN_HAND, packed);
            rules.set("quickShulker", true);
            check(CarpetOrgShulker.open(player, packed, null), "quick box");
            var menu = player.containerMenu;
            check(menu.getType() == MenuType.GENERIC_9x6 && menu.slots.size() == 90, "large quick menu");
            menu.clicked(81, 0, ContainerInput.PICKUP, player);
            check(menu.getCarried().isEmpty() && player.getMainHandItem() == packed, "menu source locked");
            menu.clicked(53, 0, ContainerInput.QUICK_MOVE, player);
            player.closeContainer();
            check(player.getInventory().countItem(Items.GOLD_INGOT) == 6 && packed.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).size() == 0, "high slot transfer");
            Bukkit.getLogger().info("[FAKE] PASS shulker NBT and component migration, stack rules, hopper, comparator, network limit and protected quick menu");
        } finally {
            player.closeContainer();
            player.getInventory().clearContent();
            rules.set("largeShulkerBox", false);
            rules.set("quickShulker", false);
            rules.set("stackableShulkerBoxes", "false");
            rules.set("shulkerBoxStackable", false);
        }
    }

    private void items(ServerPlayer player) throws Exception {
        var level = player.level();
        var inventory = player.getInventory();
        inventory.clearContent();
        try {
            rules.set("forceRestock", true);
            inventory.setItem(0, new ItemStack(Items.APPLE, 61));
            inventory.setItem(11, new ItemStack(Items.APPLE, 7));
            CarpetOrgGameplay.tick(player);
            check(inventory.getItem(0).getCount() == 64 && inventory.getItem(11).getCount() == 4, "hotbar restock");

            rules.set("noToolBreak", true);
            var tool = new ItemStack(Items.DIAMOND_PICKAXE);
            tool.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MENDING), 1);
            tool.setDamageValue(tool.getMaxDamage() - 1);
            player.setItemInHand(InteractionHand.MAIN_HAND, tool);
            check(CarpetOrgGameplay.withTool(player, tool, () -> player.getMainHandItem().isEmpty())
                && player.getMainHandItem() == tool, "scoped fragile mending tool");
            rules.set("blockDropsDirectlyEnterInventory", "custom");
            var drop = new ItemEntity(level, player.getX(), player.getY(), player.getZ(), new ItemStack(Items.IRON_INGOT, 3));
            check(!CarpetOrgGameplay.collectDrop(player, drop), "disabled personal pickup");
            player.getBukkitEntity().getPersistentDataContainer().set(new org.bukkit.NamespacedKey("leaves", "carpet_org_blockdropsdirectlyenterinventory"),
                org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
            check(CarpetOrgGameplay.collectDrop(player, drop) && drop.isRemoved() && inventory.countItem(Items.IRON_INGOT) == 3, "personal drop route");

            rules.set("itemPickupRangeExpand", 4);
            rules.set("itemPickupRangeExpandPlayerControl", true);
            var pickup = new ItemEntity(level, player.getX() + 3, player.getY(), player.getZ(), new ItemStack(Items.COPPER_INGOT));
            check(level.addFreshEntity(pickup), "temporary drop");
            try {
                CarpetOrgGameplay.expandPickup(player, player.getBoundingBox());
                check(!pickup.isRemoved(), "personal pickup control");
                rules.set("itemPickupRangeExpandPlayerControl", false);
                CarpetOrgGameplay.expandPickup(player, player.getBoundingBox());
                check(pickup.isRemoved() && inventory.countItem(Items.COPPER_INGOT) == 1, "expanded pickup");
            } finally {
                if (!pickup.isRemoved()) pickup.discard();
            }

            inventory.clearContent();
            rules.set("betterTotemOfUndying", "inventory");
            inventory.setItem(12, new ItemStack(Items.TOTEM_OF_UNDYING));
            var pending = CarpetOrgGameplay.findInventoryDeathProtection(player);
            inventory.setItem(12, new ItemStack(Items.DIAMOND));
            check(pending != null && !pending.consume().getAsBoolean() && inventory.getItem(12).is(Items.DIAMOND), "resurrection change veto");
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.TOTEM_OF_UNDYING), new ItemStack(Items.APPLE))));
            inventory.setItem(10, box);
            check(CarpetOrgGameplay.findInventoryDeathProtection(player) == null, "box disabled");
            rules.set("betterTotemOfUndying", "inventory_with_shulker_box");
            rules.set("totemOfUndyingInvincibleTime", true);
            player.setHealth(3);
            player.setInvulnerableTime(0);
            player.hurtServer(level, player.damageSources().generic(), 20F);
            var contents = box.get(DataComponents.CONTAINER);
            check(player.isAlive() && player.getHealth() == 1 && player.hasEffect(MobEffects.RESISTANCE)
                && contents != null && contents.itemCopies().allMatch(item -> item.isEmpty() || item.is(Items.APPLE)), "inventory totem");
            Bukkit.getLogger().info("[FAKE] PASS Org hotbar, fragile tools, pickup preference, drop routing and inventory totem");
        } finally {
            rules.set("noToolBreak", false);
            rules.set("betterTotemOfUndying", "vanilla");
            rules.set("totemOfUndyingInvincibleTime", false);
            rules.set("forceRestock", false);
            rules.set("blockDropsDirectlyEnterInventory", "false");
            rules.set("itemPickupRangeExpand", 0);
            rules.set("itemPickupRangeExpandPlayerControl", false);
            inventory.clearContent();
        }
    }

    private static void check(boolean passed, String detail) {
        if (!passed) throw new AssertionError("Carpet Org " + detail);
    }
}
