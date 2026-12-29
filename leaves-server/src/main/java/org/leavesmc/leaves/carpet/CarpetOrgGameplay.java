package org.leavesmc.leaves.carpet;

import java.util.function.Supplier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Gameplay predicates adapted from the Carpet Org additions in Lophine. */
public final class CarpetOrgGameplay {
    private CarpetOrgGameplay() {
    }

    public static final ScopedValue<Boolean> CHANNELING_TRIDENT = ScopedValue.newInstance();

    public static boolean channelingIgnoresWeather() {
        return CHANNELING_TRIDENT.orElse(false) && ("ignore_weather".equalsIgnoreCase(GeneralCompatConfig.channelingIgnoreConditions)
                || "ignore_weather_and_sky".equalsIgnoreCase(GeneralCompatConfig.channelingIgnoreConditions));
    }

    public static boolean channelingIgnoresSky() {
        return CHANNELING_TRIDENT.orElse(false) && "ignore_weather_and_sky".equalsIgnoreCase(GeneralCompatConfig.channelingIgnoreConditions);
    }

    public static float carpetBlockDestroySpeed(
            final Block block,
            final BlockGetter level,
            final BlockPos pos,
            final float original
    ) {
        if (GeneralCompatConfig.customizedNetherPortal && block instanceof net.minecraft.world.level.block.NetherPortalBlock) return 0.518F;
        if (GeneralCompatConfig.softDeepslate) {
            if (isSoftDeepslate(block)) {
                return Blocks.STONE.defaultDestroyTime();
            }
            if (isSoftCobbledDeepslate(block)) {
                return Blocks.COBBLESTONE.defaultDestroyTime();
            }
        }
        if (GeneralCompatConfig.softObsidian && (block == Blocks.OBSIDIAN || block == Blocks.CRYING_OBSIDIAN)) {
            return Blocks.END_STONE.defaultDestroyTime();
        }
        if (GeneralCompatConfig.softOres) {
            if (isSoftOre(block)) {
                return Blocks.STONE.defaultDestroyTime();
            }
            if (isSoftDeepslateOre(block)) {
                return Blocks.DEEPSLATE.defaultBlockState().getDestroySpeed(level, pos);
            }
            if (block == Blocks.NETHER_QUARTZ_ORE || block == Blocks.NETHER_GOLD_ORE) {
                return Blocks.NETHERRACK.defaultDestroyTime();
            }
        }
        if (GeneralCompatConfig.softNetherite && (block == Blocks.ANCIENT_DEBRIS || block == Blocks.NETHERITE_BLOCK)) {
            return original / 18.0F;
        }
        return original;
    }

    public static boolean isProtectionEnchantment(final ResourceKey<Enchantment> key) {
        return key == Enchantments.PROTECTION
                || key == Enchantments.BLAST_PROTECTION
                || key == Enchantments.FIRE_PROTECTION
                || key == Enchantments.PROJECTILE_PROTECTION;
    }

    public static boolean isDamageEnchantment(final ResourceKey<Enchantment> key) {
        return key == Enchantments.SHARPNESS
                || key == Enchantments.SMITE
                || key == Enchantments.BANE_OF_ARTHROPODS
                || key == Enchantments.IMPALING
                || key == Enchantments.DENSITY
                || key == Enchantments.BREACH;
    }

    private static boolean isSoftDeepslate(Block block) {
        return block == Blocks.DEEPSLATE
                || block == Blocks.CHISELED_DEEPSLATE
                || block == Blocks.POLISHED_DEEPSLATE
                || block == Blocks.POLISHED_DEEPSLATE_SLAB
                || block == Blocks.POLISHED_DEEPSLATE_STAIRS
                || block == Blocks.POLISHED_DEEPSLATE_WALL
                || block == Blocks.DEEPSLATE_BRICK_SLAB
                || block == Blocks.DEEPSLATE_BRICK_STAIRS
                || block == Blocks.DEEPSLATE_BRICK_WALL;
    }

    private static boolean isSoftCobbledDeepslate(Block block) {
        return block == Blocks.COBBLED_DEEPSLATE
                || block == Blocks.COBBLED_DEEPSLATE_SLAB
                || block == Blocks.COBBLED_DEEPSLATE_STAIRS
                || block == Blocks.COBBLED_DEEPSLATE_WALL
                || block == Blocks.DEEPSLATE_BRICKS
                || block == Blocks.DEEPSLATE_TILES
                || block == Blocks.DEEPSLATE_TILE_SLAB
                || block == Blocks.DEEPSLATE_TILE_STAIRS
                || block == Blocks.DEEPSLATE_TILE_WALL
                || block == Blocks.CRACKED_DEEPSLATE_BRICKS
                || block == Blocks.CRACKED_DEEPSLATE_TILES;
    }

