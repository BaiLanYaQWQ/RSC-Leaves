package org.leavesmc.leaves.carpet;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finder's opt-in offline XP transfer. A saved claim precedes every debit. The debit receipt
 * and the emptied XP fields share one atomic rename. Credit and removal of the claim share
 * one player save. Recovery can therefore run after any of the three steps.
 */
final class CarpetOrgOfflineExperience {
    private static final NamespacedKey CLAIM = new NamespacedKey("leaves", "carpet_org_xp_claim");
    private static final Set<UUID> ACTIVE = ConcurrentHashMap.newKeySet();
    private static final Map<ServerPlayer, Boolean> CHECKED = new WeakHashMap<>();

    private CarpetOrgOfflineExperience() {}

    static boolean active() { return !ACTIVE.isEmpty(); }

    static void beforeLogin(NameAndId identity) {
        ACTIVE.remove(identity.id());
        ACTIVE.remove(UUIDUtil.createOfflinePlayerUUID(identity.name()));
    }

    static boolean available(ServerPlayer player) {
        var source = player.createCommandSourceStack();
        return CarpetOrgFinder.hidden() && !(player instanceof ServerBot)
            && CarpetOrgFinderOffline.allowed(source)
            && CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandXpTransfer)
            && !org.spigotmc.SpigotConfig.disablePlayerDataSaving && player.getBukkitEntity().isPersistent();
    }

    private static Path file(ServerPlayer viewer, UUID target) {
        return viewer.level().getServer().getPlayerList().playerIo.getPlayerDir().toPath().resolve(target + ".dat");
    }

    private static CompoundTag load(ServerPlayer viewer, UUID target) throws IOException {
        CarpetOrgInventoryJournal.recover(viewer.level().getServer(), target);
        Path file = file(viewer, target);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing player data");
        var tag = CarpetFakeOfflineInventory.read(file);
        if (!target.equals(tag.read("UUID", UUIDUtil.CODEC).orElse(null))) throw new IOException("Mismatching player identity");
        return tag;
    }

    private static String receipt(ServerPlayer viewer) {
        return "leaves:carpet_org_xp_debit_" + viewer.getStringUUID();
    }

    static boolean take(ServerPlayer viewer, NameAndId target) {
        var server = viewer.level().getServer();
        if (!server.isSameThread() || !available(viewer) || !ACTIVE.add(target.id())) return false;
        try {
            if (!CarpetFakeOfflineInventory.allowed(viewer, target) || CarpetFakeOfflineInventory.editing(target.id())) return false;
            var data = viewer.getBukkitEntity().getPersistentDataContainer();
            if (data.has(CLAIM)) return recover(viewer);
            synchronized (server.getPlayerList().playerIo) {
                if (!ACTIVE.contains(target.id())) return false;
                var before = load(viewer, target.id());
                if (NbtUtils.getDataVersion(before) != ca.spottedleaf.dataconverter.minecraft.util.Version.getCurrentVersion()) return false;
                var amount = CarpetOrgExperience.read(before.getIntOr("XpLevel", 0), before.getFloatOr("XpP", 0));
                if (amount.signum() <= 0 || amount.add(CarpetOrgExperience.read(viewer)).compareTo(CarpetOrgExperience.MAX_TOTAL) > 0) return false;

                String token = target.id() + " " + UUID.randomUUID();
                data.set(CLAIM, PersistentDataType.STRING, token);
                viewer.getBukkitEntity().saveData();
                if (!token.equals(load(viewer, viewer.getUUID()).getCompoundOrEmpty("BukkitValues").getStringOr(CLAIM.toString(), ""))) {
                    data.remove(CLAIM);
                    return false;
                }
                var after = before.copy();
                var tags = after.getCompoundOrEmpty("BukkitValues");
                tags.putString(receipt(viewer), token + " " + amount);
                after.put("BukkitValues", tags);
                after.putInt("XpLevel", 0);
                after.putFloat("XpP", 0);
                after.putInt("XpTotal", 0);
                if (!ACTIVE.contains(target.id()) || CarpetFakeOfflineInventory.editing(target.id())) return false;
                CarpetFakeOfflineInventory.replace(file(viewer, target.id()), before, after);
            }
            return recover(viewer);
        } catch (IOException | RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot take offline XP from {}", target.id(), failure);
            return false;
        } finally {
            ACTIVE.remove(target.id());
        }
    }

    static void observe(ServerPlayer player) {
        if (player instanceof ServerBot || player.tickCount < 2 || CHECKED.containsKey(player)) return;
        CHECKED.put(player, true);
        try {
            recover(player);
        } catch (IOException | RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().error("Pending offline XP for {}", player.getUUID(), failure);
        }
    }

    private static boolean recover(ServerPlayer viewer) throws IOException {
        var data = viewer.getBukkitEntity().getPersistentDataContainer();
        String token = data.get(CLAIM, PersistentDataType.STRING);
        if (token == null) return false;
        UUID target = UUID.fromString(token.split(" ", 2)[0]);
        var source = load(viewer, target);
        String debit = source.getCompoundOrEmpty("BukkitValues").getStringOr(receipt(viewer), "");
        if (!debit.startsWith(token + " ")) {
            // Interrupted before the atomic source debit.
            data.remove(CLAIM);
            return false;
        }
        var amount = new BigInteger(debit.substring(token.length() + 1));
        var previous = CarpetOrgExperience.read(viewer);
        if (amount.signum() <= 0 || amount.add(previous).compareTo(CarpetOrgExperience.MAX_TOTAL) > 0) return false;
        CarpetOrgExperience.write(viewer, previous.add(amount));
        data.remove(CLAIM);
        viewer.getBukkitEntity().saveData();
        if (token.equals(load(viewer, viewer.getUUID()).getCompoundOrEmpty("BukkitValues").getStringOr(CLAIM.toString(), ""))) {
            CarpetOrgExperience.write(viewer, previous);
            data.set(CLAIM, PersistentDataType.STRING, token);
            throw new IOException("Could not persist offline XP credit");
        }
        viewer.sendSystemMessage(Component.literal("Offline XP +" + amount));
        return true;
    }
}
