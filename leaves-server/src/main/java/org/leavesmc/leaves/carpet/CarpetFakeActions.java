// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1; copyright (c) 2024 fcsailboat.
package org.leavesmc.leaves.carpet;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.ServerBreakBlockAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.commands.CommandBuildContext;

/**
 * Org item-operation actions run entirely on the fake player's owner, through native menus.
 */
public final class CarpetFakeActions {
    public record Filter(String expression, Predicate<ItemStack> predicate) implements Predicate<ItemStack> {
        @Override
        public boolean test(ItemStack stack) {
            return predicate.test(stack);
        }
    }

    public static final Filter EMPTY = new Filter("minecraft:air", ItemStack::isEmpty);
    public static final Filter ANY = new Filter("*", stack -> !stack.isEmpty());

    public record Librarian(BlockPos jobSite, int minLevel, int maxPrice, CarpetFakeLibrarianSearch.PriceLevel priceLevel,
                            BlockPos from, BlockPos to, long startTime, int refreshCount) {
        public Librarian(BlockPos jobSite, int minLevel, int maxPrice) {
            this(jobSite, minLevel, maxPrice, null, null, null, 0, 0);
        }

        public Librarian {
            jobSite = jobSite.immutable();
            if (from != null) from = from.immutable();
            if (to != null) to = to.immutable();
        }

        public String mode() {
            return priceLevel == null ? "specific" : from == null ? "any" : "missing";
        }
    }

    public record Bedrock(CarpetOrgHiddenBedrockSelection selection, boolean ai, boolean recycle) {}

    public record Action(String kind, List<Filter> filters, int index, String name, Holder<Enchantment> enchantment,
                         boolean dropOther, boolean moreContainer, boolean voidTrade, Vec3 selected, Vec3 other,
                         Librarian librarian, Bedrock bedrock) {
        public Action(String kind, List<Filter> filters, int index, String name, Holder<Enchantment> enchantment, boolean dropOther,
                      boolean moreContainer, boolean voidTrade, Vec3 selected, Vec3 other, Librarian librarian) {
            this(kind, filters, index, name, enchantment, dropOther, moreContainer, voidTrade, selected, other, librarian, null);
        }

        static Action bedrock(CarpetOrgHiddenBedrockSelection selection, boolean ai, boolean recycle) {
            return new Action("bedrock", List.of(), 0, "", null, false, false, false, Vec3.ZERO, Vec3.ZERO, null,
                new Bedrock(selection, ai, recycle));
        }

        public Action(String kind, List<Filter> filters, int index, String name, Holder<Enchantment> enchantment, boolean dropOther, boolean moreContainer, boolean voidTrade, Vec3 selected, Vec3 other) {
            this(kind, filters, index, name, enchantment, dropOther, moreContainer, voidTrade, selected, other, null);
        }

        public Action {
            filters = List.copyOf(filters);
        }

        public static Action simple(String kind, List<Filter> filters) {
            return new Action(kind, filters, 0, "", null, false, false, false, Vec3.ZERO, Vec3.ZERO);
        }
    }

    private final ServerBot bot;
    private Action current = Action.simple("stop", List.of());
    private int timer;
    private int refreshed;
    private long start;
    private ServerBreakBlockAction mining;
    private CarpetOrgHiddenEngine hidden;
    private CarpetOrgHiddenPathfinder pathfinder;
    private BlockPos gotoTarget;
    private java.util.UUID following;
    private net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> gotoLevel;
    private boolean pathStarted;

    public CarpetFakeActions(ServerBot bot) { this.bot = bot; }

    public void set(Action action) {
        if (hidden != null) hidden.close();
        hidden = null;
        if (pathfinder != null) pathfinder.stop();
        pathfinder = null;
        following = null;
        gotoLevel = null;
        gotoTarget = null;
        pathStarted = false;
        if (mining != null) mining.setCancelled(true);
        mining = null;
        if (action.kind.equals("plant")) {
            if (CarpetOrgFinder.hidden()) hidden = new CarpetOrgHiddenPlant(bot);
            else action = Action.simple("stop", List.of());
        }
        if (action.bedrock != null) {
            if (CarpetOrgFinder.hidden()) {
                var spec = action.bedrock;
                hidden = new CarpetOrgHiddenBedrock(bot, spec.selection(), spec.ai(), spec.recycle());
            } else action = Action.simple("stop", List.of());
        }
        current = action;
        timer = 0;
        start = action.librarian == null ? 0 : action.librarian.startTime;
        refreshed = action.librarian == null ? 0 : action.librarian.refreshCount;
    }

