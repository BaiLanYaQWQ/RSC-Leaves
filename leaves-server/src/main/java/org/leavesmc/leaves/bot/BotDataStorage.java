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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.CraftWorld;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.util.TagUtil;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class BotDataStorage {

    private static final Logger LOGGER = LogUtils.getLogger();
    private final File botDir;
    private final File botListFile;

    private final CompoundTag savedBotList;
    private final boolean carpet;
    private boolean readable = true;

    public BotDataStorage(LevelStorageSource.@NotNull LevelStorageAccess session, String dataDir, String listFileName) {
        this(session, dataDir, listFileName, false);
    }

    BotDataStorage(LevelStorageSource.LevelStorageAccess session, String dataDir, String listFileName, boolean carpet) {
        this.carpet = carpet;
        this.botDir = session.getLevelPath(new LevelResource(dataDir)).toFile();
        this.botListFile = session.getLevelPath(new LevelResource(listFileName)).toFile();
        this.botDir.mkdirs();

        this.savedBotList = new CompoundTag();
        if (carpet ? !Files.notExists(this.botListFile.toPath(), LinkOption.NOFOLLOW_LINKS) : this.botListFile.isFile()) {
            try {
                if (carpet && !Files.isRegularFile(this.botListFile.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Not a regular Carpet roster");
                }
                var tag = NbtIo.readCompressed(this.botListFile.toPath(), limiter());
                for (Map.Entry<String, Tag> entry : tag.entrySet()) {
                    String key = entry.getKey().toLowerCase(Locale.ROOT);
                    if (carpet && savedBotList.contains(key)) throw new IOException("Duplicate Carpet roster entry: " + key);
                    savedBotList.put(key, entry.getValue());
                }
            } catch (Exception exception) {
                this.readable = false;
                BotDataStorage.LOGGER.warn("Failed to load player data list {}", this.botListFile, exception);
            }
        }
    }

    private NbtAccounter limiter() {
        return this.carpet ? NbtAccounter.create(64L << 20) : NbtAccounter.unlimitedHeap();
    }

    boolean readable() {
        return this.readable;
    }

    /** A bad name or identity must not stop other worlds from loading. Keep the bad entry for recovery. */
    Optional<String> carpetName(String key) {
        var entry = this.savedBotList.getCompoundOrEmpty(key);
        return entry.getString("name").filter(name -> name.matches("[a-zA-Z0-9_]{4,16}")
            && key.equals(name.toLowerCase(Locale.ROOT)) && entry.read("uuid", UUIDUtil.CODEC).isPresent());
    }

    boolean manualCarpetLogin(String key) {
        return carpetName(key).isPresent() && this.savedBotList.getCompoundOrEmpty(key).getBooleanOr("manual", false);
    }

    private static boolean validSnapshot(CompoundTag data, String name, UUID id) {
        return id.equals(data.read("UUID", UUIDUtil.CODEC).orElse(null))
            && name.equals(data.getCompoundOrEmpty("createStatus").getStringOr("name", ""));
    }

    /** Commit the snapshot before retiring the actor. Never unlink its last usable roster entry first. */
    boolean saveCarpet(ServerBot bot, boolean manual) {
        if (!this.carpet || !this.readable || !bot.isCarpetBot() || bot.isCarpetShadow()) return false;
        String name = bot.getScoreboardName();
        String key = name.toLowerCase(Locale.ROOT);
        try {
            if (this.savedBotList.contains(key) && (carpetName(key).filter(name::equals).isEmpty()
                    || !bot.getUUID().equals(this.getUUIDFromLower(key)))) {
                throw new IOException("An unrelated Carpet snapshot owns this name");
            }
            var reporter = new ProblemReporter.Collector();
            var output = TagValueOutput.createWithContext(reporter, bot.registryAccess());
            bot.saveWithoutId(output);
            var state = output.buildResult();
            if (!reporter.isEmpty() || !validSnapshot(state, name, bot.getUUID())) {
                throw new IOException("Invalid Carpet snapshot: " + reporter.getReport());
            }
            var entry = new CompoundTag();
            entry.putString("name", name);
            entry.store("uuid", UUIDUtil.CODEC, bot.getUUID());
            entry.putBoolean("resume", true);
            if (manual) entry.putBoolean("manual", true);
            var file = this.botDir.toPath().resolve(bot.getStringUUID() + ".dat");
            CarpetBotInventoryStore.replace(file, state);
            if (entry.equals(this.savedBotList.get(key))
                    && Files.isRegularFile(this.botListFile.toPath(), LinkOption.NOFOLLOW_LINKS)) return true;
            var next = this.savedBotList.copy();
            next.put(key, entry);
            CarpetBotInventoryStore.replace(this.botListFile.toPath(), next);
            this.savedBotList.put(key, entry);
            return true;
        } catch (Exception failure) {
            LOGGER.error("Could not save Carpet player {} in {}, retaining the actor and its last roster entry", name, this.botDir, failure);
            return false;
        }
    }

    record ManualLogin(UUID id, ValueInput input) {}

    /** Manual spawning supplies a fresh identity, mode and location. Reuse only the saved gameplay state. */
    Optional<ManualLogin> manualLogin(ServerBot bot) {
        String key = bot.getScoreboardName().toLowerCase(Locale.ROOT);
        if (!this.readable || !manualCarpetLogin(key)) return Optional.empty();
        UUID id = this.getUUIDFromLower(key);
        String name = this.getNameFromLower(key);
        try {
            var tag = this.load(name, new File(this.botDir, id + ".dat")).orElseThrow();
            if (!validSnapshot(tag, name, id)) throw new IOException("Carpet snapshot identity mismatch");
            var creator = bot.createState.creator();
            if (creator != null && !creator.isOp()) {
                var owner = tag.getCompoundOrEmpty("createStatus").getStringOr("owner", "");
                if (bot.createPlayer == null || !bot.createPlayer.toString().equals(owner)
                        || !tag.read("playerGameType", GameType.LEGACY_ID_CODEC).orElseThrow().isSurvival()) return Optional.empty();
            }
            // The spawn command, not the old session, determines privileges and flight.
            tag.remove("abilities");
            tag.remove("playerGameType");
            tag.remove("previousPlayerGameType");
            if (!id.equals(bot.getUUID())) {
                for (var entry : tag.getListOrEmpty("ender_pearls")) {
                    if (entry instanceof CompoundTag pearl && id.equals(pearl.read("Owner", UUIDUtil.CODEC).orElse(null))) {
                        pearl.store("Owner", UUIDUtil.CODEC, bot.getUUID());
                    }
                }
            }
            var reporter = new ProblemReporter.Collector();
            var input = TagValueInput.create(reporter, bot.registryAccess(), tag);
            bot.restoreCarpetSpawn(input);
            if (!reporter.isEmpty()) throw new IOException("Invalid Carpet data: " + reporter.getReport());
            return Optional.of(new ManualLogin(id, input));
        } catch (Exception failure) {
            LOGGER.warn("Failed to restore non-resident Carpet player {}", name, failure);
            return Optional.empty();
        }
    }

    public void save(Player player) {
        saveLegacy(player, null);
    }

    /** Keep the existing API and NBT format. A manual save also retires its previous resident entry. */
    boolean saveLegacy(Player player, BotDataStorage previousStorage) {
        if (this.carpet || !this.readable) return false;
        try {
            CompoundTag data = TagUtil.saveEntityWithoutId(player);
            var file = this.botDir.toPath().resolve(player.getStringUUID() + ".dat");
            CarpetBotInventoryStore.replace(file, data, false);
        } catch (Exception failure) {
            LOGGER.warn("Failed to save fakeplayer data for {}", player.getScoreboardName(), failure);
            return false;
        }
        if (!(player instanceof ServerBot bot)) return true;
        String name = bot.createState.fullName();
        String key = name.toLowerCase(Locale.ROOT);
        Tag previous = previousStorage == null ? null : previousStorage.savedBotList.get(key);
        if (previous != null && !previousStorage.changeLegacyEntry(key, null)) return false;
        CompoundTag entry = new CompoundTag();
        entry.putString("name", name);
        entry.store("uuid", UUIDUtil.CODEC, bot.getUUID());
        entry.putBoolean("resume", previousStorage == null && bot.resume);
        if (changeLegacyEntry(key, entry)) return true;
        if (previous != null && !previousStorage.changeLegacyEntry(key, previous)) {
            LOGGER.error("Could not restore the previous resident entry for {}, leaving the bot online", name);
        }
        return false;
    }

    static @Nullable ServerLevel savedWorld(ValueInput input) {
        var most = input.getLong("WorldUUIDMost");
        var least = input.getLong("WorldUUIDLeast");
        if (most.isEmpty() || least.isEmpty()) return null;
        var world = Bukkit.getWorld(new UUID(most.orElseThrow(), least.orElseThrow()));
        return world instanceof CraftWorld craft ? craft.getHandle() : null;
    }

    public Optional<ValueInput> load(@NotNull ServerBot bot, ProblemReporter reporter) {
        String name = bot.nameAndId().name();
        File file = new File(this.botDir, bot.nameAndId().id() + ".dat");
        return this.load(name, file).flatMap(nbt -> {
            if (bot.isCarpetBot() && !validSnapshot(nbt, name, bot.getUUID())) {
                LOGGER.warn("Mismatched Carpet snapshot for {}", name);
                return Optional.empty();
            }
            ValueInput valueInput = TagValueInput.create(reporter, bot.registryAccess(), nbt);
            bot.load(valueInput);
            // Carpet must still validate the target world and run the spawn callback.
            if (bot.isCarpetBot()) return Optional.of(valueInput);
            if (savedWorld(valueInput) == null) {
                LOGGER.warn("The world for {} is unavailable. Load that world before retrying /bot load.", name);
                return Optional.empty();
            }
            if (!changeLegacyEntry(name.toLowerCase(Locale.ROOT), null)) return Optional.empty();
            if (!file.delete()) LOGGER.warn("Failed to remove unlisted fakeplayer data for {}", name);
            return Optional.of(valueInput);
        });
    }

    boolean retireCarpet(String name, UUID id) {
        String key = name.toLowerCase(Locale.ROOT);
        if (!this.carpet || !this.readable || carpetName(key).isEmpty() || !id.equals(this.getUUIDFromLower(key))) return false;
        var next = this.savedBotList.copy();
        next.remove(key);
        try {
            CarpetBotInventoryStore.replace(this.botListFile.toPath(), next);
        } catch (Exception failure) {
            LOGGER.error("Failed to retire Carpet snapshot for {}", name, failure);
            return false;
        }
        this.savedBotList.remove(key);
        File file = new File(this.botDir, id + ".dat");
        if (!file.delete()) LOGGER.warn("Failed to remove unlisted Carpet login snapshot {}", file);
        return true;
    }

    public void removeSavedData(String name) {
        this.changeLegacyEntry(name.toLowerCase(Locale.ROOT), null);
    }

    private Optional<CompoundTag> load(String name, File file) {
        if (!file.exists() || !file.isFile()) {
            LOGGER.warn("Failed to load bot {}, the file {} DOES NOT EXIST!", name, file);
            return Optional.empty();
        }
        try {
            CompoundTag tag = NbtIo.readCompressed(file.toPath(), this.limiter());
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
                return Optional.of(NbtIo.readCompressed(file.toPath(), this.limiter()));
            } catch (Exception exception) {
                BotDataStorage.LOGGER.warn("Failed to read fakeplayer data for {}", uuid);
            }
        }
        return Optional.empty();
    }

    private boolean changeLegacyEntry(String key, Tag entry) {
        if (this.carpet || !this.readable) return false;
        if (entry == null && !this.savedBotList.contains(key)) return true;
        var next = this.savedBotList.copy();
        if (entry == null) next.remove(key);
        else next.put(key, entry);
        try {
            CarpetBotInventoryStore.replace(this.botListFile.toPath(), next, false);
        } catch (Exception exception) {
            LOGGER.warn("Failed to save fakeplayer data list {}", this.botListFile, exception);
            return false;
        }
        if (entry == null) this.savedBotList.remove(key);
        else this.savedBotList.put(key, entry);
        return true;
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
