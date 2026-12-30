// SPDX-License-Identifier: LGPL-3.0-or-later
// Server adaptation of Carpet TIS Addition revision 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
package org.leavesmc.leaves.carpet.tis;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import org.leavesmc.leaves.carpet.CarpetCommandPermissions;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.ComponentArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.blocks.BlockStateArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.ticks.TickPriority;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class TisManipulateCommand {
    private TisManipulateCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        dispatcher.register(literal("manipulate")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandManipulate))
                .then(TisManipulateBlocks.tree())
                .then(entityTree(context))
                .then(serverTree())
                .then(containerTree(context))
                .then(TisManipulateChunks.tree()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> entityTree(CommandBuildContext context) {
        return literal("entity").then(argument("target", EntityArgument.entities())
                .then(literal("rename")
                        .then(literal("clear").executes(c -> entities(c.getSource(), EntityArgument.getEntities(c, "target"),
                                "clear custom names", entity -> entity.setCustomName(null))))
                        .then(argument("name", ComponentArgument.textComponent(context)).executes(c -> {
                            Component name = ComponentArgument.getResolvedComponent(c, "name");
                            return entities(c.getSource(), EntityArgument.getEntities(c, "target"), "rename", entity -> entity.setCustomName(name));
                        })))
                .then(literal("persistent").executes(c -> entities(c.getSource(), EntityArgument.getEntities(c, "target").stream().filter(entity -> entity instanceof Mob).toList(),
                                "query persistence", entity -> {
                                    if (entity instanceof Mob mob) feedback(c.getSource(), entity.getName().getString()
                                            + ": persistent=" + mob.isPersistenceRequired());
                                }))
                        .then(argument("state", BoolArgumentType.bool()).executes(c -> {
                            boolean state = BoolArgumentType.getBool(c, "state");
                            return entities(c.getSource(), EntityArgument.getEntities(c, "target").stream().filter(entity -> entity instanceof Mob).toList(), "set persistence", entity -> {
                                if (entity instanceof Mob mob) mob.persistenceRequired = state;
                            });
                        })))
                .then(literal("mount").then(argument("vehicle", EntityArgument.entity()).executes(c -> {
                    Entity vehicle = EntityArgument.getEntity(c, "vehicle");
                    var targets = EntityArgument.getEntities(c, "target");
                    return operate(c.getSource(), targets, "mount", passenger ->
                            passenger != vehicle && !vehicle.isRemoved() && vehicle.level() == passenger.level()
                                && passenger.startRiding(vehicle, true, true) ? 1 : 0);
                })))
                .then(literal("dismount").executes(c -> dismount(c.getSource(), EntityArgument.getEntities(c, "target"))))
                .then(literal("velocity").executes(c -> entities(c.getSource(), EntityArgument.getEntities(c, "target"),
                                "query velocity", entity -> feedback(c.getSource(), entity.getName().getString() + ": " + entity.getDeltaMovement())))
                        .then(literal("add").then(argument("x", DoubleArgumentType.doubleArg()).then(argument("y", DoubleArgumentType.doubleArg())
                                .then(argument("z", DoubleArgumentType.doubleArg()).executes(c -> {
                                    Vec3 value = new Vec3(DoubleArgumentType.getDouble(c, "x"), DoubleArgumentType.getDouble(c, "y"), DoubleArgumentType.getDouble(c, "z"));
                                    return entities(c.getSource(), EntityArgument.getEntities(c, "target"), "add velocity", entity -> entity.push(value.x, value.y, value.z));
                                })))))
                        .then(literal("set").then(argument("x", StringArgumentType.word()).then(argument("y", StringArgumentType.word())
                                .then(argument("z", StringArgumentType.word()).executes(c -> {
                                    Vec3 value = new Vec3(number(StringArgumentType.getString(c, "x")), number(StringArgumentType.getString(c, "y")),
                                            number(StringArgumentType.getString(c, "z")));
                                    return entities(c.getSource(), EntityArgument.getEntities(c, "target"), "set velocity", entity -> entity.setDeltaMovement(value));
                                })))))));
    }

    private static double number(String text) throws CommandSyntaxException {
        String value = switch (text.toLowerCase(Locale.ROOT)) {
            case "nan" -> "NaN";
            case "inf", "infinity" -> "Infinity";
            case "-inf", "-infinity" -> "-Infinity";
            default -> text;
        };
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException bad) {
            throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.readerInvalidDouble().create(text);
        }
    }

    private static int entities(CommandSourceStack source, Collection<? extends Entity> targets, String action, Consumer<Entity> task) {
        return operate(source, targets, action, entity -> {
            task.accept(entity);
            return 1;
        });
    }

    private static int operate(CommandSourceStack source, Collection<? extends Entity> targets, String action,
                               ToIntFunction<Entity> task) {
        int changed = 0;
        for (Entity entity : List.copyOf(targets)) {
            if (!entity.isRemoved()) changed += task.applyAsInt(entity);
        }
        feedback(source, action + ": " + changed);
        return changed;
    }

    private static int dismount(CommandSourceStack source, Collection<? extends Entity> targets) {
        return operate(source, targets, "dismount", rider -> {
            if (!rider.isPassenger()) return 0;
            rider.stopRiding(false);
            return rider.isPassenger() ? 0 : 1;
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> serverTree() {
        return literal("server").then(literal("entity_id_counter")
                .executes(c -> counter(c.getSource(), ServerLevel.carpetEntityIdCounter()))
                .then(literal("show").executes(c -> counter(c.getSource(), ServerLevel.carpetEntityIdCounter())))
                .then(literal("query").then(argument("entity", EntityArgument.entity()).executes(c -> entities(c.getSource(),
                        List.of(EntityArgument.getEntity(c, "entity")), "query entity ID", entity -> counter(c.getSource(), entity.getId())))))
                .then(literal("set").then(argument("value", IntegerArgumentType.integer()).executes(c -> {
                    int value = IntegerArgumentType.getInteger(c, "value");
                    ServerLevel.carpetSetEntityIdCounter(value);
                    return counter(c.getSource(), value);
                })))
                .then(literal("add").then(argument("delta", IntegerArgumentType.integer()).executes(c -> counter(c.getSource(),
                        ServerLevel.carpetAddEntityIdCounter(IntegerArgumentType.getInteger(c, "delta")))))));
    }

    private static int counter(CommandSourceStack source, int value) {
        double negative = value >= 0 ? 100.0 * value / Integer.MAX_VALUE : 100.0;
        long distance = value > 0 ? (1L << 32) - value : -(long) value;
        double zero = 100.0 * ((1L << 32) - distance) / (1L << 32);
        feedback(source, String.format(Locale.ROOT, "Entity ID counter: %d; negative overflow %.4f%%; zero overflow %.4f%%", value, negative, zero));
        return 0;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> containerTree(CommandBuildContext context) {
        var entity = literal("entity").executes(c -> containerHelp(c.getSource(), "entity"))
                .then(literal("shuffle").executes(c -> reorder(c.getSource(), false, true)))
                .then(literal("revert").executes(c -> reorder(c.getSource(), false, false)));
        var blockEntity = literal("tileentity").executes(c -> containerHelp(c.getSource(), "tileentity"))
                .then(literal("shuffle").executes(c -> reorder(c.getSource(), true, true)))
                .then(literal("revert").executes(c -> reorder(c.getSource(), true, false)))
                .then(literal("statistic").executes(c -> blockEntityStats(c.getSource())))
                .then(literal("query").then(argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                    BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                    return owned(c.getSource(), pos, level -> {
                        var found = level.getBlockEntity(pos);
                        if (found == null) {
                            feedback(c.getSource(), "No block entity at " + pos.toShortString());
                            return 0;
                        }
                        int index = -1;
                        var tickers = level.blockEntityTickers;
                        for (int i = 0; i < tickers.size(); ++i)
                            if (!tickers.get(i).isRemoved() && tickers.get(i).getPos().equals(pos)) {
                                index = i;
                                break;
                            }
                        feedback(c.getSource(), "Block entity " + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(found.getType())
                                + " @ " + pos.toShortString() + "; world tick order " + (index < 0 ? "N/A" : index));
                        return 1;
                    });
                })));
        var tileTick = literal("tiletick").executes(c -> containerHelp(c.getSource(), "tiletick"))
                .then(literal("remove").then(argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                    BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                    // The upstream modern clearArea includes the two corner positions.
                    return TisManipulateBlocks.clearTicks(c.getSource(), BoundingBox.fromCorners(pos, pos.offset(1, 1, 1)));
                })))
                .then(literal("add").then(argument("pos", BlockPosArgument.blockPos()).then(argument("block", BlockStateArgument.block(context))
                        .then(argument("delay", IntegerArgumentType.integer()).executes(c -> addTick(c, TickPriority.NORMAL))
                                .then(argument("priority", IntegerArgumentType.integer(-3, 3)).executes(c ->
                                        addTick(c, TickPriority.byValue(IntegerArgumentType.getInteger(c, "priority")))))))));
        var blockEvent = literal("blockevent").executes(c -> containerHelp(c.getSource(), "blockevent"))
                .then(literal("remove").then(argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                    BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                    return owned(c.getSource(), pos, level -> {
                        int count = level.carpetRemoveBlockEvents(BoundingBox.fromCorners(pos, pos));
                        feedback(c.getSource(), "Removed " + count + " block events");
                        return count;
                    });
                })))
                .then(literal("add").then(argument("pos", BlockPosArgument.blockPos()).then(argument("block", BlockStateArgument.block(context))
                        .then(argument("type", IntegerArgumentType.integer()).then(argument("data", IntegerArgumentType.integer()).executes(c -> {
                            BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                            Block block = BlockStateArgument.getBlock(c, "block").getState().getBlock();
                            int type = IntegerArgumentType.getInteger(c, "type"), data = IntegerArgumentType.getInteger(c, "data");
                            return owned(c.getSource(), pos, level -> {
                                level.blockEvent(pos, block, type, data);
                                return 1;
                            });
                        }))))));
        return literal("container").then(entity).then(blockEntity).then(tileTick).then(blockEvent);
    }

    private static int addTick(com.mojang.brigadier.context.CommandContext<CommandSourceStack> c, TickPriority priority) {
        BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
        Block block = BlockStateArgument.getBlock(c, "block").getState().getBlock();
        int delay = IntegerArgumentType.getInteger(c, "delay");
        return owned(c.getSource(), pos, level -> {
            level.scheduleTick(pos, block, delay, priority);
            return 1;
        });
    }

    private static int containerHelp(CommandSourceStack source, String name) {
        feedback(source, "Container " + name + ": entity/tileentity shuffle|revert, tileentity statistic|query <pos>,"
                + " tiletick/blockevent remove <pos>|add <pos> <block> ...");
        return 1;
    }

    private static int reorder(CommandSourceStack source, boolean blockEntities, boolean shuffle) {
        ServerLevel level = source.getLevel();
        int count = blockEntities ? level.carpetReorderBlockEntities(shuffle) : level.carpetReorderEntities(shuffle);
        if (count < 0) {
            feedback(source, "Cannot reorder a container during its native iteration");
            return 0;
        }
        feedback(source, (blockEntities ? "Block entities" : "Entities") + (shuffle ? " shuffled: " : " reversed: ") + count);
        return count;
    }

    private static int blockEntityStats(CommandSourceStack source) {
        Map<String, Integer> totals = new TreeMap<>();
        int count = 0;
        for (var ticker : source.getLevel().blockEntityTickers) {
            if (ticker.isRemoved()) continue;
            totals.merge(ticker.getType(), 1, Integer::sum);
            ++count;
        }
        feedback(source, "Ticking block entity statistics: " + count);
        totals.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(10)
                .forEach(entry -> feedback(source, " - " + entry.getKey() + ": " + entry.getValue()));
        return count;
    }

    static int owned(CommandSourceStack source, BlockPos pos, ToIntFunction<ServerLevel> action) {
        ServerLevel level = source.getLevel();
        if (!net.minecraft.world.level.Level.isInSpawnableBounds(pos)) {
            feedback(source, "Position is outside world bounds");
            return 0;
        }
        level.getChunkAt(pos);
        return action.applyAsInt(level);
    }

    static void feedback(CommandSourceStack source, String message) {
        TisTranslations.feedback(source, message);
    }
}