    private static boolean isSoftOre(Block block) {
        return block == Blocks.COAL_ORE
                || block == Blocks.IRON_ORE
                || block == Blocks.COPPER_ORE
                || block == Blocks.LAPIS_ORE
                || block == Blocks.GOLD_ORE
                || block == Blocks.REDSTONE_ORE
                || block == Blocks.DIAMOND_ORE
                || block == Blocks.EMERALD_ORE;
    }

    private static boolean isSoftDeepslateOre(Block block) {
        return block == Blocks.DEEPSLATE_COAL_ORE
                || block == Blocks.DEEPSLATE_IRON_ORE
                || block == Blocks.DEEPSLATE_COPPER_ORE
                || block == Blocks.DEEPSLATE_LAPIS_ORE
                || block == Blocks.DEEPSLATE_GOLD_ORE
                || block == Blocks.DEEPSLATE_REDSTONE_ORE
                || block == Blocks.DEEPSLATE_DIAMOND_ORE
                || block == Blocks.DEEPSLATE_EMERALD_ORE;
    }

    public static boolean suppressDestroyBlockPosDiagnostic() {
        return GeneralCompatConfig.destroyBlockPosWarningDisabled || GeneralCompatConfig.suppressionMismatchInDestroyBlockPosWarn;
    }

    private static final ScopedValue<Boolean> TOOL_NO_BREAK = ScopedValue.newInstance();
    private static final ScopedValue<ServerPlayer> BLOCK_BREAKER = ScopedValue.newInstance();

    public static boolean isToolNoBreak(ItemStack stack, Player player) {
        return GeneralCompatConfig.noToolBreak && (TOOL_NO_BREAK.orElse(false)
                || fragileMendingItem(stack, player));
    }

    public static boolean suppressToolAttributes(ItemStack stack, Player player) {
        return GeneralCompatConfig.noToolBreak && fragileMendingItem(stack, player);
    }

    private static boolean fragileMendingItem(ItemStack stack, Player player) {
        return !stack.isEmpty() && stack.isDamageableItem()
                && stack.getMaxDamage() - stack.getDamageValue() <= 1
                && (player == null || !player.hasInfiniteMaterials())
                && EnchantmentHelper.has(stack, EnchantmentEffectComponents.REPAIR_WITH_XP);
    }

    public static boolean toolNoBreakActive() {
        return TOOL_NO_BREAK.orElse(false);
    }

    public static <T> T withTool(Player player, ItemStack stack, Supplier<T> action) {
        if (!GeneralCompatConfig.noToolBreak && !TOOL_NO_BREAK.isBound()) return action.get();
        return ScopedValue.where(TOOL_NO_BREAK, isToolNoBreak(stack, player)).call(action::get);
    }

    public static void withTool(Player player, ItemStack stack, Runnable action) {
        if (!GeneralCompatConfig.noToolBreak && !TOOL_NO_BREAK.isBound()) action.run();
        else ScopedValue.where(TOOL_NO_BREAK, isToolNoBreak(stack, player)).run(action);
    }

    public static <T> T withBlockBreaker(ServerPlayer player, Supplier<T> action) {
        return withTool(player, player.getMainHandItem(), () -> ScopedValue.where(BLOCK_BREAKER, player).call(action::get));
    }

    private static ServerPlayer blockBreaker() {
        return (BLOCK_BREAKER.isBound() ? BLOCK_BREAKER.get() : null);
    }


    public static boolean creativeBreaker(net.minecraft.world.level.Level level) {
        var actor = blockBreaker();
        return actor != null && actor.level() == level && actor.isCreative();
    }

