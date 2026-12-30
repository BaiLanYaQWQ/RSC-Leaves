// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 OrgCreeperCommandTask for Leaves.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class CarpetCreeperCommand {
    private static final Object CONSOLE = new Object();
    private static final Map<Object, Task> ACTIVE = new IdentityHashMap<>();

    private CarpetCreeperCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        dispatcher.register(literal("creeper").requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandCreeper))
            .then(argument("player", EntityArgument.player()).executes(c -> start(c.getSource(), EntityArgument.getPlayer(c, "player")))));
    }

    private static int start(CommandSourceStack source, ServerPlayer player) {
        Object owner = source.getPlayer() == null ? CONSOLE : source.getPlayer();
        if (ACTIVE.containsKey(owner)) {
            source.sendFailure(Component.literal("Wait for your previous creeper task to finish."));
            return 0;
        }
        var level = player.level();
        var center = player.blockPosition();
        var positions = new ArrayList<BlockPos>();
        for (var pos : BlockPos.betweenClosed(center.offset(-3, -1, -3), center.offset(3, 1, 3))) {
            if (level.isLoadedAndInBounds(pos) && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above())
                && level.getBlockState(pos.below()).isRedstoneConductor(level, pos.below())) positions.add(pos.immutable());
        }
        var pos = positions.isEmpty() ? center : positions.get(player.getRandom().nextInt(positions.size()));
        var creeper = new Creeper(EntityTypes.CREEPER, level);
        creeper.snapTo(Vec3.atBottomCenterOf(pos), 0, 0);
        // This temporary creeper must not save to disk or detonate independently of the command.
        creeper.persist = false;
        creeper.setNoAi(true);
        creeper.maxSwell = Integer.MAX_VALUE;
        var task = new Task(owner, player, creeper);
        ACTIVE.put(owner, task);
        boolean accepted = false;
        try {
            accepted = level.addFreshEntity(creeper, CreatureSpawnEvent.SpawnReason.CUSTOM) && !creeper.isRemoved();
            if (!accepted) source.sendFailure(Component.literal("Creeper spawn cancelled."));
            return accepted ? 1 : 0;
        } finally {
            if (!accepted) task.close();
        }
    }

    public static void tick(MinecraftServer server) {
        if (ACTIVE.isEmpty()) return;
        for (var task : List.copyOf(ACTIVE.values())) {
            if (!task.valid() || "false".equals(GeneralCompatConfig.commandCreeper)) {
                task.close();
            } else if (server.tickRateManager().runsNormally()) {
                task.step();
            }
        }
    }

    public static void reset() {
        for (var task : List.copyOf(ACTIVE.values())) task.close();
    }

    private static final class Task {
        private final Object owner;
        private final ServerPlayer player;
        private final Creeper creeper;
        private int countdown = 30;

        Task(Object owner, ServerPlayer player, Creeper creeper) {
            this.owner = owner;
            this.player = player;
            this.creeper = creeper;
        }

        boolean valid() {
            return player.isAlive() && player.connection != null && player.connection.isAcceptingMessages()
                && creeper.isAlive() && player.level() == creeper.level() && creeper.distanceToSqr(player) <= 49.0;
        }

        void step() {
            if (countdown == 30) {
                creeper.playSound(SoundEvents.CREEPER_PRIMED, 1.0F, 0.5F);
                creeper.gameEvent(GameEvent.PRIME_FUSE);
            }
            if (--countdown != 0) return;
            try {
                var event = CraftEventFactory.callExplosionPrimeEvent(creeper, 3.0F, false);
                if (!event.isCancelled() && valid()) {
                    player.level().explode(creeper, creeper.getX(), player.getY(), player.getZ(),
                        event.getRadius(), false, Level.ExplosionInteraction.NONE);
                }
            } finally {
                close();
            }
        }

        void close() {
            ACTIVE.remove(owner, this);
            if (!creeper.isRemoved()) creeper.discard();
        }
    }
}