    public void stop() { set(Action.simple("stop", List.of())); }

    List<net.minecraft.network.chat.Component> info(CarpetOrgTranslations text) {
        if (hidden != null) return hidden.info(text);
        if (gotoTarget != null) {
            var entity = following == null ? null : bot.level().getEntity(following);
            var destination = entity == null ? CarpetOrgHiddenEngine.coordinates(gotoTarget) : entity.getDisplayName();
            return List.of(text.message("carpet-org-addition.command.playerAction.goto.info." + (entity == null ? "block" : "entity"),
                entity == null ? "%s is moving to %s" : "%s is following %s", bot.getDisplayName(), destination));
        }
        return new CarpetOrgPlayerActionInfo(text).info(bot, get());
    }

    public boolean goTo(BlockPos destination, net.minecraft.world.entity.Entity entity) {
        if (!CarpetOrgFinder.hidden() || entity == bot || entity != null && (entity.level() != bot.level() || entity.isRemoved())
                || !bot.level().isInWorldBounds(destination) || !bot.level().getWorldBorder().isWithinBounds(destination)) return false;
        set(Action.simple("goto", List.of()));
        bot.stopCarpetMovement();
        gotoTarget = destination.immutable();
        gotoLevel = bot.level().dimension();
        following = entity == null ? null : entity.getUUID();
        pathfinder = new CarpetOrgHiddenPathfinder(() -> bot, () -> java.util.Optional.ofNullable(gotoTarget));
        return true;
    }

    private void move() {
        if (pathfinder == null || !bot.level().dimension().equals(gotoLevel)) {
            stop();
            return;
        }
        if (following != null) {
            var entity = bot.level().getEntity(following);
            if (entity == null || entity.isRemoved() || !entity.isAlive()) {
                stop();
                return;
            }
            gotoTarget = entity.blockPosition().immutable();
        } else if (pathStarted && pathfinder.isFinished()) {
            stop();
            return;
        }
        pathStarted = true;
        pathfinder.tick();
    }

    public Action get() {
        var spec = current.librarian;
        if (spec == null) return current;
        return new Action("librarian", List.of(), 0, "", current.enchantment, false, false, false, Vec3.ZERO, Vec3.ZERO,
            new Librarian(spec.jobSite, spec.minLevel, spec.maxPrice, spec.priceLevel, spec.from, spec.to, start, refreshed));
    }

    public String save() { return CarpetFakeActionCodec.write(get()).toString(); }

    public void load(String raw) {
        if (raw.isEmpty()) return;
        try {
            var access = CommandBuildContext.simple(bot.registryAccess(), bot.level().enabledFeatures());
            set(CarpetFakeActionCodec.read(JsonParser.parseString(raw).getAsJsonObject(), access));
        } catch (Exception failure) {
            stop();
            com.mojang.logging.LogUtils.getLogger().warn("Discarding invalid saved action for {}", bot.getScoreboardName(), failure);
        }
    }

    // The script is saved separately. Its transient lectern break must never resume as free mining.
    public boolean owns(org.leavesmc.leaves.bot.agent.actions.AbstractBotAction<?> action) { return action == mining; }

    public boolean fishing() { return current.kind.equals("fishing"); }

