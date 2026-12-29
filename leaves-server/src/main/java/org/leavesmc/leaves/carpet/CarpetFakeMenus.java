package org.leavesmc.leaves.carpet;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ArmorSlot;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.bot.agent.actions.ServerAttackAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.bot.BotInventoryOpenEvent;

import java.util.ArrayList;
import java.util.Comparator;

/** Org inventory commands and direct interactions. All transfers run on the Leaves server thread. */
public final class CarpetFakeMenus {
    private CarpetFakeMenus() {}

    public static InteractionResult interact(ServerPlayer viewer, ServerPlayer target, InteractionHand hand) {
        if (target instanceof ServerBot shadow && shadow.isCarpetShadow()) return InteractionResult.PASS;
        if (CarpetFakeRecipeMenus.interact(viewer, target, hand)) return InteractionResult.SUCCESS;
        String rule = GeneralCompatConfig.openPlayerInventory;
        if ("false".equals(rule) || viewer instanceof ServerBot || viewer.isSpectator()
                || target instanceof ServerBot bot && !bot.isCarpetBot()
                || !(target instanceof ServerBot) && !"any_player".equals(rule)) return InteractionResult.PASS;
        return open(viewer, target, viewer.isShiftKeyDown(), false) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
    }

    static boolean command(CommandSourceStack source, String requested, boolean ender) {
        var viewer = source.getPlayer();
        if (viewer == null || viewer instanceof ServerBot || viewer.getBukkitEntity() != source.getBukkitSender()) return false;
        ServerPlayer target = source.getServer().getPlayerList().getPlayerByName(requested);
        return target == null ? CarpetFakeOfflineInventory.open(viewer, requested, ender) : open(viewer, target, ender, true);
    }

    private static boolean allowed(ServerPlayer viewer, ServerPlayer target, boolean command) {
        if (viewer == target || viewer.isRemoved() || viewer.isDeadOrDying() || target.isRemoved() || target.isDeadOrDying()
                || viewer.hasDisconnected() || target.hasDisconnected()) return false;
        boolean admin = Commands.LEVEL_GAMEMASTERS.check(viewer.permissions());
        if (target instanceof ServerBot bot && (!bot.isCarpetBot() || bot.isCarpetShadow() || !admin && !bot.gameMode().isSurvival())) return false;
        if (command) {
            if (!CarpetCommandPermissions.canUse(viewer.createCommandSourceStack(), GeneralCompatConfig.playerCommandOpenPlayerInventory))
                return false;
            if (target instanceof ServerBot bot) return admin || viewer.getUUID().equals(bot.createPlayer);
            String option = GeneralCompatConfig.playerCommandOpenPlayerInventoryOption;
            return admin && ("online_player".equals(option) || "all_player".equals(option));
        }
        if (viewer.isSpectator() || viewer.level() != target.level() || viewer.distanceToSqr(target) > 64.0) return false;
        String rule = GeneralCompatConfig.openPlayerInventory;
        return target instanceof ServerBot ? "fake_player".equals(rule) || "any_player".equals(rule) : admin && "any_player".equals(rule);
    }

    private static boolean open(ServerPlayer viewer, ServerPlayer target, boolean ender, boolean command) {
        if (!allowed(viewer, target, command)) return false;
        if (target instanceof ServerBot bot) {
            var event = new BotInventoryOpenEvent(bot.getBukkitEntity(), viewer.getBukkitEntity());
            if (!event.callEvent() || !allowed(viewer, target, command)) return false;
        }
        boolean buttons = target instanceof ServerBot && GeneralCompatConfig.playerCommandOpenPlayerInventoryGcaStyle && !ender;
        var title = target.getDisplayName().copy();
        if (ender) title.append(" ").append(Component.translatable("container.enderchest"));
        return viewer.openMenu(new SimpleMenuProvider((id, inv, ignored) ->
            new PlayerMenu(id, inv, target, command, ender, buttons), title)).isPresent();
    }

    public static InteractionResult villager(Player viewer, Villager target) {
        if (!GeneralCompatConfig.openVillagerInventory || !viewer.isShiftKeyDown() || viewer.isSpectator()
                || !target.isAlive() || viewer.level() != target.level() || viewer.distanceToSqr(target) >= 64.0)
            return InteractionResult.PASS;
        return viewer.openMenu(new SimpleMenuProvider((id, inv, ignored) ->
            new VillagerMenu(id, inv, target), target.getName())).isPresent() ? InteractionResult.SUCCESS : InteractionResult.FAIL;
    }

    /** Each native slot is exposed once. No virtual item is a source or destination for a transfer. */
    private static final class Contents extends SimpleContainer {
        final LivingEntity target;
        final Container backing;
        final boolean buttons;

        Contents(LivingEntity target, Container backing, int size, boolean buttons) {
            super(size);
            this.target = target;
            this.backing = backing;
            this.buttons = buttons;
        }

