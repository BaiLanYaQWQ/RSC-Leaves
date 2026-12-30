package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.util.List;
import java.util.Optional;

final class CompatFakeActionTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private ServerBot actor;

    CompatFakeActionTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        var level = server.overworld();
        var viewer = PhaseTwoPlayer.create(level, "CFRecipe", new BlockPos(7, 224, 7));
        try {
            check(server.getCommands().getDispatcher().execute("player CFWorker spawn at 7 224 7 facing 0 0 in minecraft:overworld in survival",
                server.createCommandSourceStack().withSuppressedOutput()) == 1, "actor");
            actor = server.getBotList().getBotByName("CFWorker");
            var look = new org.leavesmc.leaves.bot.agent.actions.ServerLookAction();
            var api = new org.leavesmc.leaves.entity.bot.actions.CraftLookAction(look);
            var second = new org.leavesmc.leaves.bot.agent.actions.ServerLookAction();
            check(look.getPos() != second.getPos(), "isolated look action coordinates");
            var expected = new org.bukkit.util.Vector(8, 224, 7);
            api.setPos(expected.clone());
            check(api.getTarget() == null && api.setTarget(viewer.getBukkitEntity()).getTarget() == viewer.getBukkitEntity(), "track viewer");
            var savedLook = look.save(new net.minecraft.nbt.CompoundTag());
            check(savedLook.getDoubleOr("x", 0.0) == viewer.getX(), "save tracked location");
            check(api.setTarget(null).getTarget() == null, "clear look target");
            look.doTick(actor);
            look.doTick(actor);
            check(expected.equals(api.getPos()) && second.getPos().isZero(), "look position survives saving and repeated ticks");
            rules.set("commandPlayerAction", "false");
            check(command("craft one oak_log") == 0, "disabled");
            rules.set("commandPlayerAction", "ops");
            pathfinding();
            plant();
            bedrock();
            rules.set("fakePlayerMaxItemOperationCount", 1);
            rules.set("fakePlayerActionKeepItem", true);
            actor.getInventory().setItem(10, new ItemStack(Items.OAK_LOG, 4));
            check(command("craft one oak_log") == 1, "recipe");
            actor.carpetActions.tick();
            check(actor.getInventory().getItem(10).getCount() == 3 && countOutput() == 4, "single operation per tick");
            rules.set("fakePlayerMaxItemOperationCount", 3);
            actor.carpetActions.tick();
            check(actor.getInventory().getItem(10).getCount() == 1 && countOutput() == 12, "reserve last ingredient");
            rules.set("fakePlayerActionKeepItem", false);
            actor.carpetActions.tick();
            check(actor.getInventory().getItem(10).isEmpty() && countOutput() == 16, "consume last ingredient");
            var chest = new SimpleContainer(27);
            actor.openMenu(new SimpleMenuProvider((id, inventory, ignored) -> ChestMenu.threeRows(id, inventory, chest), Component.literal("test")));
            actor.getInventory().setItem(10, new ItemStack(Items.APPLE, 5));
            actor.getInventory().setItem(11, new ItemStack(Items.STONE, 4));
            check(command("fill apple false true") == 1, "fill command");
            actor.carpetActions.tick();
            check(chest.getItem(0).getCount() == 5 && actor.getInventory().getItem(10).isEmpty()
                && actor.getInventory().getItem(11).getCount() == 4, "filtered container transfer");
            check(command("empty apple") == 1, "empty command");
            actor.carpetActions.tick();
            check(chest.isEmpty() && actor.containerMenu == actor.inventoryMenu, "empty container");
            invalidMenuAndSpectator();
            mining();
            trade();
            for (var text : List.of("craft four minecraft:oak_planks", "craft nine iron_ingot",
                    "craft inventory oak_log air air air", "trade 1", "trade 2 void_trade",
                    "rename iron_sword \"Name 1\"", "enchanting iron_sword sharpness",
                    "stonecutting item stone 1", "sorting stone or apple at 8 224 8 9 224 9",
                    "librarian 8 224 8 specific mending max 30", "librarian 8 224 8 any low",
                    "fishing", "stop")) {
                check(command(text) == 1 && command("info") == 1, "action " + text);
                String saved = actor.carpetActions.save();
                actor.carpetActions.stop();
                actor.carpetActions.load(saved);
                check(actor.carpetActions.save().equals(saved), "persistent " + text);
            }
            actor.createPlayer = viewer.getUUID();
            rules.set("quickSettingFakePlayerCraft", "sneaking");
            rules.set("commandPlayerAction", "true");
            rules.set("openFakePlayerInventory", false);
            rules.set("openPlayerInventory", "false");
            viewer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CRAFTING_TABLE));
            viewer.interactOn(actor, InteractionHand.MAIN_HAND, Vec3.ZERO);
            check(viewer.containerMenu == viewer.inventoryMenu, "quick recipe requires sneak");
            viewer.setShiftKeyDown(true);
            check(viewer.interactOn(actor, InteractionHand.MAIN_HAND, Vec3.ZERO) == InteractionResult.SUCCESS
                && viewer.containerMenu instanceof CraftingMenu, "quick recipe");
            var menu = viewer.containerMenu;
            menu.getSlot(1).set(new ItemStack(Items.OAK_LOG));
            menu.clicked(0, 0, ContainerInput.PICKUP, viewer);
            check(menu.getCarried().isEmpty() && menu.getSlot(1).hasItem(), "recipe result protected");
            viewer.closeContainer();
            check(actor.carpetActions.get().kind().equals("craft_inventory")
                && viewer.getInventory().getNonEquipmentItems().stream().anyMatch(stack -> stack.is(Items.OAK_LOG)), "close returns ingredients");
            Bukkit.getLogger().info("[FAKE] PASS action permissions, craft output, reserve, limits, menu transfers, recipes and persisted action grammar");
        } finally {
            viewer.closeContainer();
            PhaseTwoPlayer.remove(viewer);
            if (actor != null) {
                actor.closeContainer();
                actor.getInventory().clearContent();
                server.getBotList().removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false);
                level.getEntitiesOfClass(ItemEntity.class, actor.getBoundingBox().inflate(2),
                    drop -> drop.getItem().is(Items.OAK_PLANKS) || drop.getItem().is(Items.APPLE)).forEach(ItemEntity::discard);
            }
            rules.set("commandPlayerAction", "ops");
            rules.set("quickSettingFakePlayerCraft", "false");
        }
    }

    private int countOutput() {
        return actor.level().getEntitiesOfClass(ItemEntity.class, actor.getBoundingBox().inflate(2),
            item -> item.getItem().is(Items.OAK_PLANKS)).stream().mapToInt(item -> item.getItem().getCount()).sum();
    }

    private void mining() throws Exception {
        var level = actor.level();
        var origin = actor.position();
        var target = actor.blockPosition().above(3);
        var old = level.getBlockState(target);
        var veto = new Veto();
        veto.cancelInteract = false;
        var dispatcher = server.getCommands().getDispatcher();
        var source = server.createCommandSourceStack().withSuppressedOutput();
        Bukkit.getPluginManager().registerEvents(veto, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            actor.getInventory().clearContent();
            actor.snapTo(target.getX() + 0.5, origin.y, target.getZ() + 0.5, 0.0F, -90.0F);
            check(actor.setGameMode(GameType.CREATIVE), "creative mining fixture");
            level.setBlock(target, Blocks.STONE.defaultBlockState(), 2 | 16);
            var hit = actor.getBlockHitResult();
            check(hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && hit.getBlockPos().equals(target)
                && level.mayInteract(actor, target), "dig fixture hit=" + hit.getBlockPos() + ", expected=" + target
                + ", allowed=" + level.mayInteract(actor, target) + ", eye=" + actor.getEyePosition());
            check(dispatcher.execute("player CFWorker mine once", source) == 1, "schedule creative dig");
            actor.tick();
            actor.networkTick();
            boolean creative = level.getBlockState(target).is(Blocks.STONE) && veto.harvests == 1;
            veto.cancelHarvest = false;
            check(dispatcher.execute("player CFWorker attack once", source) == 1, "schedule creative attack");
            actor.tick();
            actor.networkTick();
            creative &= level.getBlockState(target).isAir() && veto.harvests == 2 && veto.interactions == 2;
            check(actor.setGameMode(GameType.SURVIVAL), "survival mining fixture");
            veto.denyDamage = true;
            level.setBlock(target, Blocks.SLIME_BLOCK.defaultBlockState(), 2 | 16);
            check(dispatcher.execute("player CFWorker mine once", source) == 1, "schedule protected dig");
            actor.tick();
            actor.networkTick();
            check(creative && veto.damage == 1 && veto.harvests == 2 && level.getBlockState(target).is(Blocks.SLIME_BLOCK),
                "creative mining=" + creative + ", damage events=" + veto.damage + ", breaks=" + veto.harvests
                + ", left clicks=" + veto.interactions + ", hit=" + actor.getBlockHitResult().getBlockPos() + ", eye=" + actor.getEyePosition());
            veto.denyDamage = false;
            level.setBlock(target, Blocks.STONE.defaultBlockState(), 2 | 16);
            check(dispatcher.execute("player CFWorker mine continuous", source) == 1, "schedule survival dig");
            actor.tick();
            actor.networkTick();
            check(target.equals(actor.gameMode.carpetGetBreakingBlock()) && veto.damage == 2, "survival break started");
            actor.stopCarpetActions();
            actor.tick();
            actor.networkTick();
            check(actor.gameMode.carpetGetBreakingBlock() == null && level.getBlockState(target).is(Blocks.STONE), "abort survival dig");
        } finally {
            HandlerList.unregisterAll(veto);
            actor.stopCarpetActions();
            actor.setGameMode(GameType.SURVIVAL);
            actor.snapTo(origin, 0.0F, 0.0F);
            level.setBlock(target, old, 2 | 16);
        }
    }

    private void invalidMenuAndSpectator() throws Exception {
        var chest = new SimpleContainer(27) {
            @Override public boolean stillValid(net.minecraft.world.entity.player.Player player) {
                return player.distanceToSqr(7, 224, 7) <= 64;
            }
        };
        var origin = actor.position();
        var cow = new Cow(EntityTypes.COW, server.overworld());
        var veto = new Veto();
        Bukkit.getPluginManager().registerEvents(veto, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            actor.getInventory().clearContent();
            actor.openMenu(new SimpleMenuProvider((id, inventory, ignored) -> ChestMenu.threeRows(id, inventory, chest), Component.literal("range")));
            check(actor.containerMenu instanceof ChestMenu && actor.containerMenu.stillValid(actor), "open nearby chest");
            actor.getInventory().setItem(10, new ItemStack(Items.APPLE, 5));
            actor.snapTo(origin.add(16, 0, 0));
            check(!actor.containerMenu.stillValid(actor) && command("fill apple false true") == 1, "out-of-range chest");
            actor.carpetActions.tick();
            actor.tick();
            boolean closed = chest.isEmpty() && actor.getInventory().getItem(10).getCount() == 5
                && actor.containerMenu == actor.inventoryMenu;
            actor.carpetActions.stop();
            actor.closeContainer();
            actor.snapTo(origin.x, origin.y, origin.z, 0.0F, 20.0F);
            cow.snapTo(origin.add(0, 0, 2));
            check(server.overworld().addFreshEntity(cow), "spawn target");
            actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            actor.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.APPLE));
            var dispatcher = server.getCommands().getDispatcher();
            var source = server.createCommandSourceStack().withSuppressedOutput();
            check(dispatcher.execute("player CFWorker attack continuous", source) == 1
                && dispatcher.execute("player CFWorker swapHands once", source) == 1, "queue before mode change");
            check(actor.setGameMode(GameType.SPECTATOR) && actor.getEntityHitResult() != null
                && actor.getEntityHitResult().getEntity() == cow, "spectator target");
            float health = cow.getHealth();
            actor.tick();
            actor.networkTick();
            boolean safe = health == cow.getHealth() && actor.getMainHandItem().is(Items.IRON_SWORD);
            check(closed && safe, "out-of-range menu closed=" + closed + ", spectator damage=" + (health - cow.getHealth())
                + ", main=" + actor.getMainHandItem());
            check(actor.setGameMode(GameType.SURVIVAL), "resume survival");
            actor.tick();
            actor.networkTick();
            check(cow.getHealth() < health && veto.swaps == 0 && actor.getMainHandItem().is(Items.IRON_SWORD),
                "continuous attack resumes but skipped swap does not replay");
            actor.stopCarpetActions();
            check(dispatcher.execute("player CFWorker swapHands once", source) == 1, "schedule vetoed swap");
            actor.tick();
            actor.networkTick();
            check(veto.swaps == 1 && actor.getMainHandItem().is(Items.IRON_SWORD)
                && actor.getOffhandItem().is(Items.APPLE), "plugin veto of survival hand swap, events=" + veto.swaps
                + ", main=" + actor.getMainHandItem() + ", off=" + actor.getOffhandItem() + ", actions=" + actor.getBotActions().size());
        } finally {
            HandlerList.unregisterAll(veto);
            actor.stopCarpetActions();
            actor.carpetActions.stop();
            actor.closeContainer();
            actor.setGameMode(GameType.SURVIVAL);
            actor.snapTo(origin);
            actor.getInventory().clearContent();
            cow.discard();
        }
    }

    private void trade() throws Exception {
        var villager = new Villager(EntityTypes.VILLAGER, server.overworld());
        var inventory = actor.getInventory();
        inventory.clearContent();
        try {
            villager.snapTo(actor.position());
            check(server.overworld().addFreshEntity(villager), "spawn trade partner");
            var offers = new MerchantOffers();
            var offer = new MerchantOffer(new ItemCost(Items.EMERALD, 2), Optional.of(new ItemCost(Items.BOOK)),
                new ItemStack(Items.COMPASS), 10, 0, 0.0F);
            offers.add(offer);
            villager.setOffers(offers);
            villager.setTradingPlayer(actor);
            villager.openTradingScreen(actor, Component.literal("trade"), 1);
            check(actor.containerMenu instanceof MerchantMenu, "open fake player trade menu");
            rules.set("fakePlayerActionKeepItem", true);
            rules.set("fakePlayerShulkerBoxItemHandling", false);
            inventory.setItem(10, new ItemStack(Items.EMERALD, 3));
            inventory.setItem(11, new ItemStack(Items.BOOK, 2));
            check(command("trade 1") == 1, "assign trade");
            actor.carpetActions.tick();
            check(offer.getUses() == 1 && inventory.getItem(10).getCount() == 1 && inventory.getItem(11).getCount() == 1,
                "keep last item in each trade source");
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.EMERALD, 2), new ItemStack(Items.BOOK))));
            inventory.setItem(12, box);
            actor.carpetActions.tick();
            check(offer.getUses() == 1, "blocked trade without box access");
            rules.set("fakePlayerShulkerBoxItemHandling", true);
            actor.carpetActions.tick();
            check(offer.getUses() == 2 && inventory.getItem(10).getCount() == 1 && inventory.getItem(11).getCount() == 1
                && inventory.getItem(12).get(DataComponents.CONTAINER).itemCopies().allMatch(ItemStack::isEmpty),
                "supply both trade costs from shulker box");
            rules.set("fakePlayerActionKeepItem", false);
            actor.carpetActions.tick();
            check(offer.getUses() == 2 && actor.containerMenu.getSlot(0).getItem().getCount() == 1, "partial trade payment");
            inventory.setItem(10, new ItemStack(Items.EMERALD));
            actor.carpetActions.tick();
            check(offer.getUses() == 3 && inventory.getItem(10).isEmpty() && inventory.getItem(11).isEmpty(), "complete partial payment");
        } finally {
            actor.carpetActions.stop();
            actor.closeContainer();
            inventory.clearContent();
            villager.discard();
            actor.level().getEntitiesOfClass(ItemEntity.class, actor.getBoundingBox().inflate(2),
                drop -> drop.getItem().is(Items.COMPASS)).forEach(ItemEntity::discard);
            rules.set("fakePlayerShulkerBoxItemHandling", false);
            rules.set("fakePlayerActionKeepItem", false);
        }
    }

    private static final class Veto implements Listener {
        boolean cancelInteract = true, cancelPlace = true, cancelHarvest = true;
        int interactions;
        int swaps;
        int damage;
        boolean denyDamage;

        @EventHandler public void damage(org.bukkit.event.block.BlockDamageEvent event) {
            if (event.getPlayer().getName().equals("CFWorker")) {
                damage++;
                if (denyDamage) event.setCancelled(true);
            }
        }

        @EventHandler public void swap(org.bukkit.event.player.PlayerSwapHandItemsEvent event) {
            if (event.getPlayer().getName().equals("CFWorker")) {
                swaps++;
                event.setCancelled(true);
            }
        }

        @EventHandler public void interact(PlayerInteractEvent event) {
            if (event.getPlayer().getName().equals("CFWorker")) {
                interactions++;
                if (cancelInteract) event.setCancelled(true);
            }
        }
        int places, harvests;

        @EventHandler public void place(BlockPlaceEvent event) {
            if (event.getPlayer().getName().equals("CFWorker")) {
                places++;
                if (cancelPlace) event.setCancelled(true);
            }
        }

        @EventHandler public void breakBlock(BlockBreakEvent event) {
            if (event.getPlayer().getName().equals("CFWorker")) {
                harvests++;
                if (cancelHarvest) event.setCancelled(true);
            }
        }
    }

    private void bedrock() throws Exception {
        String cube = "bedrock cuboid 9 223 7 9 223 7";
        if (!org.leavesmc.leaves.carpet.CarpetOrgFinder.hidden()) {
            check(command(cube) == 0, "hidden bedrock disabled");
            return;
        }
        var level = actor.level();
        var foundation = new BlockPos(9, 223, 7);
        var up = foundation.above();
        var blocks = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        var veto = new Veto();
        veto.cancelInteract = false;
        Bukkit.getPluginManager().registerEvents(veto, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            for (var pos : BlockPos.betweenClosed(foundation.offset(-1, 0, -1), foundation.offset(1, 2, 1))) {
                blocks.put(pos.immutable(), level.getBlockState(pos));
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2 | 16);
            }
            level.setBlock(foundation, Blocks.BEDROCK.defaultBlockState(), 2 | 16);
            var down = Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.DOWN);
            level.setBlock(up, down, 2 | 16);
            if (!io.papermc.paper.configuration.GlobalConfiguration.get().unsupportedSettings.allowPermanentBlockBreakExploits) {
                check(!down.triggerEvent(level, up, 1, Direction.UP.get3DDataValue())
                    && level.getBlockState(foundation).is(Blocks.BEDROCK), "unrelated retraction remains protected");
            }
            level.setBlock(up, Blocks.AIR.defaultBlockState(), 2 | 16);
            actor.getInventory().setItem(11, new ItemStack(Items.PISTON, 5));
            actor.getInventory().setItem(12, new ItemStack(Items.LEVER, 2));
            check(command("bedrock cylinder 9 223 7 1 2 true true") == 1 && command("info") == 1, "hidden cylinder");
            String saved = actor.carpetActions.save();
            actor.carpetActions.stop();
            actor.carpetActions.load(saved);
            var spec = actor.carpetActions.get().bedrock();
            check(spec != null && spec.ai() && spec.recycle() && spec.selection().center().equals(foundation)
                && spec.selection().radius() == 1 && spec.selection().height() == 2, "bedrock cylinder persistence");
            actor.carpetActions.tick();
            check(command(cube) == 1, "hidden cuboid");
            actor.carpetActions.tick();
            check(veto.places == 1 && level.getBlockState(up).isAir() && level.getBlockState(foundation).is(Blocks.BEDROCK),
                "bedrock placement veto");
            veto.cancelPlace = false;
            actor.carpetActions.tick();
            check(level.getBlockState(up).is(Blocks.PISTON) && level.getBlockState(up).getValue(PistonBaseBlock.FACING) == Direction.UP,
                "bedrock piston placement");
            check(command("stop") == 1, "stop bedrock");
            Bukkit.getLogger().info("[FAKE] PASS bedrock regions, job persistence, placement veto and unrelated piston protection");
        } finally {
            HandlerList.unregisterAll(veto);
            actor.carpetActions.stop();
            actor.getInventory().clearContent();
            blocks.forEach((pos, state) -> level.setBlock(pos, state, 2 | 16));
            level.clearBlockEvents(BoundingBox.fromCorners(foundation.offset(-1, 0, -1), foundation.offset(1, 2, 1)));
        }
    }

    private void plant() throws Exception {
        if (!org.leavesmc.leaves.carpet.CarpetOrgFinder.hidden()) {
            check(command("plant") == 0, "hidden plant disabled");
            return;
        }
        var level = actor.level();
        var soil = new BlockPos(9, 223, 7);
        var crop = soil.above();
        var oldSoil = level.getBlockState(soil);
        var oldCrop = level.getBlockState(crop);
        var veto = new Veto();
        Bukkit.getPluginManager().registerEvents(veto, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            level.setBlock(soil, Blocks.FARMLAND.defaultBlockState(), 2 | 16);
            level.setBlock(crop, Blocks.AIR.defaultBlockState(), 2 | 16);
            actor.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.WHEAT_SEEDS, 3));
            check(command("plant") == 1 && command("info") == 1, "start plant");
            actor.carpetActions.tick();
            check(veto.interactions == 1 && veto.places == 0 && level.getBlockState(crop).isAir(), "player interact veto");
            veto.cancelInteract = false;
            actor.carpetActions.tick();
            check(veto.places == 1 && level.getBlockState(crop).isAir() && actor.getOffhandItem().getCount() == 3, "plant veto");
            veto.cancelPlace = false;
            actor.carpetActions.tick();
            check(level.getBlockState(crop).is(Blocks.WHEAT) && actor.getOffhandItem().getCount() == 2, "plant");
            String saved = actor.carpetActions.save();
            actor.carpetActions.stop();
            actor.carpetActions.load(saved);
            check(actor.carpetActions.get().kind().equals("plant"), "plant persistence");
            var ripe = Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7);
            level.setBlock(crop, ripe, 2 | 16);
            // Paper fires BlockDamageEvent before an instant crop break. Exercise the two vetoes independently.
            veto.denyDamage = true;
            actor.carpetActions.tick();
            check(veto.damage == 1 && veto.harvests == 0 && level.getBlockState(crop) == ripe,
                "crop damage veto, damage=" + veto.damage + ", breaks=" + veto.harvests);
            veto.denyDamage = false;
            actor.carpetActions.tick();
            check(veto.damage == 2 && veto.harvests == 1 && level.getBlockState(crop) == ripe,
                "harvest veto, damage=" + veto.damage + ", breaks=" + veto.harvests);
            veto.cancelHarvest = false;
            actor.carpetActions.tick();
            check(veto.damage == 3 && veto.harvests == 2 && level.getBlockState(crop).isAir(),
                "harvest, damage=" + veto.damage + ", breaks=" + veto.harvests);
            check(command("stop") == 1, "stop plant");
            Bukkit.getLogger().info("[FAKE] PASS hidden plant, seed accounting, damage and break vetoes, harvest and persistence");
        } finally {
            HandlerList.unregisterAll(veto);
            actor.carpetActions.stop();
            actor.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            level.setBlock(crop, oldCrop, 2 | 16);
            level.setBlock(soil, oldSoil, 2 | 16);
            for (var drop : level.getEntitiesOfClass(ItemEntity.class, actor.getBoundingBox().inflate(4),
                    item -> item.getItem().is(Items.WHEAT_SEEDS) || item.getItem().is(Items.WHEAT))) drop.discard();
        }
    }

    private void pathfinding() throws Exception {
        if (!org.leavesmc.leaves.carpet.CarpetOrgFinder.hidden()) {
            check(command("goto block 12 224 7") == 0, "hidden command disabled");
            return;
        }
        var level = actor.level();
        var floor = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        try {
            for (int x = 5; x < 15; ++x) for (int z = 5; z < 10; ++z) {
                var pos = new BlockPos(x, 223, z);
                floor.put(pos, level.getBlockState(pos));
                level.setBlock(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2 | 16);
            }
            actor.setOnGround(true);
            check(command("goto block 12 224 7") == 1 && command("info") == 1, "hidden goto");
            for (int i = 0; i < 4; ++i) actor.carpetActions.tick();
            check(actor.zza > 0 && actor.carpetActions.get().kind().equals("goto")
                    && actor.carpetActions.save().contains("stop"), "active path is transient");
            check(command("stop") == 1 && actor.zza == 0 && !actor.isShiftKeyDown(), "path cancellation");
            Bukkit.getLogger().info("[FAKE] PASS hidden goto path, movement, stop and transient save");
        } finally {
            actor.carpetActions.stop();
            floor.forEach((pos, state) -> level.setBlock(pos, state, 2 | 16));
        }
    }

    private int command(String text) throws Exception {
        try {
            return server.getCommands().getDispatcher().execute("playerAction CFWorker " + text, server.createCommandSourceStack().withSuppressedOutput());
        } catch (CommandSyntaxException rejected) {
            return 0;
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet Org action " + detail);
    }
}