    public void tick() {
        if (current.kind.equals("stop") || bot.isRemoved() || bot.isDeadOrDying() || bot.isSpectator()) return;
        var selected = current;
        var menu = selected.kind.equals("craft_inventory") ? bot.inventoryMenu : bot.containerMenu;
        if (!menu.getCarried().isEmpty()) return;
        try {
            if (hidden != null) {
                if (!hidden.advance()) stop();
                return;
            }
            if (selected.kind.equals("goto")) {
                move();
            } else if (selected.kind.equals("fishing")) {
                fish();
            } else if (selected.kind.equals("librarian")) {
                librarian();
            } else if (selected.kind.equals("sorting")) {
                sortItems();
            } else if (selected.kind.equals("empty") || selected.kind.equals("fill")) {
                transfer(menu);
            } else {
                int maximum = GeneralCompatConfig.fakePlayerMaxItemOperationCount;
                int bound = maximum < 0 ? 1200 : Math.min(1200, maximum);
                for (int i = 0; i < bound && current == selected && live(menu); i++) {
                    boolean done = switch (selected.kind) {
                        case "craft_inventory", "craft_table" -> craft(menu);
                        case "stonecutting" -> stonecut(menu);
                        case "trade" -> trade(menu);
                        case "rename", "enchanting" -> anvil(menu);
                        default -> false;
                    };
                    if (!done || !menu.getCarried().isEmpty()) break;
                }
            }
        } catch (RuntimeException failure) {
            stop();
            com.mojang.logging.LogUtils.getLogger().warn("Stopping Carpet action {} for {}", selected.kind, bot.getScoreboardName(), failure);
        }
    }

    private boolean live(AbstractContainerMenu menu) {
        return !bot.isRemoved() && !bot.isDeadOrDying() && !bot.isSpectator()
            && (menu == bot.inventoryMenu || bot.containerMenu == menu && menu.stillValid(bot));
    }

    private void click(AbstractContainerMenu menu, int slot, int button, ContainerInput type) {
        if (live(menu)) menu.clicked(slot, button, type, bot);
    }

    private void clear(AbstractContainerMenu menu, int slot) {
        if (!menu.getSlot(slot).hasItem()) return;
        click(menu, slot, 0, ContainerInput.PICKUP);
        if (live(menu) && !menu.getCarried().isEmpty()) {
            var carried = menu.getCarried();
            menu.setCarried(ItemStack.EMPTY);
            bot.getInventory().placeItemBackInInventory(carried, Prediction.SERVER_ONLY);
        }
    }

    /** Fill exactly one ingredient through the active menu, observing stack limits and the source reservation. */
    private boolean supply(AbstractContainerMenu menu, int destination, Predicate<ItemStack> filter) {
        var target = menu.getSlot(destination);
        if (target.hasItem()) {
            if (filter.test(target.getItem())) return true;
            clear(menu, destination);
            if (!live(menu) || target.hasItem()) return false;
        }
        if (filter.test(ItemStack.EMPTY)) return true;
        return supplyOne(menu, destination, filter);
    }