        int nativeSlot(int slot) {
            if (slot < 0 || slot >= getContainerSize()) return -1;
            if (!(backing instanceof Inventory)) return slot < backing.getContainerSize() ? slot : -1;
            if (!buttons) return slot < 36 ? slot : slot < 40 ? 75 - slot : slot < 43 ? slot : -1;
            if (slot >= 1 && slot <= 4) return 40 - slot;
            if (slot == 7) return Inventory.SLOT_OFFHAND;
            return slot >= 45 ? slot - 45 : slot >= 18 ? slot - 9 : -1;
        }

        @Override public ItemStack getItem(int index) {
            int slot = nativeSlot(index);
            if (slot >= 0) return backing.getItem(slot);
            return buttons && index >= 0 && index < 18 ? controlIcon((ServerBot) target, index) : ItemStack.EMPTY;
        }

        @Override public void setItem(int index, ItemStack stack) {
            int slot = nativeSlot(index);
            if (slot >= 0) backing.setItem(slot, stack);
        }

        @Override public ItemStack removeItem(int index, int count) {
            int slot = nativeSlot(index);
            return slot < 0 ? ItemStack.EMPTY : backing.removeItem(slot, count);
        }

        @Override public ItemStack removeItemNoUpdate(int index) {
            int slot = nativeSlot(index);
            return slot < 0 ? ItemStack.EMPTY : backing.removeItemNoUpdate(slot);
        }

        @Override public void setChanged() { backing.setChanged(); }
        @Override public boolean isEmpty() { return backing.isEmpty(); }
    }

    static Slot locked(Slot old) {
        Slot guard = new Slot(old.container, old.getContainerSlot(), old.x, old.y) {
            @Override public boolean mayPlace(ItemStack stack) { return false; }
            @Override public boolean mayPickup(Player player) { return false; }
        };
        guard.index = old.index;
        return guard;
    }

    private static final class VillagerMenu extends DispenserMenu {
        private final Villager target;

        VillagerMenu(int id, Inventory viewer, Villager target) {
            super(id, viewer, new Contents(target, target.getInventory(), 9, false));
            this.target = target;
            slots.set(8, locked(getSlot(8)));
        }

        @Override public boolean stillValid(Player player) {
            return GeneralCompatConfig.openVillagerInventory && !player.isSpectator() && target.isAlive()
                && player.level() == target.level() && player.distanceToSqr(target) < 64.0;
        }

        @Override public void clicked(int slot, int button, ContainerInput type, Player player) {
            if (slot != 8 && stillValid(player)) super.clicked(slot, button, type, player);
        }

        @Override public ItemStack quickMoveStack(Player player, int index) {
            return index != 8 && stillValid(player) ? super.quickMoveStack(player, index) : ItemStack.EMPTY;
        }

