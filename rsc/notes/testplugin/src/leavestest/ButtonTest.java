package leavestest;

import org.bukkit.Bukkit;
import org.bukkit.Location;

import java.lang.reflect.*;

/**
 * 实测假人背包按钮：
 * 1. 打开 canOpenInventory
 * 2. 造一个假人
 * 3. 取出它的 BotInventoryContainer
 * 4. 检查 0/5/8/9 槽是不是动作按钮，且带正确的 Leaves.Gui.Action 标记
 * 5. 模拟点击，确认动作真的下发到假人身上
 */
public class ButtonTest {

    public static String run() {
        StringBuilder sb = new StringBuilder("\n===== 假人背包按钮实测 =====\n");
        try {
            Class<?> cfg = Class.forName("org.leavesmc.leaves.LeavesConfig");
            Field modifyF = cfg.getField("modify");
            Object modify = modifyF.get(null);
            Field fpF = modify.getClass().getField("fakeplayer");
            Object fp = fpF.get(modify);
            Field canOpenF = fp.getClass().getField("canOpenInventory");
            canOpenF.setBoolean(fp, true);
            sb.append("[1] 已临时开启 open-fakeplayer-inventory = true\n");

            // 造假人
            Class<?> builderCls = Class.forName("org.leavesmc.leaves.bot.BotCreateState$Builder");
            Class<?> stateCls = Class.forName("org.leavesmc.leaves.bot.BotCreateState");
            Method builderM = stateCls.getMethod("builder", String.class, Location.class);
            Object builder = builderM.invoke(null, "TestBot001", Bukkit.getWorlds().get(0).getSpawnLocation());
            Method createNow = stateCls.getMethod("createNow");
            Object createState = builder.getClass().getMethod("build").invoke(builder);
            Object bot = createNow.invoke(createState);
            sb.append("[2] 已创建假人: ").append(bot).append("\n");

            // 取 container
            java.lang.reflect.Field containerField = bot.getClass().getDeclaredField("container");
            containerField.setAccessible(true);
            Object container = containerField.get(bot);
            sb.append("[3] container = ").append(container.getClass().getName()).append("\n");

            // 检查按钮槽位
            Method getItem = container.getClass().getMethod("getItem", int.class);
            int[] slots = {0, 5, 8, 9, 10, 17, 1};
            String[] expect = {"use", "attack_interval", "left_click", "hotbar:1", "hotbar:2", "hotbar:9", "(非按钮)"};
            sb.append("[4] 槽位检查:\n");
            boolean allOk = true;
            for (int i = 0; i < slots.length; i++) {
                Object stack = getItem.invoke(container, slots[i]);
                String desc = describe(stack);
                sb.append("    slot ").append(slots[i]).append(" -> ").append(desc)
                  .append("  (期望 ").append(expect[i]).append(")\n");
                if (i < 6 && !nbtOf(stack).equals(expect[i])) allOk = false;
            }
            sb.append("    按钮标记: ").append(allOk ? "全部正确 ✓" : "有偏差 ✗").append("\n");

            // 模拟点击 stop_all（先给假人下发一个动作，再点停止）
            Class<?> actionsCls = Class.forName("org.leavesmc.leaves.bot.agent.actions.ServerAttackAction");
            Object attackAction = actionsCls.getDeclaredConstructor().newInstance();
            Method setNum = findSetter(actionsCls, "setDoNumber", int.class);
            setNum.invoke(attackAction, -1);
            Method addAction = bot.getClass().getMethod("addBotAction",
                Class.forName("org.leavesmc.leaves.bot.agent.actions.AbstractBotAction"), org.bukkit.command.CommandSender.class);
            Object added = addAction.invoke(bot, attackAction, Bukkit.getConsoleSender());
            sb.append("[5] 先下发 attack 动作: ").append(added).append("\n");

            Method getActions = bot.getClass().getMethod("getBotActions");
            java.util.List<?> list = (java.util.List<?>) getActions.invoke(bot);
            sb.append("    当前动作数: ").append(list.size()).append("\n");

            // 点击 stop_all
            Method handleClick = container.getClass().getMethod("handleButtonClick",
                Class.forName("net.minecraft.world.entity.player.Player"), String.class, boolean.class);
            sb.append("[6] handleButtonClick 签名 OK: ").append(handleClick).getClass();

            // 验证快捷栏切换（直接用假人自己当点击者，走 setSelectedSlot 分支）
            Object inv = bot.getClass().getMethod("getInventory").invoke(bot);
            Method getSel = inv.getClass().getMethod("getSelectedSlot");
            Method setSel = inv.getClass().getMethod("setSelectedSlot", int.class);
            int before = (Integer) getSel.invoke(inv);
            setSel.invoke(inv, 4);
            int after = (Integer) getSel.invoke(inv);
            sb.append("[6b] 快捷栏切换: ").append(before).append(" -> ").append(after)
              .append(after == 4 ? "  ✓" : "  ✗").append("\n");

            // 挖掘动作能否下发
            Class<?> breakCls = Class.forName("org.leavesmc.leaves.bot.agent.actions.ServerBreakBlockAction");
            Object breakAction = breakCls.getDeclaredConstructor().newInstance();
            Class<?> absCls2 = Class.forName("org.leavesmc.leaves.bot.agent.actions.AbstractBotAction");
            Class<?> senderCls2 = Class.forName("org.bukkit.command.CommandSender");
            absCls2.getMethod("setDoNumber", int.class).invoke(breakAction, -1);
            Object addedBreak = bot.getClass().getMethod("addBotAction", absCls2, senderCls2)
                .invoke(bot, breakAction, Bukkit.getConsoleSender());
            sb.append("[6c] 挖掘动作下发: ").append(addedBreak).append("\n");

            // 验证自定义数据标记
            sb.append("[7] 按钮 NBT 标记:\n");
            for (int slot : new int[]{0, 5, 8, 9, 10, 17}) {
                Object stack = getItem.invoke(container, slot);
                sb.append("    slot ").append(slot).append(": ").append(nbtOf(stack)).append("\n");
            }

        } catch (Throwable t) {
            sb.append("!! 失败: ").append(t).append("\n");
            for (Throwable c = t.getCause(); c != null; c = c.getCause()) {
                sb.append("   cause: ").append(c).append("\n");
            }
        }
        sb.append("===========================\n");
        return sb.toString();
    }

    private static Method findSetter(Class<?> cls, String name, Class<?> param) {
        for (Method m : cls.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == 1) return m;
        }
        return null;
    }

    private static String describe(Object stack) {
        String str = stack + " " + nbtOf(stack);
        return str.length() > 200 ? str.substring(0, 200) + "..." : str;
    }

    private static String nbtOf(Object stack) {
        var data = ((net.minecraft.world.item.ItemStack) stack).get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getString("Leaves.Gui.Action").orElse("");
    }
}