    private boolean supplyOne(AbstractContainerMenu menu, int destination, Predicate<ItemStack> filter) {
        var target = menu.getSlot(destination);
        int before = target.getItem().getCount();
        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (slot.container != bot.getInventory() || slot.getContainerSlot() >= 36 || !slot.hasItem() || !slot.mayPickup(bot)) continue;
            var stack = slot.getItem();
            if (!filter.test(stack) || !target.mayPlace(stack)) continue;
            if (GeneralCompatConfig.fakePlayerActionKeepItem && stack.getMaxStackSize() > 1 && stack.getCount() == 1) continue;
            click(menu, i, 0, ContainerInput.PICKUP);
            if (menu.getCarried().isEmpty()) continue;
            click(menu, destination, 1, ContainerInput.PICKUP);
            if (!menu.getCarried().isEmpty()) click(menu, i, 0, ContainerInput.PICKUP);
            return live(menu) && menu.getCarried().isEmpty() && target.getItem().getCount() > before;
        }
        if (GeneralCompatConfig.fakePlayerShulkerBoxItemHandling) {
            for (var box : bot.getInventory().getNonEquipmentItems()) {
                ItemStack item = extractBox(box, stack -> filter.test(stack) && target.mayPlace(stack), 1);
                if (item.isEmpty()) continue;
                menu.setCarried(item);
                click(menu, destination, 0, ContainerInput.PICKUP);
                if (live(menu) && !menu.getCarried().isEmpty()) {
                    var left = menu.getCarried();
                    menu.setCarried(ItemStack.EMPTY);
                    bot.getInventory().placeItemBackInInventory(left, Prediction.SERVER_ONLY);
                }
                return live(menu) && target.getItem().getCount() > before;
            }
        }
        return false;
    }

    private ItemStack extractBox(ItemStack box, Predicate<ItemStack> filter, int count) {
        if (!box.is(net.minecraft.tags.ItemTags.SHULKER_BOXES) || box.getCount() > 1 && bot.getInventory().getFreeSlot() < 0)
            return ItemStack.EMPTY;
        var contents = new ArrayList<>(box.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).itemCopies().toList());
        for (var item : contents) {
            if (item.isEmpty() || !filter.test(item)) continue;
            var selected = item.split(Math.min(count, item.getCount()));
            var changed = box.getCount() == 1 ? box : box.split(1);
            changed.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
            if (changed != box) bot.getInventory().placeItemBackInInventory(changed, Prediction.SERVER_ONLY);
            bot.getInventory().setChanged();
            return selected;
        }
        return ItemStack.EMPTY;
    }

    private boolean collect(AbstractContainerMenu menu, int result) {
        if (!live(menu) || !menu.getCarried().isEmpty() || !menu.getSlot(result).hasItem() || !menu.getSlot(result).mayPickup(bot)) return false;
        click(menu, result, 0, ContainerInput.PICKUP);
        if (!live(menu) || menu.getCarried().isEmpty()) return false;
        ItemStack output = menu.getCarried();
        menu.setCarried(ItemStack.EMPTY);
        bot.drop(output, false, Prediction.SERVER_ONLY);
        return true;
    }

    private boolean craft(AbstractContainerMenu menu) {
        int size = current.filters.size();
        if (size == 4 && !(menu instanceof InventoryMenu) || size == 9 && !(menu instanceof CraftingMenu)) return false;
        for (int i = 0; i < size; i++) if (!supply(menu, i + 1, current.filters.get(i))) return false;
        menu.slotsChanged(menu.getSlot(1).container);
        if (collect(menu, 0)) return true;
        stop();
        return false;
    }

    private boolean stonecut(AbstractContainerMenu menu) {
        if (!(menu instanceof StonecutterMenu cutter) || !supply(menu, 0, current.filters.getFirst())) return false;
        if (!cutter.clickMenuButton(bot, current.index) || !collect(menu, 1)) {
            stop();
            return false;
        }
        return true;
    }

    private boolean supplyTradeCost(MerchantMenu menu, int destination, ItemStack cost) {
        var target = menu.getSlot(destination);
        if (target.hasItem() && !ItemStack.isSameItemSameComponents(target.getItem(), cost)) {
            clear(menu, destination);
            if (!live(menu) || target.hasItem()) return false;
        }
        if (cost.isEmpty()) return true;
        Predicate<ItemStack> matches = stack -> ItemStack.isSameItemSameComponents(stack, cost);
        while (target.getItem().getCount() < cost.getCount()) {
            if (!supplyOne(menu, destination, matches) || !matches.test(target.getItem())) return false;
        }
        return true;
    }

    private boolean trade(AbstractContainerMenu menu) {
        if (!(menu instanceof MerchantMenu merchant)) return false;
        if (current.voidTrade) {
            var seller = ((org.bukkit.craftbukkit.inventory.CraftMerchant) merchant.getBukkitView().getMerchant()).getMerchant();
            if (seller instanceof net.minecraft.world.entity.Entity entity && !entity.isRemoved()) {
                timer = 1;
                return false;
            }
            if (timer > 0) { --timer; return false; }
        }
        int index = current.index;
        if (index < 0 || index >= merchant.getOffers().size()) { stop(); return false; }
        var offer = merchant.getOffers().get(index);
        if (offer.isOutOfStock()) return false;
        merchant.setSelectionHint(index);
        // Vanilla autofill empties source stacks and cannot draw ingredients from a shulker box.
        if (!supplyTradeCost(merchant, 0, offer.getCostA()) || !supplyTradeCost(merchant, 1, offer.getCostB())) return false;
        var output = menu.getSlot(2);
        if (!ItemStack.isSameItemSameComponents(output.getItem(), offer.getResult()) || !collect(menu, 2)) {
            if (current.voidTrade && live(menu)) bot.closeContainer();
            return false;
        }
        return true;
    }

    private boolean anvil(AbstractContainerMenu menu) {
        if (!(menu instanceof AnvilMenu anvil)) {
            if (++timer < 10) return false;
            timer = 0;
            var hit = bot.getBlockHitResult();
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && bot.level().getBlockState(hit.getBlockPos()).is(BlockTags.ANVIL)) {
                bot.scheduleCarpetAction(new ServerUseItemAutoAction(), bot.getBukkitEntity());
            }
            return false;
        }
        var filter = current.filters.getFirst();
        if (current.kind.equals("rename")) {
            if (!supply(menu, 0, item -> filter.test(item) && !item.getHoverName().getString().equals(current.name))) return false;
            clear(menu, 1);
            anvil.setItemName(current.name);
        } else {
            var enchantment = current.enchantment;
            if (!supply(menu, 0, item -> filter.test(item) && EnchantmentHelper.canStoreEnchantments(item)
                    && (enchantment.value().canEnchant(item) || bot.hasInfiniteMaterials() || item.is(Items.ENCHANTED_BOOK))
                    && EnchantmentHelper.getEnchantmentsForCrafting(item).keySet().stream().allMatch(other ->
                        !other.equals(enchantment) && Enchantment.areCompatible(other, enchantment)))) return false;
            if (!supply(menu, 1, item -> item.is(Items.ENCHANTED_BOOK)
                    && EnchantmentHelper.getEnchantmentsForCrafting(item).getLevel(enchantment) > 0)) return false;
        }
        return collect(menu, 2);
    }

    private void transfer(AbstractContainerMenu menu) {
        if (menu instanceof InventoryMenu || !live(menu)) return;
        boolean fill = current.kind.equals("fill");
        if (fill && !(menu instanceof ShulkerBoxMenu || current.moreContainer && (menu instanceof ChestMenu
            || menu instanceof HopperMenu || menu instanceof DispenserMenu || menu instanceof CrafterMenu))) return;
        var filter = current.filters.getFirst();
        for (int i = 0; i < menu.slots.size() && live(menu); i++) {
            var slot = menu.getSlot(i);
            if (slot.container instanceof Inventory != fill || !slot.hasItem() || !slot.mayPickup(bot)) continue;
            if (fill && filter.test(slot.getItem()) && (!(menu instanceof ShulkerBoxMenu) || slot.getItem().getItem().canFitInsideContainerItems())) {
                var before = slot.getItem().copy();
                click(menu, i, 0, ContainerInput.QUICK_MOVE);
                if (ItemStack.matches(before, slot.getItem())) { bot.closeContainer(); return; }
            } else if (fill ? current.dropOther : filter.test(slot.getItem())) {
                click(menu, i, 1, ContainerInput.THROW);
            }
        }
        if (!fill && live(menu)) bot.closeContainer();
    }

    private boolean selected(ItemStack item) {
        return current.filters.stream().anyMatch(filter -> filter.test(item));
    }

    private void sortDrop(ItemStack item) {
        bot.lookAt(EntityAnchorArgument.Anchor.EYES, selected(item) ? current.selected : current.other);
        bot.drop(item, false, Prediction.SERVER_ONLY);
    }

    private void sortItems() {
        var inventory = bot.getInventory();
        for (int i = 0; i < inventory.getContainerSize() && !bot.isRemoved(); i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            if (!selected(stack)) {
                for (int x = 0; x < 100; x++) {
                    var item = extractBox(stack, ANY, Integer.MAX_VALUE);
                    if (item.isEmpty()) break;
                    sortDrop(item);
                }
            }
            var removed = inventory.removeItemNoUpdate(i);
            if (!removed.isEmpty()) sortDrop(removed);
        }
        inventory.setChanged();
    }

    private void fish() {
        Inventory inventory = bot.getInventory();
        if (!bot.getMainHandItem().is(Items.FISHING_ROD) && !bot.getOffhandItem().is(Items.FISHING_ROD)) {
            for (int i = 0; i < 36; ++i) if (inventory.getItem(i).is(Items.FISHING_ROD)) {
                inventory.pickSlot(i, inventory.getSelectedSlot());
                break;
            }
        }
        var hand = bot.getMainHandItem().is(Items.FISHING_ROD) ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        if (!bot.getItemInHand(hand).is(Items.FISHING_ROD) || bot.isUsingItem()) return;
        var hook = bot.fishing;
        if (hook == null && timer > 0) { timer--; return; }
        if (hook != null && hook.nibble <= 0 && !hook.onGround()
                && (hook.getHookedIn() == null || hook.getHookedIn() instanceof ItemEntity)) return;
        org.leavesmc.leaves.bot.agent.actions.ServerUseItemAction.useItem(bot, hand);
        if (hook != null) timer = 10;
    }

    private void librarian() {
        var spec = current.librarian;
        var level = bot.level();
        var pos = spec.jobSite;
        if (!bot.isWithinBlockInteractionRange(pos, 0) || !level.hasChunkAt(pos)) return;
        if (start == 0) start = level.getGameTime();
        var block = level.getBlockState(pos);
        if (mining != null && !mining.isCancelled() && block.is(Blocks.LECTERN)) return;
        if (mining != null) {
            mining.setCancelled(true);
            mining = null;
        }
        if (block.isAir() || block.is(Blocks.WATER)) {
            if (!bot.getMainHandItem().is(Items.LECTERN)) {
                var inventory = bot.getInventory();
                for (int i = 0; i < 36; i++) {
                    if (inventory.getItem(i).is(Items.LECTERN)) {
                        inventory.pickSlot(i, inventory.getSelectedSlot());
                        break;
                    }
                }
            }
            if (!bot.getMainHandItem().is(Items.LECTERN)) return;
            var point = Vec3.atBottomCenterOf(pos);
            bot.lookAt(EntityAnchorArgument.Anchor.EYES, point);
            var hit = new BlockHitResult(point, net.minecraft.core.Direction.UP, pos.below(), false);
            if (org.leavesmc.leaves.bot.agent.actions.ServerUseItemOnAction.useItemOn(bot, hit, InteractionHand.MAIN_HAND).consumesAction()) refreshed++;
            return;
        }
        if (!block.is(Blocks.LECTERN) || ++timer < 10) return;
        timer = 0;
        var expected = net.minecraft.core.GlobalPos.of(level.dimension(), pos);
        var vendors = level.getEntitiesOfClass(Villager.class, new AABB(pos).inflate(128),
            villager -> villager.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.JOB_SITE).filter(expected::equals).isPresent());
        if (vendors.size() != 1) return;
        Villager vendor = vendors.getFirst();
        var matches = CarpetFakeLibrarianSearch.matches(vendor, spec, current.enchantment);
        if (spec.from != null && !matches.isEmpty()) {
            var excluded = new java.util.HashSet<Holder<Enchantment>>();
            for (var other : level.getEntitiesOfClass(Villager.class, AABB.encapsulatingFullBlocks(spec.from, spec.to), other -> other != vendor)) {
                for (var offer : other.getOffers()) {
                    var books = offer.getResult().get(DataComponents.STORED_ENCHANTMENTS);
                    if (books != null) excluded.addAll(books.keySet());
                }
            }
            matches.removeIf(match -> excluded.contains(match.enchantment()));
        }
        if (!matches.isEmpty()) {
            bot.lookAt(EntityAnchorArgument.Anchor.EYES, vendor.getEyePosition());
            bot.level().getServer().getPlayerList().broadcastSystemMessage(Component.literal(bot.getScoreboardName() + " "
                + matches.getFirst().enchantment().unwrapKey().orElseThrow().identifier() + " " + matches.getFirst().price()), false);
            stop();
            return;
        }
        if (vendor.getVillagerXp() > 0) { stop(); return; }
        bot.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(pos));
        var hit = bot.getBlockHitResult();
        if (hit == null || !hit.getBlockPos().equals(pos)) return;
        var action = new ServerBreakBlockAction() {
            @Override
            public boolean doTick(ServerBot actor) {
                var target = actor.getBlockHitResult();
                if (actor.level() != level || actor.isSpectator() || !actor.isWithinBlockInteractionRange(pos, 0)
                    || target == null || !target.getBlockPos().equals(pos) || !level.getBlockState(pos).is(Blocks.LECTERN)) {
                    setCancelled(true);
                    return false;
                }
                return super.doTick(actor);
            }
        };
        action.setDoNumber(1);
        action.setDoIntervalTick(0);
        if (bot.scheduleCarpetAction(action, bot.getBukkitEntity())) mining = action;
    }
}
