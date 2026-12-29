// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.synchronization.SuggestionProviders;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.ArrayDeque;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.arguments.ResourceArgument.getSummonableEntityType;
import static net.minecraft.commands.arguments.ResourceArgument.resource;

public final class CarpetPerimeterInfoCommand {
    private static final ArrayDeque<Job> QUEUE = new ArrayDeque<>();
    private static final int MAX_SCANS = 16;
    private static final long BUDGET_NS = 2_000_000L;

    private CarpetPerimeterInfoCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        dispatcher.register(literal("perimeterinfo").requires(CarpetPerimeterInfoCommand::allowed)
            .executes(c -> start(c.getSource(), BlockPos.containing(c.getSource().getPosition()), null))
            .then(argument("center", BlockPosArgument.blockPos())
                .executes(c -> start(c.getSource(), BlockPosArgument.getLoadedBlockPos(c, "center"), null))
                .then(argument("mob", resource(context, Registries.ENTITY_TYPE))
                    .suggests(SuggestionProviders.cast(SuggestionProviders.SUMMONABLE_ENTITIES))
                    .executes(c -> start(c.getSource(), BlockPosArgument.getLoadedBlockPos(c, "center"),
                        getSummonableEntityType(c, "mob").value())))));
    }

    private static boolean allowed(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandPerimeterInfo);
    }

    private static int start(CommandSourceStack source, BlockPos center, @Nullable EntityType<?> type) {
        var level = source.getLevel();
        if (!level.isInWorldBounds(center) || !level.hasChunkAt(center)) {
            source.sendFailure(Component.translatable("argument.pos.unloaded"));
            return 0;
        }
        ServerPlayer owner = source.source instanceof CarpetClientCommandResult client ? client.player()
            : source.getServer().getPlayerList().getPlayers().stream().filter(p -> p.commandSource() == source.source).findFirst().orElse(null);
        if (QUEUE.size() >= MAX_SCANS || QUEUE.stream().anyMatch(job -> owner != null ? job.owner == owner : job.source.source == source.source)) {
            source.sendFailure(Component.literal("Perimeter scan already pending or queue full."));
            return 0;
        }
        Mob candidate = null;
        if (type != null) {
            if (!(type.create(level, new net.minecraft.world.entity.EntitySpawnRequest(EntitySpawnReason.COMMAND, true)) instanceof Mob mob)) {
                source.sendFailure(Component.literal("/perimeterinfo requires a mob entity to test against"));
                return 0;
            }
            candidate = mob;
        }
        QUEUE.addLast(new Job(source, owner, new CarpetPerimeterDiagnostics(level, center, candidate)));
        source.sendSuccess(() -> Component.literal("Perimeter scan started. Results will follow in chat."), false);
        return 1;
    }

    private record Job(CommandSourceStack source, @Nullable ServerPlayer owner, CarpetPerimeterDiagnostics scan) {
        boolean valid(MinecraftServer server) {
            if (!allowed(source) || server.getLevel(source.getLevel().dimension()) != source.getLevel()) return false;
            // A UUID is insufficient. A reconnected player must not receive an earlier session's report.
            return owner == null || (server.getPlayerList().getPlayer(owner.getUUID()) == owner
                && owner.connection != null && owner.connection.isAcceptingMessages());
        }

        void deliver(Component message) {
            if (source.source instanceof CarpetClientCommandResult && owner != null) owner.sendSystemMessage(message);
            else source.sendSuccess(() -> message, false);
        }
    }

    /** Bounded round-robin scanning on the world thread. No worker reads or retains a live chunk. */
    public static void tick(MinecraftServer server) {
        if (QUEUE.isEmpty()) return;
        long start = System.nanoTime();
        do {
            Job job = QUEUE.removeFirst();
            if (!job.valid(server)) continue;
            try {
                boolean done = false;
                for (int i = 0; i < 32 && !done && System.nanoTime() - start < BUDGET_NS; ++i) done = job.scan.advance();
                if (done) job.scan.report().forEach(job::deliver);
                else QUEUE.addLast(job);
            } catch (RuntimeException failure) {
                LogUtils.getLogger().warn("Carpet perimeter scan failed", failure);
                job.deliver(Component.literal("Perimeter scan failed. See server log."));
            }
        } while (!QUEUE.isEmpty() && System.nanoTime() - start < BUDGET_NS);
    }

    public static void reset() {
        QUEUE.clear();
    }
}
