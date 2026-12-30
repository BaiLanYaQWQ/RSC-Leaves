package leavestest;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.carpet.CarpetPlayerCommand;
import org.leavesmc.leaves.entity.bot.CraftBot;
import org.leavesmc.leaves.event.bot.BotJoinEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Opt-in, standalone plugin main class for compat_fake_shadow.py on a disposable loopback server. */
public final class CompatFakeShadowProbe extends JavaPlugin implements Listener {
    private static final UUID GUEST = UUIDUtil.createOfflinePlayerUUID("CarpetGuest");
    private final NamespacedKey marker = new NamespacedKey("shadowprobe", "secret");
    private Location handoff;
    private boolean removalBlocked;

    @Override public void onEnable() {
        check("127.0.0.1".equals(getServer().getIp()) && !getServer().getOnlineMode()
            && Files.isRegularFile(Path.of("leaves-shadow-test-only")), "disposable loopback server required");
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        if (!event.getPlayer().getUniqueId().equals(GUEST)) return;
        var data = event.getPlayer().getPersistentDataContainer();
        String value = "human-" + GUEST;
        if (value.equals(data.get(marker, PersistentDataType.STRING))) getLogger().info("PASS PDC");
        else data.set(marker, PersistentDataType.STRING, value);
    }

    @EventHandler public void onKick(PlayerKickEvent event) {
        var player = event.getPlayer();
        if (!player.getUniqueId().equals(GUEST)) return;
        if (player.getScoreboardTags().contains("shadow-veto")) {
            event.setCancelled(true);
            return;
        }
        if (!player.removeScoreboardTag("shadow-probe")) return;
        var account = ((org.bukkit.craftbukkit.entity.CraftPlayer) player).getHandle();
        var bots = MinecraftServer.getServer().getBotList();
        var state = BotCreateState.builder("CFShadowGate", player.getLocation()).name("CFShadowGate").creator(player).build();
        var gate = bots.createNewBot(state, true);
        check(gate != null && player.getUniqueId().equals(gate.createPlayer), "owned gate actor");
        try {
            check(!CarpetPlayerCommand.canManage(account.createCommandSourceStack(), gate), "kick reentry");
            removalBlocked = false;
        } finally {
            check(bots.removeBot(gate, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false), "gate retirement");
        }
        check(removalBlocked, "remove reentry");
        player.setGameMode(GameMode.ADVENTURE);
        check(player.teleport(player.getLocation().add(1, 0, 1)), "kick teleport");
        handoff = player.getLocation();
    }

    @EventHandler public void removing(BotRemoveEvent event) {
        if (event.getBot().getName().equals("CFShadowGate")) {
            removalBlocked = !CarpetPlayerCommand.canManage(MinecraftServer.getServer().createCommandSourceStack(),
                ((CraftBot) event.getBot()).getHandle());
        }
    }

    @EventHandler public void joined(BotJoinEvent event) throws Exception {
        if (handoff == null || !event.getBot().getName().equals("CarpetGuest")) return;
        var bot = ((CraftBot) event.getBot()).getHandle();
        check(bot.isCarpetShadow() && !bot.getUUID().equals(GUEST)
            && bot.getBukkitEntity().getGameMode() == GameMode.ADVENTURE
            && bot.getBukkitEntity().getLocation().distanceSquared(handoff) < 0.0001
            && !bot.getBukkitEntity().getPersistentDataContainer().has(marker), "final handoff");
        handoff = null;
        getServer().getScheduler().runTask(this, () -> {
            var server = MinecraftServer.getServer();
            var file = server.getPlayerList().playerIo.getPlayerDir().toPath().resolve(GUEST + ".dat");
            var backup = file.resolveSibling(GUEST + ".held-shadow-test");
            try {
                bot.getInventory().getItem(0).setCount(2);
                Files.move(file, backup);
                try {
                    check(!server.getBotList().removeBot(bot, BotRemoveEvent.RemoveReason.INTERNAL, null, true, false)
                        && bot.shadowSuspended() && !bot.canUseActions() && !bot.hasDisconnected(), "conflict freeze");
                    var entry = server.storageSource.getLevelPath(new LevelResource("carpet_shadow_recovery"))
                        .resolve(GUEST + "-" + bot.getUUID() + ".dat");
                    var record = NbtIo.readCompressed(entry, NbtAccounter.create(64L << 20));
                    check(record.read("Owner", UUIDUtil.CODEC).orElseThrow().equals(GUEST)
                        && !record.getCompoundOrEmpty("Latest").getListOrEmpty("Inventory")
                            .equals(record.getCompoundOrEmpty("Baseline").getListOrEmpty("Inventory"))
                        && !record.getCompoundOrEmpty("Latest").contains("BukkitValues"), "recovery comparison");
                } finally {
                    Files.move(backup, file);
                }
                bot.getBukkitEntity().addScoreboardTag("shadow-checked");
                getLogger().info("PASS kick and remove reentry, final mode, location, conflict freeze and recovery file");
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        });
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("Carpet shadow probe " + message);
    }
}
