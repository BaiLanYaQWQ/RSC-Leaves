/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Adapted from Carpet TIS Addition, Fallen_Breath and contributors.
 * Upstream revision: 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
 */
package org.leavesmc.leaves.carpet.tis;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import org.leavesmc.leaves.carpet.CarpetCommandPermissions;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.entity.CraftPlayer;

import java.util.Locale;

public final class TisRaycastCommand {
    private TisRaycastCommand() {
    }

    public static void register(final CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("raycast")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandRaycast))
                .then(Commands.literal("emsim").requires(source -> "endermelon".equals(GeneralCompatConfig.ultraSecretSetting))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .then(Commands.argument("max_r", IntegerArgumentType.integer()).executes(context -> {
                                    context.getSource().getEntityOrException();
                                    TisRaycastSimulator.simulate(context.getSource(), BlockPosArgument.getLoadedBlockPos(context, "pos"), IntegerArgumentType.getInteger(context, "max_r"));
                                    return 0;
                                }))))
                .then(Commands.literal("block")
                        .then(Commands.argument("start", Vec3Argument.vec3())
                                .then(Commands.argument("end", Vec3Argument.vec3()).executes(TisRaycastCommand::raycast)
                                        .then(Commands.argument("shapeMode", StringArgumentType.word())
                                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(java.util.Arrays.stream(ClipContext.Block.values()).map(mode -> mode.name().toLowerCase(Locale.ROOT)), builder))
                                                .executes(TisRaycastCommand::raycast)
                                                .then(Commands.argument("fluidMode", StringArgumentType.word())
                                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(java.util.Arrays.stream(ClipContext.Fluid.values()).map(mode -> mode.name().toLowerCase(Locale.ROOT)), builder))
                                                        .executes(TisRaycastCommand::raycast)))))));
    }

    private static int raycast(final CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        Vec3 from = Vec3Argument.getVec3(context, "start");
        Vec3 to = Vec3Argument.getVec3(context, "end");
        ClipContext.Block block = enumArgument(context, "shapeMode", ClipContext.Block.COLLIDER);
        ClipContext.Fluid fluid = enumArgument(context, "fluidMode", ClipContext.Fluid.NONE);
        Entity entity = source.getEntityOrException();
        var trace = new ClipContext(from, to, block, fluid, entity);
        // Use the native per-position clip. Paper returns MISS on an unloaded chunk.
        var hit = BlockGetter.traverseBlocks(from, to, trace,
            (clip, pos) -> source.getLevel().clip(clip, pos),
            clip -> BlockHitResult.miss(to, Direction.getApproximateNearest(from.x - to.x, from.y - to.y, from.z - to.z),
                BlockPos.containing(to)));
        Component result;
        if (hit.getType() == HitResult.Type.MISS) {
            result = TisTranslations.text("command.raycast.missed");
        } else {
            var state = source.getLevel().getBlockStateIfLoaded(hit.getBlockPos());
            result = TisTranslations.text("command.raycast.hit")
                .append(Component.literal(" " + state + " at " + hit.getBlockPos().toShortString() + " (" + hit.getLocation() + ")"));
        }
        source.sendSuccess(() -> localized(source, result), false);
        return 1;
    }

    private static Component localized(CommandSourceStack source, Component message) {
        // /execute as changes the entity, while feedback still goes to the original sender.
        return source.getBukkitSender() instanceof CraftPlayer player
            ? TisTranslations.translate(message, player.getHandle())
            : TisTranslations.translateText(message, TisTranslations.serverLanguage());
    }

    private static <T extends Enum<T>> T enumArgument(final CommandContext<CommandSourceStack> context, final String name, final T fallback) throws CommandSyntaxException {
        String text;
        try {
            text = StringArgumentType.getString(context, name);
        } catch (IllegalArgumentException absent) {
            return fallback;
        }
        try {
            return Enum.valueOf(fallback.getDeclaringClass(), text.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            var error = TisTranslations.text("command.raycast.unknown_enum." + name, text);
            throw new SimpleCommandExceptionType(localized(context.getSource(), error)).create();
        }
    }

}
