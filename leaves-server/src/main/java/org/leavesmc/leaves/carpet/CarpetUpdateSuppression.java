// SPDX-License-Identifier: LGPL-3.0-or-later
package org.leavesmc.leaves.carpet;

import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;
import org.leavesmc.leaves.util.UpdateSuppressionException;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** AMS custom suppressor and the shared Leaves, AMS and TIS crash guard. */
public final class CarpetUpdateSuppression {
    private static final String FORCE = "amsUpdateSuppressionCrashFixForceMode";
    private static MinecraftServer loadedServer;
    private static boolean forceMode;
    private static boolean unreadableFile;

    private CarpetUpdateSuppression() {}

    public static boolean guarded() {
        return LeavesConfig.modify.updateSuppressionCrashFix || GeneralCompatConfig.yeetUpdateSuppressionCrash
            || !"false".equals(GeneralCompatConfig.amsUpdateSuppressionCrashFix);
    }

    public static boolean ignoreUpwards() {
        // The TIS trapdoor rule only changes dust survival and wire connections.
        return ignoreDiodeSupportUpdate() || GeneralCompatConfig.dustTrapdoorReintroduced;
    }

    public static boolean ignoreDiodeSupportUpdate() {
        return LeavesConfig.modify.oldMC.updater.redstoneIgnoreUpwardsUpdate || GeneralCompatConfig.simpleUpdateSkipper;
    }

    public static Component lockedMessage(net.minecraft.server.level.ServerPlayer player) {
        return Component.literal(CarpetTranslations.languageFor(player.getBukkitEntity()).startsWith("zh")
            ? "无法打开用作更新抑制器的潜影盒" : "You cannot open this update-suppression shulker box");
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal(FORCE)
            .requires(source -> Commands.LEVEL_GAMEMASTERS.check(source.permissions()))
            .then(Commands.argument("mode", BoolArgumentType.bool()).executes(context -> {
                var source = context.getSource();
                var server = source.getServer();
                boolean enabled = BoolArgumentType.getBool(context, "mode");
                load(server);
                if (unreadableFile) {
                    source.sendFailure(Component.literal("The original AMS suppression force mode file is unreadable."));
                    return 0;
                }
                try {
                    save(server, enabled);
                } catch (IOException failure) {
                    com.mojang.logging.LogUtils.getLogger().error("Cannot save AMS suppression force mode", failure);
                    source.sendFailure(Component.literal("Cannot save AMS suppression force mode."));
                    return 0;
                }
                forceMode = enabled;
                applyForceMode();
                boolean chinese = CarpetTranslations.languageFor(source.getBukkitSender()).startsWith("zh");
                String label = chinese ? (enabled ? "force 模式" : "lazy 模式") : (enabled ? "force mode" : "lazy mode");
                source.sendSuccess(() -> Component.literal("[ " + label + " ]"), false);
                return 1;
            })));
    }

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("carpetamsaddition").resolve(FORCE + ".json");
    }

    private static void save(MinecraftServer server, boolean enabled) throws IOException {
        Path target = file(server);
        Files.createDirectories(target.getParent());
        Path pending = Files.createTempFile(target.getParent(), FORCE, ".tmp");
        try {
            Files.writeString(pending, "{\"" + FORCE + "\":" + enabled + "}\n");
            try {
                Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private static void load(MinecraftServer server) {
        if (loadedServer == server) return;
        reset();
        loadedServer = server;
        Path file = file(server);
        if (Files.notExists(file)) return;
        try {
            var value = JsonParser.parseString(Files.readString(file)).getAsJsonObject().get(FORCE);
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
                throw new IllegalArgumentException("Missing AMS force mode flag");
            }
            forceMode = value.getAsBoolean();
        } catch (IOException | RuntimeException failure) {
            unreadableFile = true;
            com.mojang.logging.LogUtils.getLogger().error("Cannot load AMS suppression force mode", failure);
        }
    }

    public static void tick(MinecraftServer server) {
        load(server);
        applyForceMode();
    }

    public static void reset() {
        loadedServer = null;
        forceMode = false;
        unreadableFile = false;
    }

    private static void applyForceMode() {
        if (forceMode && !"none".equals(GeneralCompatConfig.customBlockUpdateSuppressor)
                && !"true".equals(GeneralCompatConfig.amsUpdateSuppressionCrashFix)) {
            // Keep the runtime rule, observers and connected Carpet clients in sync.
            CarpetRuleChanges.change("amsUpdateSuppressionCrashFix", "true", Cause.CONFIGURATION,
                CarpetTranslations.forSender(null), false);
        }
    }

    public static void neighborChanged(BlockState state, Level level, BlockPos pos, Block source) {
        String selected = GeneralCompatConfig.customBlockUpdateSuppressor;
        if ("none".equals(selected) || !BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(selected)) return;
        applyForceMode();
        var failure = new Suppression();
        if (guarded()) throw new UpdateSuppressionException(pos.immutable(), level, source, null, failure);
        throw failure;
    }

    private static final class Suppression extends RuntimeException {
        private Suppression() {
            super("AMS Throwable Suppression", null, false, false);
        }
    }
}
