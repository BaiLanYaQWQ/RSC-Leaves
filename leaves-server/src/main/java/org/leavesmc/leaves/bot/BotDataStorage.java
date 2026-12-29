package org.leavesmc.leaves.bot;

import ca.spottedleaf.dataconverter.minecraft.MCDataConverter;
import ca.spottedleaf.dataconverter.minecraft.datatypes.MCTypeRegistry;
import ca.spottedleaf.dataconverter.minecraft.util.Version;
import com.mojang.logging.LogUtils;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.util.TagUtil;
import org.slf4j.Logger;

import java.io.File;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class BotDataStorage {

    private static final Logger LOGGER = LogUtils.getLogger();
    private final File botDir;
    private final File botListFile;

    private final CompoundTag savedBotList;

    public BotDataStorage(LevelStorageSource.@NotNull LevelStorageAccess session, String dataDir, String listFileName) {
        this.botDir = session.getLevelPath(new LevelResource(dataDir)).toFile();
        this.botListFile = session.getLevelPath(new LevelResource(listFileName)).toFile();
        this.botDir.mkdirs();

        this.savedBotList = new CompoundTag();
        if (this.botListFile.exists() && this.botListFile.isFile()) {
            try {
                Optional.of(NbtIo.readCompressed(this.botListFile.toPath(), NbtAccounter.unlimitedHeap())).ifPresent(tag -> {
                    for (Map.Entry<String, Tag> entry : tag.entrySet()) {
                        savedBotList.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
                    }
                });
            } catch (Exception exception) {
                BotDataStorage.LOGGER.warn("Failed to load player data list");
            }
        }
    }

    public void save(Player player) {
        try {
            CompoundTag nbt = TagUtil.saveEntityWithoutId(player);
            File file = new File(this.botDir, player.getStringUUID() + ".dat");

            CarpetBotInventoryStore.replace(file.toPath(), nbt);
        } catch (Exception exception) {
            BotDataStorage.LOGGER.warn("Failed to save fakeplayer data for {}", player.getScoreboardName(), exception);
            return;
        }

        if (player instanceof ServerBot bot) {
            CompoundTag nbt = new CompoundTag();
            nbt.putString("name", bot.createState.fullName());
            nbt.store("uuid", UUIDUtil.CODEC, bot.getUUID());
            nbt.putBoolean("resume", bot.resume);
            this.savedBotList.put(bot.createState.fullName().toLowerCase(Locale.ROOT), nbt);
            this.saveBotList();
        }
    }

    public Optional<ValueInput> load(@NotNull ServerBot bot, ProblemReporter reporter) {
        String name = bot.nameAndId().name();
        File file = new File(this.botDir, bot.nameAndId().id() + ".dat");
        return this.load(name, file).flatMap(nbt -> {
            ValueInput valueInput = TagValueInput.create(reporter, bot.registryAccess(), nbt);
            bot.load(valueInput);
            // Carpet must still validate the target world and run the spawn callback.
            if (bot.isCarpetBot()) return Optional.of(valueInput);
            if (!file.delete()) {
                BotDataStorage.LOGGER.warn("Failed to delete fakeplayer data for {}", name);
                return Optional.empty();
            }
            this.removeSavedData(name);
            return Optional.of(valueInput);
        });
    }

    boolean finishCarpetLoad(ServerBot bot) {
        String name = bot.getScoreboardName().toLowerCase(Locale.ROOT);
        if (!this.savedBotList.contains(name) || !bot.getUUID().equals(this.getUUIDFromLower(name))) return false;
        Tag previous = this.savedBotList.remove(name);
        if (!this.saveBotList()) {
            this.savedBotList.put(name, previous);
            return false;
        }
        File file = new File(this.botDir, bot.getStringUUID() + ".dat");
        if (!file.delete()) LOGGER.warn("Failed to remove unlisted Carpet login snapshot {}", file);
        return true;
    }

    public void removeSavedData(String name) {
        this.savedBotList.remove(name.toLowerCase(Locale.ROOT));
        this.saveBotList();
    }

    private Optional<CompoundTag> load(String name, File file) {
        if (!file.exists() || !file.isFile()) {
            LOGGER.warn("Failed to load bot {}, the file {} DOES NOT EXIST!", name, file);
            return Optional.empty();
        }
        try {
            CompoundTag tag = NbtIo.readCompressed(file.toPath(), NbtAccounter.unlimitedHeap());
            int version = NbtUtils.getDataVersion(tag);
            return Optional.of(MCDataConverter.convertTag(MCTypeRegistry.PLAYER, DataFixTypes.PLAYER, tag, version, Version.getCurrentVersion()));
        } catch (Exception exception) {
            BotDataStorage.LOGGER.warn("Failed to load fakeplayer data for {}", name);
        }
        return Optional.empty();
    }

    public Optional<CompoundTag> read(String uuid) {
        File file = new File(this.botDir, uuid + ".dat");
        if (file.exists() && file.isFile()) {
            try {
                return Optional.of(NbtIo.readCompressed(file.toPath(), NbtAccounter.unlimitedHeap()));
            } catch (Exception exception) {
                BotDataStorage.LOGGER.warn("Failed to read fakeplayer data for {}", uuid);
            }
        }
        return Optional.empty();
    }

    private boolean saveBotList() {
        try {
            CarpetBotInventoryStore.replace(this.botListFile.toPath(), this.savedBotList);
            return true;
        } catch (Exception exception) {
            LOGGER.warn("Failed to save fakeplayer data list", exception);
            return false;
        }
    }

    public CompoundTag getSavedBotList() {
        return savedBotList;
    }

    public UUID getUUIDFromLower(String lowerName) {
        return savedBotList.getCompoundOrEmpty(lowerName).read("uuid", UUIDUtil.CODEC).orElseThrow();
    }

    public String getNameFromLower(String lowerName) {
        return savedBotList.getCompoundOrEmpty(lowerName).getString("name").orElseThrow();
    }
}
