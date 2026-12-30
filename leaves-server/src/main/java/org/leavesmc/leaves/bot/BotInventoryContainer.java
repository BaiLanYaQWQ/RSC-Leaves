package org.leavesmc.leaves.bot;

import io.papermc.paper.adventure.PaperAdventure;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.bukkit.command.CommandSender;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.bot.agent.actions.ServerAttackAction;
import org.leavesmc.leaves.bot.agent.actions.ServerBreakBlockAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction;

import javax.annotation.Nonnull;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class BotInventoryContainer extends Inventory {

    /**
     * 假人背包按钮布局（对齐 GugleCarpetAddition 的思路，按 Leaves 的槽位重新分配）：
     * <pre>
     *   slot 0  : 一直右键[放置/使用]
     *   slot 5  : 间隔 12 gt 攻击
     *   slot 8  : 一直左键[挖掘/攻击]
     *   slot 9-17: 快捷栏 1-9（点击切换假人当前手持槽）
     * </pre>
     * Leaves 的背包里 6 号是主手、7 号是副手，所以按钮区只有 12 个位置。
     */
    public static final String ACTION_ATTACK_INTERVAL = "attack_interval";
    public static final String ACTION_LEFT_CLICK = "left_click";
    public static final String ACTION_USE = "use";
    public static final String ACTION_HOTBAR = "hotbar:";

    private static final int HOTBAR_FIRST_SLOT = 9;
    private static final int HOTBAR_SIZE = 9;

    private static final Map<Integer, String> ACTION_SLOTS = Map.of(
        0, ACTION_USE,
        5, ACTION_ATTACK_INTERVAL,
        8, ACTION_LEFT_CLICK
    );

    private static final ItemStack button;

    /**
     * 按钮样式对齐 GugleCarpetAddition：
     * 关闭时是结构空位（STRUCTURE_VOID），开启时是屏障（BARRIER），
     * 名称绿色「开启」/红色「关闭」，加粗不斜体。
     */
    private static final Map<String, ItemStack> ON_BUTTONS;
    private static final Map<String, ItemStack> OFF_BUTTONS;

    static {
        CompoundTag customData = new CompoundTag();
        customData.putBoolean("Leaves.Gui.Placeholder", true);

        DataComponentPatch patch = DataComponentPatch.builder()
            .set(DataComponents.CUSTOM_NAME, Component.empty())
            .set(DataComponents.CUSTOM_DATA, CustomData.of(customData))
            .build();

        button = new ItemStack(Items.STRUCTURE_VOID);
        button.applyComponents(patch);

        ON_BUTTONS = Map.of(
            ACTION_ATTACK_INTERVAL, createGcaButton(ACTION_ATTACK_INTERVAL, true, "间隔 12 gt攻击：开启"),
            ACTION_LEFT_CLICK, createGcaButton(ACTION_LEFT_CLICK, true, "一直左键[挖掘/攻击]：开启"),
            ACTION_USE, createGcaButton(ACTION_USE, true, "一直右键[放置/使用]：开启")
        );

        OFF_BUTTONS = Map.of(
            ACTION_ATTACK_INTERVAL, createGcaButton(ACTION_ATTACK_INTERVAL, false, "间隔 12 gt攻击：关闭"),
            ACTION_LEFT_CLICK, createGcaButton(ACTION_LEFT_CLICK, false, "一直左键[挖掘/攻击]：关闭"),
            ACTION_USE, createGcaButton(ACTION_USE, false, "一直右键[放置/使用]：关闭")
        );
    }

    private static ItemStack createGcaButton(String actionId, boolean on, @Nonnull String text) {
        CompoundTag customData = new CompoundTag();
        customData.putString("Leaves.Gui.Action", actionId);
        // 与 GCA 保持一致的客户端标记
        customData.putBoolean("GcaClear", true);
        customData.putString("GcaButton", actionId);

        Component displayName = PaperAdventure.asVanilla(
            net.kyori.adventure.text.Component.text(text,
                    on ? net.kyori.adventure.text.format.NamedTextColor.GREEN
                       : net.kyori.adventure.text.format.NamedTextColor.RED)
                .decorate(net.kyori.adventure.text.format.TextDecoration.BOLD)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
        );

        DataComponentPatch patch = DataComponentPatch.builder()
            .set(DataComponents.ITEM_NAME, displayName)
            .set(DataComponents.CUSTOM_DATA, CustomData.of(customData))
            .build();

        ItemStack stack = new ItemStack(on ? Items.BARRIER : Items.STRUCTURE_VOID);
        stack.applyComponents(patch);
        return stack;
    }

    /** 快捷栏按钮：数量=槽位号，名字「快捷栏 N」，选中态高亮 */
    private static ItemStack createHotbarButton(int slotNumber, boolean selected) {
        CompoundTag customData = new CompoundTag();
        customData.putString("Leaves.Gui.Action", ACTION_HOTBAR + slotNumber);
        customData.putBoolean("GcaClear", true);
        customData.putString("GcaButton", ACTION_HOTBAR + slotNumber);

        Component displayName = PaperAdventure.asVanilla(
            net.kyori.adventure.text.Component.text("快捷栏 " + slotNumber,
                    selected ? net.kyori.adventure.text.format.NamedTextColor.GREEN
                             : net.kyori.adventure.text.format.NamedTextColor.WHITE)
                .decorate(net.kyori.adventure.text.format.TextDecoration.BOLD)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
        );

        DataComponentPatch patch = DataComponentPatch.builder()
            .set(DataComponents.ITEM_NAME, displayName)
            .set(DataComponents.CUSTOM_DATA, CustomData.of(customData))
            .build();

        ItemStack stack = new ItemStack(selected ? Items.BARRIER : Items.STRUCTURE_VOID, slotNumber);
        stack.applyComponents(patch);
        return stack;
    }

    /** 当前处于开启状态的按钮 id（每个假人独立） */
    private final Set<String> activeButtons = new HashSet<>();

    private final Inventory original;

    public BotInventoryContainer(Inventory original) {
        super(original.player, original.equipment);
        this.original = original;
    }

    @Override
    public int getContainerSize() {
        return 54;
    }

    @Override
    @Nonnull
    public ItemStack getItem(int slot) {
        int realSlot = convertSlot(slot);
        if (realSlot == -999) {
            if (slot >= HOTBAR_FIRST_SLOT && slot < HOTBAR_FIRST_SLOT + HOTBAR_SIZE) {
                int slotNumber = slot - HOTBAR_FIRST_SLOT + 1;
                return createHotbarButton(slotNumber, getSelectedHotbar() == slotNumber - 1);
            }
            String actionId = ACTION_SLOTS.get(slot);
            if (actionId != null) {
                return isActive(actionId) ? ON_BUTTONS.get(actionId) : OFF_BUTTONS.get(actionId);
            }
            return button;
        }
        return original.getItem(realSlot);
    }

    public int convertSlot(int slot) {
        return switch (slot) {
            // Leaves mirrors slot 0; Carpet mirrors the selected hotbar slot.
            case 6 -> original.player instanceof ServerBot bot && bot.isCarpetBot() ? getSelectedHotbar() : 0;

            // Offhand
            case 7 -> 40;

            // Equipment slot start at 36
            case 1, 2, 3, 4 -> 40 - slot;

            // Inventory storage
            case 18, 19, 20, 21, 22, 23, 24, 25, 26,
                 27, 28, 29, 30, 31, 32, 33, 34, 35,
                 36, 37, 38, 39, 40, 41, 42, 43, 44 -> slot - 9;

            // Hotbar, 45 -> Mainhand (0)
            case 45, 46, 47, 48, 49, 50, 51, 52, 53 -> slot - 45;

            // Buttons
            default -> -999;
        };
    }

    @Override
    @Nonnull
    public ItemStack removeItem(int slot, int amount) {
        int realSlot = convertSlot(slot);
        if (realSlot == -999) {
            // Don't remove buttons
            return ItemStack.EMPTY;
        }
        ItemStack removed = original.removeItem(realSlot, amount);
        player.detectEquipmentUpdates();
        return removed;
    }

    @Override
    @Nonnull
    public ItemStack removeItemNoUpdate(int slot) {
        int realSlot = convertSlot(slot);
        if (realSlot == -999) {
            // Don't remove buttons
            return ItemStack.EMPTY;
        }
        return original.removeItemNoUpdate(realSlot);
    }

    @Override
    public void setItem(int slot, @Nonnull ItemStack stack) {
        int realSlot = convertSlot(slot);
        if (realSlot == -999) {
            // Don't modify buttons
            return;
        }
        original.setItem(realSlot, stack);
        player.detectEquipmentUpdates();
    }

    @Override
    public void setChanged() {
    }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        if (this.player.isRemoved() || (this.original.player instanceof ServerBot bot && bot.isCarpetBot() && !bot.canViewCarpetInventory(player))) {
            return false;
        }
        return !(player.distanceToSqr(this.player) > 64.0);
    }

    private int getSelectedHotbar() {
        return this.original.player == null ? 0 : this.original.player.getInventory().getSelectedSlot();
    }

    /**
     * 供 Minecraft 侧 doClickCheck 调用：点击背包界面里的按钮。
     *
     * @param quickMove 是否按住 Shift 点击（动作按钮上 = 一键停止全部动作）
     * @return true 表示已处理（调用方应取消这次点击）
     */
    public boolean handleButtonClick(@Nonnull Player clicker, @Nonnull String actionId, boolean quickMove) {
        if (!(this.original.player instanceof ServerBot bot) || !(clicker instanceof ServerPlayer serverPlayer)) {
            return false;
        }
        if (bot.isCarpetBot() && !this.stillValid(clicker)) return false;

        CommandSender sender = serverPlayer.getBukkitEntity();

        // 快捷栏切换不依赖 use-action
        if (actionId.startsWith(ACTION_HOTBAR)) {
            switchHotbar(bot, sender, actionId);
            serverPlayer.containerMenu.broadcastChanges();
            return true;
        }

        if (!bot.canUseActions()) {
            sender.sendMessage("假人动作功能未开启（settings.modify.fakeplayer.use-action）");
            return true;
        }

        // Shift + 点击任意动作按钮 = 停止全部（相当于 GCA 的「停止所有动作」）
        if (quickMove) {
            if (bot.isCarpetBot()) bot.stopCarpetActions();
            else cancelActions(bot, null);
            activeButtons.clear();
            sender.sendMessage("已停止假人 " + bot.getScoreboardName() + " 的全部动作");
            serverPlayer.containerMenu.broadcastChanges();
            return true;
        }

        switch (actionId) {
            case ACTION_ATTACK_INTERVAL -> {
                // 与「一直左键」互斥，和 GCA 一致
                if (!bot.isCarpetBot() && !activeButtons.contains(ACTION_ATTACK_INTERVAL)) {
                    deactivate(bot, sender, ACTION_LEFT_CLICK);
                }
                toggleAction(bot, sender, actionId, new ServerAttackAction(), 12);
            }
            case ACTION_LEFT_CLICK -> {
                if (!bot.isCarpetBot() && !activeButtons.contains(ACTION_LEFT_CLICK)) {
                    deactivate(bot, sender, ACTION_ATTACK_INTERVAL);
                }
                toggleAction(bot, sender, actionId, bot.isCarpetBot() ? new ServerAttackAction() : new ServerBreakBlockAction(), 1);
            }
            case ACTION_USE -> toggleAction(bot, sender, actionId, new ServerUseItemAutoAction(), 1);
            default -> {
                return false;
            }
        }

        serverPlayer.containerMenu.broadcastChanges();
        return true;
    }

    private void switchHotbar(@Nonnull ServerBot bot, @Nonnull CommandSender sender, @Nonnull String actionId) {
        try {
            int slotNumber = Integer.parseInt(actionId.substring(ACTION_HOTBAR.length()));
            int index = slotNumber - 1;
            if (index < 0 || index >= HOTBAR_SIZE) {
                return;
            }
            if (bot.isCarpetBot()) {
                bot.selectCarpetSlot(index);
                return;
            }
            bot.getInventory().setSelectedSlot(index);
            bot.connection.send(new net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket(index));
            bot.detectEquipmentUpdates();
        } catch (NumberFormatException ignored) {
        }
    }

    /** 关闭某个动作按钮（如果它是开的） */
    private void deactivate(@Nonnull ServerBot bot, @Nonnull CommandSender sender, @Nonnull String actionId) {
        if (!activeButtons.remove(actionId)) {
            return;
        }
        // 12gt 攻击和一直左键共用 attack/break 两类动作名，这里按按钮语义精确清理
        String actionName = switch (actionId) {
            case ACTION_ATTACK_INTERVAL -> "attack";
            case ACTION_LEFT_CLICK -> "break";
            case ACTION_USE -> "use_auto";
            default -> null;
        };
        if (actionName != null) {
            cancelActions(bot, actionName);
        }
    }

    private void toggleAction(@Nonnull ServerBot bot, @Nonnull CommandSender sender,
                              @Nonnull String actionId, @Nonnull AbstractBotAction<?> action, int intervalTick) {
        boolean carpet = bot.isCarpetBot();
        boolean stop = isActive(actionId);
        if (!carpet || stop) cancelActions(bot, action.getName());
        if (carpet && stop && actionId.equals(ACTION_LEFT_CLICK)) cancelActions(bot, "break");
        if (stop) {
            activeButtons.remove(actionId);
            sender.sendMessage("已关闭假人 " + bot.getScoreboardName() + " 的动作：" + action.getName());
            return;
        }

        action.setDoNumber(-1);                                 // -1 = 不限制次数，直到手动停止
        action.setDoIntervalTick(carpet ? intervalTick - 1 : Math.max(1, intervalTick));

        if (carpet ? bot.scheduleCarpetAction(action, sender) : bot.addBotAction(action, sender)) {
            if (!carpet) activeButtons.add(actionId);
            sender.sendMessage("已开启假人 " + bot.getScoreboardName() + " 的动作：" + action.getName()
                + "（间隔 " + Math.max(1, intervalTick) + " 刻，再点一次关闭）");
        } else {
            sender.sendMessage("动作下发失败，请检查配置或插件拦截");
        }
    }

    private boolean isActive(String id) {
        if (!(original.player instanceof ServerBot bot) || !bot.isCarpetBot()) return activeButtons.contains(id);
        // Commands and restored actions share the very same button state.
        for (var action : bot.getBotActions()) {
            if (action.isCancelled() || action.getDoNumberRemaining() != -1) continue;
            if (id.equals(ACTION_USE) && action.getName().equals("use_auto")) return true;
            if (action instanceof ServerAttackAction) {
                String button = action.getDoIntervalTick() == 0 ? ACTION_LEFT_CLICK : ACTION_ATTACK_INTERVAL;
                if (id.equals(button)) return true;
            }
            if (id.equals(ACTION_LEFT_CLICK) && action.getName().equals("break")) return true;
        }
        return false;
    }

    private void cancelActions(@Nonnull ServerBot bot, String actionName) {
        for (AbstractBotAction<?> botAction : bot.getBotActions()) {
            if (actionName == null || actionName.equals(botAction.getName())) {
                botAction.setCancelled(true);
            }
        }
    }
}