        @Override public boolean canDragTo(Slot slot) { return slot.index != 8; }
        @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) { return slot.index != 8; }
    }

    private static final class PlayerMenu extends ChestMenu {
        private final ServerPlayer viewer;
        private final ServerPlayer target;
        private final boolean command;
        private final Contents contents;

        PlayerMenu(int id, Inventory viewer, ServerPlayer target, boolean command, boolean ender, boolean buttons) {
            this(id, viewer, target, command, ender, buttons, ender ? target.getEnderChestInventory().getContainerSize() : 54);
        }

        private PlayerMenu(int id, Inventory viewer, ServerPlayer target, boolean command, boolean ender, boolean buttons, int size) {
            super(size == 27 ? MenuType.GENERIC_9x3 : MenuType.GENERIC_9x6, id, viewer,
                new Contents(target, ender ? target.getEnderChestInventory() : target.getInventory(), size, buttons), size / 9);
            this.viewer = (ServerPlayer) viewer.player;
            this.target = target;
            this.command = command;
            this.contents = (Contents) getContainer();
            if (ender) return;
            for (int i = 0; i < 54; i++) {
                Slot old = getSlot(i);
                int mapped = contents.nativeSlot(i);
                if (mapped < 0) {
                    slots.set(i, locked(old));
                } else if (mapped >= 36 && mapped < 40) {
                    EquipmentSlot equipment = Inventory.EQUIPMENT_SLOT_MAPPING.get(mapped);
                    var armor = new ArmorSlot(contents, target, equipment, i, old.x, old.y, null);
                    armor.index = i;
                    slots.set(i, armor);
                }
            }
        }

        @Override public boolean stillValid(Player player) {
            return player == viewer && allowed(viewer, target, command);
        }

        @Override public boolean canDragTo(Slot slot) {
            return slot.container != contents || contents.nativeSlot(slot.getContainerSlot()) >= 0;
        }

        @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
            return canDragTo(slot);
        }

        @Override public void clicked(int index, int button, ContainerInput type, Player player) {
            if (!stillValid(player)) return;
            if (index >= 0 && index < contents.getContainerSize() && contents.nativeSlot(index) < 0) {
                if (contents.buttons && type == ContainerInput.PICKUP && button >= 0 && button <= 1 && getCarried().isEmpty()) {
                    press((ServerBot) target, viewer, index, button == 1);
                    broadcastChanges();
                }
                return;
            }
            super.clicked(index, button, type, player);
            if (!target.isRemoved()) target.detectEquipmentUpdates();
        }

        @Override public ItemStack quickMoveStack(Player player, int index) {
            if (!stillValid(player) || index < 0 || index >= slots.size() || !canDragTo(getSlot(index))
                    || !getSlot(index).mayPickup(player)) return ItemStack.EMPTY;
            if (index < contents.getContainerSize() || !(contents.backing instanceof Inventory)) return super.quickMoveStack(player, index);
            Slot source = getSlot(index);
            ItemStack item = source.getItem();
            if (item.isEmpty()) return ItemStack.EMPTY;
            ItemStack before = item.copy();
            boolean moved;
            if (!contents.buttons) {
                moved = moveItemStackTo(item, 0, 41, false);
            } else {
                var equip = item.get(DataComponents.EQUIPPABLE);
                int armor = equip == null ? -1 : switch (equip.slot()) {
                    case HEAD -> 1;
                    case CHEST -> 2;
                    case LEGS -> 3;
                    case FEET -> 4;
                    default -> -1;
                };
                boolean preferOffhand = item.has(DataComponents.FOOD) || item.has(DataComponents.DEATH_PROTECTION);
                moved = armor > 0 && moveItemStackTo(item, armor, armor + 1, false)
                    || preferOffhand && moveItemStackTo(item, 7, 8, false)
                    || moveItemStackTo(item, 18, 54, false) || moveItemStackTo(item, 7, 8, false);
            }
            if (!moved) return ItemStack.EMPTY;
            if (item.isEmpty()) source.setByPlayer(ItemStack.EMPTY);
            else source.setChanged();
            return before;
        }
    }

    private static boolean active(ServerBot bot, int index) {
        if (index >= 9) return bot.getInventory().getSelectedSlot() == index - 9;
        for (var action : bot.getBotActions()) {
            if (action.isCancelled() || action.getDoNumberRemaining() != -1) continue;
            if (index == 5 && action instanceof ServerAttackAction && action.getDoIntervalTick() == 11
                    || index == 6 && action instanceof ServerAttackAction && action.getDoIntervalTick() == 0
                    || index == 8 && action instanceof ServerUseItemAutoAction && action.getDoIntervalTick() == 0)
                return true;
        }
        return false;
    }

    private static ItemStack controlIcon(ServerBot bot, int slot) {
        String name = switch (slot) {
            case 0 -> "Stop / Sort";
            case 5 -> "Attack (12 ticks)";
            case 6 -> "Attack";
            case 8 -> "Use";
            case 9 -> "1 / Sneak";
            case 10 -> "2 / Close";
            default -> Integer.toString(slot - 8);
        };
        var icon = new ItemStack(active(bot, slot) ? Items.BARRIER : Items.STRUCTURE_VOID, Math.max(1, slot - 8));
        icon.set(DataComponents.ITEM_NAME, Component.literal(name));
        return icon;
    }

    private static void press(ServerBot actor, ServerPlayer viewer, int slot, boolean right) {
        if (slot == 0) {
            if (right) sort(actor.getInventory());
            else actor.stopCarpetActions();
        } else if (slot >= 9) {
            if (right && slot == 9) actor.setShiftKeyDown(!actor.isShiftKeyDown());
            else if (right && slot == 10) actor.closeContainer();
            else actor.selectCarpetSlot(slot - 9);
        } else {
            AbstractBotAction<?> action = slot == 8 ? new ServerUseItemAutoAction() : new ServerAttackAction();
            action.setDoNumber(right && slot != 5 || active(actor, slot) ? 1 : -1);
            action.setDoIntervalTick(slot == 5 ? 11 : 0);
            actor.scheduleCarpetAction(action, viewer.getBukkitEntity());
        }
    }

    private static void sort(Inventory inventory) {
        var slots = new ArrayList<Integer>();
        var stacks = new ArrayList<ItemStack>();
        for (int i = 0; i < 36; i++) {
            int index = (i + 9) % 36;
            var item = inventory.getItem(index);
            if (index == inventory.getSelectedSlot() || item.getCount() > item.getMaxStackSize()) continue;
            slots.add(index);
            if (item.isEmpty()) continue;
            for (var partial : stacks) {
                if (!ItemStack.isSameItemSameComponents(item, partial)) continue;
                int count = Math.min(item.getCount(), partial.getMaxStackSize() - partial.getCount());
                partial.grow(count);
                item.shrink(count);
                if (item.isEmpty()) break;
            }
            if (!item.isEmpty()) stacks.add(item);
        }
        stacks.sort(Comparator.comparing(stack -> stack.getItem().toString()));
        for (int i = 0; i < slots.size(); i++) inventory.setItem(slots.get(i), i < stacks.size() ? stacks.get(i) : ItemStack.EMPTY);
        inventory.setChanged();
    }
}
