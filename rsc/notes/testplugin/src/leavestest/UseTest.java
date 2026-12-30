package leavestest;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;

import java.lang.reflect.Method;

/**
 * 复现：假人开启 12gt 攻击 + 右键使用（副手食物）时，能否持续吃。
 */
public class UseTest {

    public static void run(JavaPlugin plugin, StringBuilder sb) {
        try {
            boolean withTarget = Boolean.getBoolean("usetest.target");
            if (withTarget) {
                org.bukkit.World w = Bukkit.getWorlds().get(0);
                org.bukkit.Location zl = w.getSpawnLocation().clone().add(0, 0, 2);
                w.spawn(zl, org.bukkit.entity.Zombie.class);
                sb.append("[USE] 已在假人正前方生成僵尸作为攻击目标\n");
            }

            Class<?> stateCls = Class.forName("org.leavesmc.leaves.bot.BotCreateState");
            Object builder = stateCls.getMethod("builder", String.class, Location.class)
                .invoke(null, "UseBot001", Bukkit.getWorlds().get(0).getSpawnLocation());
            Object createState = builder.getClass().getMethod("build").invoke(builder);
            Object bot = stateCls.getMethod("createNow").invoke(createState);
            // Repeated shutdowns leave food near spawn; don't count picking it up as a failed meal.
            ((org.leavesmc.leaves.bot.ServerBot) bot).getBukkitEntity().setCanPickupItems(false);

            Class<?> ihand = Class.forName("net.minecraft.world.InteractionHand");
            Object mainHand = ihand.getEnumConstants()[0];
            Object offHand = ihand.getEnumConstants()[1];

            Class<?> itemStackCls = Class.forName("net.minecraft.world.item.ItemStack");
            Class<?> itemsCls = Class.forName("net.minecraft.world.item.Items");
            Object sword = itemsCls.getField("IRON_SWORD").get(null);
            Object beef = itemsCls.getField("COOKED_BEEF").get(null);

            Class<?> itemCls = Class.forName("net.minecraft.world.item.Item");
            Method getDefault = itemCls.getMethod("getDefaultInstance");
            Object swordStack = getDefault.invoke(sword);
            Object beefStack = getDefault.invoke(beef);
            itemStackCls.getMethod("setCount", int.class).invoke(beefStack, 64);

            // 让假人处于饥饿状态，才能吃东西
            Object foodData = bot.getClass().getMethod("getFoodData").invoke(bot);
            foodData.getClass().getMethod("setFoodLevel", int.class).invoke(foodData, 10);

            Method setHand = bot.getClass().getMethod("setItemInHand", ihand, itemStackCls);
            setHand.invoke(bot, mainHand, swordStack);
            setHand.invoke(bot, offHand, beefStack);

            Class<?> attackCls = Class.forName("org.leavesmc.leaves.bot.agent.actions.ServerAttackAction");
            Class<?> useCls = Class.forName("org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction");
            Class<?> absCls = Class.forName("org.leavesmc.leaves.bot.agent.actions.AbstractBotAction");
            Class<?> senderCls = Class.forName("org.bukkit.command.CommandSender");

            Object atk = attackCls.getDeclaredConstructor().newInstance();
            absCls.getMethod("setDoNumber", int.class).invoke(atk, -1);
            absCls.getMethod("setDoIntervalTick", int.class).invoke(atk, 12);
            Object use = useCls.getDeclaredConstructor().newInstance();
            absCls.getMethod("setDoNumber", int.class).invoke(use, -1);
            absCls.getMethod("setDoIntervalTick", int.class).invoke(use, 1);

            boolean withAttack = Boolean.getBoolean("usetest.attack");
            Object addedU = bot.getClass().getMethod("addBotAction", absCls, senderCls).invoke(bot, use, Bukkit.getConsoleSender());
            Object addedA = withAttack
                ? bot.getClass().getMethod("addBotAction", absCls, senderCls).invoke(bot, atk, Bukkit.getConsoleSender())
                : "skipped";
            sb.append("[USE] 模式: ").append(withAttack ? "攻击+右键" : "仅右键")
              .append("  attack=").append(addedA).append(" use=").append(addedU).append("\n");

            Method getOff = bot.getClass().getMethod("getItemInHand", ihand);
            Object before = getOff.invoke(bot, offHand);
            Method getCount = itemStackCls.getMethod("getCount");
            int c0 = (Integer) getCount.invoke(before);
            sb.append("[USE] 初始副手食物: ").append(c0).append("\n");

            // 每 10 tick 采样一次，持续 200 tick，观察使用状态是否被打断
            final java.util.List<String> samples = new java.util.ArrayList<>();
            final int[] step = {0};
            Runnable[] sampler = new Runnable[1];
            sampler[0] = () -> {
                try {
                    Object cur = getOff.invoke(bot, offHand);
                    int cnt = (Integer) getCount.invoke(cur);
                    boolean using = (Boolean) bot.getClass().getMethod("isUsingItem").invoke(bot);
                    int rem = (Integer) bot.getClass().getMethod("getUseItemRemainingTicks").invoke(bot);
                    samples.add("t" + (step[0] * 10) + ":cnt=" + cnt + ",using=" + using + ",rem=" + rem);
                    step[0]++;
                    if (step[0] < 20) {
                        Bukkit.getScheduler().runTaskLater(plugin, sampler[0], 10L);
                    } else {
                        // The loopback clients spawn here after sampling. Do not leave an armed bot attacking them.
                        ((AbstractBotAction<?>) atk).setCancelled(true);
                        ((AbstractBotAction<?>) use).setCancelled(true);
                        StringBuilder r = new StringBuilder();
                        r.append("[USE] 采样(每10tick):\n  ").append(String.join("\n  ", samples)).append("\n");
                        int c1 = cnt;
                        r.append("[USE] 结论: ").append(c0 - c1 > 0 ? "能吃 ✓" : "吃不到 ✗").append("  消耗=").append(c0 - c1).append("\n");
                        Bukkit.getLogger().info(r.toString());
                        java.nio.file.Files.writeString(new java.io.File("usetest-result.txt").toPath(), sb + r.toString());
                    }
                } catch (Throwable t) {
                    Bukkit.getLogger().info("[USE] 采样异常 " + t);
                }
            };
            Bukkit.getScheduler().runTaskLater(plugin, sampler[0], 10L);

        } catch (Throwable t) {
            sb.append("[USE] 失败: ").append(t).append("\n");
            for (Throwable c = t.getCause(); c != null; c = c.getCause()) {
                sb.append("   cause: ").append(c).append("\n");
            }
        }
    }
}
