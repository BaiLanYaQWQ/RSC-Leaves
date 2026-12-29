package org.leavesmc.leaves.bot;

import com.mojang.logging.LogUtils;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Container;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelResource;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Separate from resident login snapshots and all real-player saves. */
final class CarpetBotInventoryStore {
    private static final Logger LOGGER = LogUtils.getLogger();
    private final Path directory;

    CarpetBotInventoryStore(MinecraftServer server) {
        directory = server.storageSource.getLevelPath(new LevelResource("carpet_fakeplayer_inventories"));
    }

    static boolean keepOnDeath(ServerBot bot, DamageSource source) {
        return bot.isCarpetBot() && (bot.isSpectator() || bot.level().getGameRules().get(GameRules.KEEP_INVENTORY)
            || GeneralCompatConfig.fakePlayerKeepInventory && ("unconditional".equals(GeneralCompatConfig.fakePlayerKeepInventoryCondition)
                || source != null && (source.getEntity() instanceof Player || source.getDirectEntity() instanceof Player
                    || bot.getKillCredit() instanceof Player || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY))));
    }

    private Path file(String name) {
        return directory.resolve(BotUtil.getBotUUID(name.toLowerCase(Locale.ROOT)) + ".dat");
    }

    boolean unclaimed(String name) {
        return !Files.notExists(file(name), LinkOption.NOFOLLOW_LINKS);
    }

    static void replace(Path file, CompoundTag tag) throws IOException {
        replace(file, tag, true);
    }

    static void replace(Path file, CompoundTag tag, boolean requireAtomic) throws IOException {
        var temporary = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            NbtIo.writeCompressed(tag, temporary);
            movePrepared(temporary, file, requireAtomic);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void movePrepared(Path temporary, Path file, boolean requireAtomic) throws IOException {
        try {
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            // Keep /bot available on legacy filesystems. Carpet state and inventories require atomic replacement.
            if (requireAtomic) throw unsupported;
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    boolean save(ServerBot bot, boolean keep, BooleanSupplier retire) {
        try {
            String name = bot.getScoreboardName();
            if (unclaimed(name)) throw new IOException("An unclaimed inventory already exists");
            if (bot.getEnderChestInventory().isEmpty() && (!keep || bot.getInventory().isEmpty()
                    && bot.totalExperience == 0 && bot.experienceLevel == 0 && bot.experienceProgress == 0)) return retire.getAsBoolean();
            var file = file(name);
            Files.createDirectories(directory);
            var data = NbtUtils.addCurrentDataVersion(new CompoundTag());
            data.putString("Name", bot.getScoreboardName());
            if (bot.createPlayer != null) data.store("Owner", UUIDUtil.CODEC, bot.createPlayer);
            data.putBoolean("Privileged", !bot.gameMode().isSurvival());
            if (keep) {
                encode(bot, data, "Inventory", bot.getInventory());
                data.putInt("Selected", bot.getInventory().getSelectedSlot());
                data.putInt("XpLevel", bot.experienceLevel);
                data.putInt("XpTotal", bot.totalExperience);
                data.putFloat("XpP", bot.experienceProgress);
            }
            encode(bot, data, "EnderItems", bot.getEnderChestInventory());
            replace(file, data);
            // The online snapshot remains authoritative until the roster commit succeeds.
            if (retire.getAsBoolean()) return true;
            Files.delete(file);
            return false;
        } catch (Exception failure) {
            LOGGER.error("Could not keep Carpet inventory for {}, leaving the bot online", bot.getScoreboardName(), failure);
            return false;
        }
    }

    private static void encode(ServerBot bot, CompoundTag data, String key, Container inventory) {
        var stacks = new ArrayList<ItemStack>(inventory.getContainerSize());
        for (int i = 0; i < inventory.getContainerSize(); i++) stacks.add(inventory.getItem(i));
        var ops = bot.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        data.put(key, ItemStack.OPTIONAL_CODEC.listOf().encodeStart(ops, stacks).getOrThrow());
    }

    private static List<ItemStack> decode(ServerBot bot, CompoundTag data, String key, Container target) {
        var ops = bot.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var items = ItemStack.OPTIONAL_CODEC.listOf().parse(ops, data.get(key)).getOrThrow();
        boolean sizeMatches = "EnderItems".equals(key)
            ? items.size() == 27 || items.size() == 54 : items.size() == target.getContainerSize();
        if (!sizeMatches || !target.isEmpty()) {
            throw new IllegalArgumentException("The destination inventory size or contents changed");
        }
        return items;
    }

    /** Called after both spawn callbacks, before the player is published in the world. */
    boolean restore(ServerBot bot) {
        var file = file(bot.getScoreboardName());
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return true;
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid inventory file");
            var data = NbtIo.readCompressed(file, NbtAccounter.create(64L << 20));
            if (!bot.getScoreboardName().equalsIgnoreCase(data.getStringOr("Name", ""))) return false;
            var creator = bot.createState.creator();
            boolean operator = creator == null || creator.isOp();
            if (!operator && (data.getBooleanOr("Privileged", true) || bot.createPlayer == null
                    || !bot.createPlayer.equals(data.read("Owner", UUIDUtil.CODEC).orElse(null)))) return false;
            var inventory = bot.getInventory();
            var ender = bot.getEnderChestInventory();
            var items = data.contains("Inventory") ? decode(bot, data, "Inventory", inventory) : List.<ItemStack>of();
            var chest = decode(bot, data, "EnderItems", ender);
            if (!items.isEmpty()) {
                for (int i = 0; i < items.size(); i++) inventory.setItem(i, items.get(i));
                inventory.setSelectedSlot(data.getIntOr("Selected", 0));
                bot.experienceLevel = data.getIntOr("XpLevel", 0);
                bot.totalExperience = data.getIntOr("XpTotal", 0);
                bot.experienceProgress = data.getFloatOr("XpP", 0);
            }
            bot.carpetLoadEnderChest(java.util.stream.IntStream.range(0, chest.size())
                .filter(i -> !chest.get(i).isEmpty()).mapToObj(i -> new net.minecraft.world.ItemStackWithSlot(i, chest.get(i))).toList());
            Files.delete(file);
            return true;
        } catch (Exception failure) {
            LOGGER.error("Could not restore Carpet inventory for {}", bot.getScoreboardName(), failure);
            return false;
        }
    }
}
