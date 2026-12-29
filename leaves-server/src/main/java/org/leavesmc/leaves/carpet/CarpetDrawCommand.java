// SPDX-License-Identifier: LGPL-3.0-only
// Original Carpet geometry via Lophine 211e647. Leaves applies changes on the server thread.
package org.leavesmc.leaves.carpet;

import com.google.common.collect.Lists;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.blocks.BlockInput;
import net.minecraft.commands.arguments.blocks.BlockPredicateArgument;
import net.minecraft.commands.arguments.blocks.BlockStateArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.gamerules.GameRules;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.function.Predicate;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.SharedSuggestionProvider.suggest;

public class CarpetDrawCommand {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, final CommandBuildContext context) {
        LiteralArgumentBuilder<CommandSourceStack> command = literal("draw").
                requires((player) -> CarpetCommandPermissions.canUse(player, GeneralCompatConfig.commandDraw)).
                then(literal("sphere").
                        then(argument("center", BlockPosArgument.blockPos()).
                                then(argument("radius", IntegerArgumentType.integer(1)).
                                        then(drawShape(c -> CarpetDrawCommand.drawSphere(c, false), context))))).
                then(literal("ball").
                        then(argument("center", BlockPosArgument.blockPos()).
                                then(argument("radius", IntegerArgumentType.integer(1)).
                                        then(drawShape(c -> CarpetDrawCommand.drawSphere(c, true), context))))).
                then(literal("diamond").
                        then(argument("center", BlockPosArgument.blockPos()).
                                then(argument("radius", IntegerArgumentType.integer(1)).
                                        then(drawShape(c -> CarpetDrawCommand.drawDiamond(c, true), context))))).
                then(literal("pyramid").
                        then(argument("center", BlockPosArgument.blockPos()).
                                then(argument("radius", IntegerArgumentType.integer(1)).
                                        then(argument("height", IntegerArgumentType.integer(1)).
                                                then(argument("pointing", StringArgumentType.word()).suggests((c, b) -> suggest(new String[]{"up", "down"}, b)).
                                                        then(argument("orientation", StringArgumentType.word()).suggests((c, b) -> suggest(new String[]{"y", "x", "z"}, b)).
                                                                then(drawShape(c -> CarpetDrawCommand.drawPyramid(c, "square", true), context)))))))).
                then(literal("cone").
                        then(argument("center", BlockPosArgument.blockPos()).
                                then(argument("radius", IntegerArgumentType.integer(1)).
                                        then(argument("height", IntegerArgumentType.integer(1)).
                                                then(argument("pointing", StringArgumentType.word()).suggests((c, b) -> suggest(new String[]{"up", "down"}, b)).
                                                        then(argument("orientation", StringArgumentType.word()).suggests((c, b) -> suggest(new String[]{"y", "x", "z"}, b))
                                                                .then(drawShape(c -> CarpetDrawCommand.drawPyramid(c, "circle", true), context)))))))).
                then(literal("cylinder").
                        then(argument("center", BlockPosArgument.blockPos()).
                                then(argument("radius", IntegerArgumentType.integer(1)).
                                        then(argument("height", IntegerArgumentType.integer(1)).
                                                then(argument("orientation", StringArgumentType.word()).suggests((c, b) -> suggest(new String[]{"y", "x", "z"}, b))
                                                        .then(drawShape(c -> CarpetDrawCommand.drawPrism(c, "circle"), context))))))).
                then(literal("cuboid").
                        then(argument("center", BlockPosArgument.blockPos()).
                                then(argument("radius", IntegerArgumentType.integer(1)).
                                        then(argument("height", IntegerArgumentType.integer(1)).
                                                then(argument("orientation", StringArgumentType.word()).suggests((c, b) -> suggest(new String[]{"y", "x", "z"}, b))
                                                        .then(drawShape(c -> CarpetDrawCommand.drawPrism(c, "square"), context)))))));
        dispatcher.register(command);
    }

    private static int draw(CommandContext<CommandSourceStack> context, Command<CommandSourceStack> drawer) throws CommandSyntaxException {
        ServerLevel world = context.getSource().getLevel();
        int radius = IntegerArgumentType.getInteger(context, "radius");
        long side = 2L * radius + 1L;
        long height = side;
        if (context.getNodes().stream().anyMatch(node -> node.getNode().getName().equals("height"))) {
            height = IntegerArgumentType.getInteger(context, "height");
            if (!StringArgumentType.getString(context, "orientation").matches("(?i)[xyz]")) {
                context.getSource().sendFailure(Component.literal("Expected x, y or z"));
                return 0;
            }
        }
        // Bound the computation before allocating any positions. Use division to avoid overflow.
        int limit = world.getGameRules().get(GameRules.MAX_BLOCK_MODIFICATIONS);
        if (side > limit / side / height || world.isDebug()) {
            context.getSource().sendFailure(Component.literal("Drawing exceeds the world limit of " + limit + " blocks"));
            return 0;
        }
        return drawer.run(context);
    }

    private static int apply(CommandSourceStack source, BlockInput block, Predicate<BlockInWorld> replacement, List<BlockPos> positions) {
        ServerLevel world = source.getLevel();
        var unique = new LinkedHashSet<>(positions);
        for (BlockPos pos : unique) {
            if (!world.isInWorldBounds(pos) || !world.hasChunkAt(pos)) {
                source.sendFailure(Component.literal("Drawing extends outside the loaded world"));
                return 0;
            }
        }
        record Changed(BlockPos pos, net.minecraft.world.level.block.state.BlockState oldState) {}
        var changes = new java.util.ArrayList<Changed>();
        boolean updates = GeneralCompatConfig.fillUpdates;
        int flags = Block.UPDATE_CLIENTS | (updates ? Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS : Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
        for (BlockPos pos : unique) {
            if (replacement != null && !replacement.test(new BlockInWorld(world, pos, false))) continue;
            var old = world.getBlockState(pos);
            if (block.place(world, pos, flags)) changes.add(new Changed(pos, old));
        }
        if (updates) for (var change : changes) world.updateNeighboursOnBlockSet(change.pos(), change.oldState());
        int count = changes.size();
        source.sendSuccess(() -> Component.translatable("commands.fill.success", count), true);
        return count;
    }

    @FunctionalInterface
    private interface ArgumentExtractor<T> {
        T apply(final CommandContext<CommandSourceStack> ctx, final String argName) throws CommandSyntaxException;
    }

    private static RequiredArgumentBuilder<CommandSourceStack, BlockInput>
    drawShape(Command<CommandSourceStack> drawer, CommandBuildContext commandBuildContext) {
        return argument("block", BlockStateArgument.block(commandBuildContext)).
                executes(c -> draw(c, drawer))
                .then(literal("replace")
                        .then(argument("filter", BlockPredicateArgument.blockPredicate(commandBuildContext))
                                .executes(c -> draw(c, drawer))));
    }

    private static class ErrorHandled extends RuntimeException {
    }

    private static <T> T getArg(CommandContext<CommandSourceStack> ctx, ArgumentExtractor<T> extract, String hwat) throws CommandSyntaxException {
        return getArg(ctx, extract, hwat, false);
    }

    private static <T> T getArg(CommandContext<CommandSourceStack> ctx, ArgumentExtractor<T> extract, String hwat, boolean optional) throws CommandSyntaxException {
        T arg = null;
        try {
            arg = extract.apply(ctx, hwat);
        } catch (IllegalArgumentException e) {
            if (optional) return null;
            ctx.getSource().sendFailure(Component.literal("Missing " + hwat));
            throw new ErrorHandled();
        }
        return arg;
    }

    private static double lengthSq(double x, double y, double z) {
        return (x * x) + (y * y) + (z * z);
    }

    private static int setBlock(
            ServerLevel world, BlockPos.MutableBlockPos mbpos, int x, int y, int z,
            BlockInput block, Predicate<BlockInWorld> replacement,
            List<BlockPos> list
    ) {
        mbpos.set(x, y, z);
        list.add(mbpos.immutable());
        return 1;
    }

    private static int drawSphere(CommandContext<CommandSourceStack> ctx, boolean solid) throws CommandSyntaxException {
        BlockPos pos;
        int radius;
        BlockInput block;
        Predicate<BlockInWorld> replacement;
        try {
            pos = getArg(ctx, BlockPosArgument::getSpawnablePos, "center");
            radius = getArg(ctx, IntegerArgumentType::getInteger, "radius");
            block = getArg(ctx, BlockStateArgument::getBlock, "block");
            replacement = getArg(ctx, BlockPredicateArgument::getBlockPredicate, "filter", true);
        } catch (ErrorHandled ignored) {
            return 0;
        }

        ServerLevel world = ctx.getSource().getLevel();

        double radiusX = radius + 0.5;
        double radiusY = radius + 0.5;
        double radiusZ = radius + 0.5;

        final double invRadiusX = 1 / radiusX;
        final double invRadiusY = 1 / radiusY;
        final double invRadiusZ = 1 / radiusZ;

        final int ceilRadiusX = (int) Math.ceil(radiusX);
        final int ceilRadiusY = (int) Math.ceil(radiusY);
        final int ceilRadiusZ = (int) Math.ceil(radiusZ);

        BlockPos.MutableBlockPos mbpos = pos.mutable();
        List<BlockPos> list = Lists.newArrayList();

        double nextXn = 0;

        forX:
        for (int x = 0; x <= ceilRadiusX; ++x) {
            final double xn = nextXn;
            nextXn = (x + 1) * invRadiusX;
            double nextYn = 0;
            forY:
            for (int y = 0; y <= ceilRadiusY; ++y) {
                final double yn = nextYn;
                nextYn = (y + 1) * invRadiusY;
                double nextZn = 0;
                forZ:
                for (int z = 0; z <= ceilRadiusZ; ++z) {
                    final double zn = nextZn;
                    nextZn = (z + 1) * invRadiusZ;

                    double distanceSq = lengthSq(xn, yn, zn);
                    if (distanceSq > 1) {
                        if (z == 0) {
                            if (y == 0) {
                                break forX;
                            }
                            break forY;
                        }
                        break forZ;
                    }

                    if (!solid && lengthSq(nextXn, yn, zn) <= 1 && lengthSq(xn, nextYn, zn) <= 1 && lengthSq(xn, yn, nextZn) <= 1) {
                        continue;
                    }

                    for (int xmod = -1; xmod < 2; xmod += 2) {
                        for (int ymod = -1; ymod < 2; ymod += 2) {
                            for (int zmod = -1; zmod < 2; zmod += 2) {
                                setBlock(world, mbpos,
                                        pos.getX() + xmod * x, pos.getY() + ymod * y, pos.getZ() + zmod * z,
                                        block, replacement, list
                                );
                            }
                        }
                    }
                }
            }
        }

        return apply(ctx.getSource(), block, replacement, list);
    }

    private static int drawDiamond(CommandContext<CommandSourceStack> ctx, boolean solid) throws CommandSyntaxException {
        BlockPos pos;
        int radius;
        BlockInput block;
        Predicate<BlockInWorld> replacement;
        try {
            pos = getArg(ctx, BlockPosArgument::getSpawnablePos, "center");
            radius = getArg(ctx, IntegerArgumentType::getInteger, "radius");
            block = getArg(ctx, BlockStateArgument::getBlock, "block");
            replacement = getArg(ctx, BlockPredicateArgument::getBlockPredicate, "filter", true);
        } catch (ErrorHandled ignored) {
            return 0;
        }

        CommandSourceStack source = ctx.getSource();

        BlockPos.MutableBlockPos mbpos = pos.mutable();
        List<BlockPos> list = Lists.newArrayList();

        ServerLevel world = source.getLevel();

        for (int r = 0; r < radius; ++r) {
            int y = r - radius + 1;
            for (int x = -r; x <= r; ++x) {
                int z = r - Math.abs(x);

                setBlock(world, mbpos, pos.getX() + x, pos.getY() - y, pos.getZ() + z, block, replacement, list);
                setBlock(world, mbpos, pos.getX() + x, pos.getY() - y, pos.getZ() - z, block, replacement, list);
                setBlock(world, mbpos, pos.getX() + x, pos.getY() + y, pos.getZ() + z, block, replacement, list);
                setBlock(world, mbpos, pos.getX() + x, pos.getY() + y, pos.getZ() - z, block, replacement, list);
            }
        }

        return apply(source, block, replacement, list);
    }

    private static int fillFlat(
            ServerLevel world, BlockPos pos, int offset, double dr, boolean rectangle, String orientation,
            BlockInput block, Predicate<BlockInWorld> replacement,
            List<BlockPos> list, BlockPos.MutableBlockPos mbpos
    ) {
        int successes = 0;
        int r = Mth.floor(dr);
        double drsq = dr * dr;
        if (orientation.equalsIgnoreCase("x")) {
            for (int a = -r; a <= r; ++a)
                for (int b = -r; b <= r; ++b)
                    if (rectangle || a * a + b * b <= drsq) {
                        successes += setBlock(
                                world, mbpos, pos.getX() + offset, pos.getY() + a, pos.getZ() + b,
                                block, replacement, list
                        );
                    }
            return successes;
        }
        if (orientation.equalsIgnoreCase("y")) {
            for (int a = -r; a <= r; ++a)
                for (int b = -r; b <= r; ++b)
                    if (rectangle || a * a + b * b <= drsq) {
                        successes += setBlock(
                                world, mbpos, pos.getX() + a, pos.getY() + offset, pos.getZ() + b,
                                block, replacement, list
                        );
                    }
            return successes;
        }
        if (orientation.equalsIgnoreCase("z")) {
            for (int a = -r; a <= r; ++a)
                for (int b = -r; b <= r; ++b)
                    if (rectangle || a * a + b * b <= drsq) {
                        successes += setBlock(
                                world, mbpos, pos.getX() + b, pos.getY() + a, pos.getZ() + offset,
                                block, replacement, list
                        );
                    }
            return successes;
        }
        return 0;
    }

    private static int drawPyramid(CommandContext<CommandSourceStack> ctx, String base, boolean solid) throws CommandSyntaxException {
        BlockPos pos;
        double radius;
        int height;
        boolean pointup;
        String orientation;
        BlockInput block;
        Predicate<BlockInWorld> replacement;
        try {
            pos = getArg(ctx, BlockPosArgument::getSpawnablePos, "center");
            radius = getArg(ctx, IntegerArgumentType::getInteger, "radius") + 0.5D;
            height = getArg(ctx, IntegerArgumentType::getInteger, "height");
            pointup = getArg(ctx, StringArgumentType::getString, "pointing").equalsIgnoreCase("up");
            orientation = getArg(ctx, StringArgumentType::getString, "orientation");
            block = getArg(ctx, BlockStateArgument::getBlock, "block");
            replacement = getArg(ctx, BlockPredicateArgument::getBlockPredicate, "filter", true);
        } catch (ErrorHandled ignored) {
            return 0;
        }

        CommandSourceStack source = ctx.getSource();

        BlockPos.MutableBlockPos mbpos = pos.mutable();

        List<BlockPos> list = Lists.newArrayList();

        ServerLevel world = source.getLevel();

        boolean isSquare = base.equalsIgnoreCase("square");

        for (int i = 0; i < height; ++i) {
            double r = pointup ? radius - radius * i / height - 1 : radius * i / height;
            fillFlat(world, pos, i, r, isSquare, orientation, block, replacement, list, mbpos);
        }

        return apply(source, block, replacement, list);
    }

    private static int drawPrism(CommandContext<CommandSourceStack> ctx, String base) {
        BlockPos pos;
        double radius;
        int height;
        String orientation;
        BlockInput block;
        Predicate<BlockInWorld> replacement;
        try {
            pos = getArg(ctx, BlockPosArgument::getSpawnablePos, "center");
            radius = getArg(ctx, IntegerArgumentType::getInteger, "radius") + 0.5D;
            height = getArg(ctx, IntegerArgumentType::getInteger, "height");
            orientation = getArg(ctx, StringArgumentType::getString, "orientation");
            block = getArg(ctx, BlockStateArgument::getBlock, "block");
            replacement = getArg(ctx, BlockPredicateArgument::getBlockPredicate, "filter", true);
        } catch (ErrorHandled | CommandSyntaxException ignored) {
            return 0;
        }

        CommandSourceStack source = ctx.getSource();

        BlockPos.MutableBlockPos mbpos = pos.mutable();

        List<BlockPos> list = Lists.newArrayList();

        ServerLevel world = source.getLevel();

        boolean isSquare = base.equalsIgnoreCase("square");

        for (int i = 0; i < height; ++i) {
            fillFlat(world, pos, i, radius, isSquare, orientation, block, replacement, list, mbpos);
        }

        return apply(source, block, replacement, list);
    }
}