    public static void tick(ServerPlayer player) {
        CarpetOrgCommands.tick(player);
        if (GeneralCompatConfig.autoSyncPlayerStatus && !(player instanceof org.leavesmc.leaves.bot.ServerBot)
            && player.level().getGameTime() % 30L == 0L && !player.hasDisconnected()) {
            var level = player.level();
            level.getServer().getPlayerList().sendAllPlayerInfo(player);
            var center = player.blockPosition();
            int radius = (int) Math.min(player.blockInteractionRange() + 1D, 8D);
            for (var pos : BlockPos.betweenClosed(center.offset(-radius, -radius, -radius), center.offset(radius, radius, radius))) {
                if (center.distSqr(pos) <= radius * radius && level.hasChunkAt(pos)) {
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket(pos.immutable(), level.getBlockState(pos)));
                }
            }
        }
        if (!GeneralCompatConfig.forceRestock) return;
        var inventory = player.getInventory();
        var items = inventory.getNonEquipmentItems();
        for (int i = 0; i < Inventory.getSelectionSize(); i++) {
            ItemStack hotbar = items.get(i);
            if (!hotbar.isStackable() || hotbar.getCount() >= hotbar.getMaxStackSize()) continue;
            for (int j = Inventory.getSelectionSize(); j < items.size(); j++) {
                ItemStack source = items.get(j);
                if (source == hotbar || source.isEmpty() || !ItemStack.isSameItemSameComponents(hotbar, source)) continue;
                int moved = Math.min(source.getCount(), hotbar.getMaxStackSize() - hotbar.getCount());
                hotbar.grow(moved);
                source.shrink(moved);
                inventory.setChanged();
                if (hotbar.getCount() >= hotbar.getMaxStackSize()) break;
            }
        }
    }

    public static void expandPickup(ServerPlayer player, net.minecraft.world.phys.AABB base) {
        int range = GeneralCompatConfig.itemPickupRangeExpand;
        if (range <= 0 || player.isRemoved() || player.isDeadOrDying() || player.isCreativeFlyOrSpectator()) return;
        if (GeneralCompatConfig.itemPickupRangeExpandPlayerControl && !CarpetOrgCommands.preference(player, "itemPickupRangeExpand")) return;
        // The native pass has already touched items inside base. Never duplicate a cancelled pickup event.
        var level = player.level();
        var area = base.inflate(range);
        java.util.List<net.minecraft.world.entity.item.ItemEntity> items;
        if (range > 128) {
            // A wide or unbounded setting must not iterate a mostly empty multi-million-chunk rectangle.
            items = new java.util.ArrayList<>();
            for (var entity : level.getAllEntities()) {
                if (entity instanceof net.minecraft.world.entity.item.ItemEntity item && item.getBoundingBox().intersects(area)) items.add(item);
            }
        } else items = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, area);
        for (var item : items) {
            if (player.isRemoved() || player.isDeadOrDying() || player.level() != level) return;
            if (!item.isRemoved() && !item.getBoundingBox().intersects(base)) player.touch(item);
        }
    }

    public static boolean collectDrop(ServerPlayer player, net.minecraft.world.entity.item.ItemEntity item) {
        if (player.level() != item.level() || player.isRemoved() || player.isDeadOrDying() || item.isRemoved()) return false;
        String mode = GeneralCompatConfig.blockDropsDirectlyEnterInventory;
        if (!"true".equals(mode) && !("custom".equals(mode) && CarpetOrgCommands.preference(player, "blockDropsDirectlyEnterInventory"))) return false;
        ItemStack stack = item.getItem();
        player.getInventory().add(stack);
        if (!stack.isEmpty()) return false;
        item.discard();
        return true;
    }

    public static boolean isShulkerBox(ItemStack stack) {
        return stack.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock;
    }

    /** Native resurrection plugins can cancel, opt out of consumption, or mutate the inventory. */
    public record InventoryDeathProtection(ItemStack stack, java.util.function.BooleanSupplier consume) {
    }

    public static InventoryDeathProtection findInventoryDeathProtection(Player player) {
        String mode = GeneralCompatConfig.betterTotemOfUndying;
        if ("vanilla".equals(mode)) return null;
        var inventory = player.getInventory();
        for (ItemStack stack : inventory.getNonEquipmentItems()) {
            if (!stack.isEmpty() && stack.has(DataComponents.DEATH_PROTECTION)) {
                ItemStack snapshot = stack.copy();
                return new InventoryDeathProtection(stack, () -> {
                    if (!unchanged(inventory, stack, snapshot)) return false;
                    stack.shrink(1);
                    inventory.setChanged();
                    return true;
                });
            }
        }
        if (!"inventory_with_shulker_box".equals(mode)) return null;
        for (int pass = 0; pass < 2; pass++) {
            for (ItemStack box : inventory.getNonEquipmentItems()) {
                if (box.isEmpty() || !isShulkerBox(box) || (pass == 0) != (box.getCount() == 1)
                    || (pass == 1 && inventory.getFreeSlot() < 0)) continue;
                ItemContainerContents contents = box.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
                var items = new java.util.ArrayList<>(contents.itemCopies().toList());
                for (ItemStack item : items) {
                    if (item.isEmpty() || !item.has(DataComponents.DEATH_PROTECTION)) continue;
                    ItemStack snapshot = box.copy();
                    return new InventoryDeathProtection(item, () -> {
                        if (!unchanged(inventory, box, snapshot) || (box.getCount() > 1 && inventory.getFreeSlot() < 0)) return false;
                        item.shrink(1);
                        ItemStack edited = box.getCount() == 1 ? box : box.split(1);
                        edited.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
                        if (edited != box) inventory.setItem(inventory.getFreeSlot(), edited);
                        inventory.setChanged();
                        return true;
                    });
                }
            }
        }
        return null;
    }

    private static boolean unchanged(Inventory inventory, ItemStack stack, ItemStack snapshot) {
        return ItemStack.matches(stack, snapshot) && inventory.getNonEquipmentItems().stream().anyMatch(value -> value == stack);
    }
}
