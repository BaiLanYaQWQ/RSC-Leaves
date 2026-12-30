// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.pathfinder.PathComputationType;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import org.leavesmc.leaves.carpet.script.exception.ThrowStatement;
import org.leavesmc.leaves.carpet.script.exception.Throwables;
import org.leavesmc.leaves.carpet.script.value.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

import static org.leavesmc.leaves.carpet.script.LeavesScriptHost.level;

/** Read-only Scarpet queries. World reads must never cause a chunk load. */
final class WorldAccess {
    private WorldAccess() {}

    static void apply(Expression expression) {
        expression.addContextFunction("current_dimension", 0, (c, t, args) -> {
            var id = level().dimension().identifier();
            return StringValue.of(id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? id.getPath() : id.toString());
        });
        expression.addContextFunction("view_distance", 0, (c, t, args) ->
            NumericValue.of(level().getServer().getPlayerList().getViewDistance()));
        expression.addContextFunction("block", -1, (c, t, args) -> target(args, true, 0, 0).snapshot());
        expression.addContextFunction("block_state", -1, (c, t, args) -> {
            Target target = target(args, true, 0, 1);
            BlockState state = target.snapshot().state();
            if (target.next < args.size()) {
                var property = state.getBlock().getStateDefinition().getProperty(args.get(target.next).getString());
                return property == null ? Value.NULL : propertyValue(state, property);
            }
            Map<Value, Value> properties = new HashMap<>();
            for (var property : state.getProperties()) {
                properties.put(StringValue.of(property.getName()), propertyValue(state, property));
            }
            return MapValue.wrap(properties);
        });
        expression.addContextFunction("pos", 1, (c, t, args) -> {
            if (args.getFirst() instanceof EntityValue entity) return entity.position();
            if (!(args.getFirst() instanceof BlockValue block) || block.location() == null) {
                throw new InternalExpressionException("'pos' requires a positioned block or entity");
            }
            return coordinates(block.location().pos());
        });
        expression.addContextFunction("pos_offset", -1, (c, t, args) -> {
            Target target = target(args, false, 1, 2);
            String name = args.get(target.next).getString();
            Direction direction = switch (name) {
                case "x" -> Direction.EAST;
                case "y" -> Direction.UP;
                case "z" -> Direction.SOUTH;
                default -> Direction.byName(name);
            };
            if (direction == null) throw new InternalExpressionException("Unknown direction: " + name);
            int distance = args.size() == target.next + 1 ? 1 : integer(args.get(target.next + 1));
            BlockPos pos = target.position();
            return ListValue.ofNums(pos.getX() + (long) distance * direction.getStepX(),
                pos.getY() + (long) distance * direction.getStepY(), pos.getZ() + (long) distance * direction.getStepZ());
        });
        expression.addContextFunction("loaded", -1, (c, t, args) -> {
            var pos = target(args, false, 0, 0).position();
            return BooleanValue.of(level().getChunkIfLoaded(pos) != null);
        });

        stateQuery(expression, "air", state -> BooleanValue.of(state.isAir()));
        stateQuery(expression, "liquid", state -> BooleanValue.of(!state.getFluidState().isEmpty()));
        stateQuery(expression, "flammable", state -> BooleanValue.of(state.ignitedByLava()));
        stateQuery(expression, "transparent", state -> BooleanValue.of(!state.isSolid()));
        stateQuery(expression, "ticks_randomly", state -> BooleanValue.of(state.isRandomlyTicking()));
        stateQuery(expression, "blocks_movement", state -> BooleanValue.of(!state.isPathfindable(PathComputationType.LAND)));
        stateQuery(expression, "hardness", state -> NumericValue.of(state.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)));
        stateQuery(expression, "emitted_light", state -> NumericValue.of(state.getLightEmission()));
        stateQuery(expression, "blast_resistance", state -> NumericValue.of(state.getBlock().getExplosionResistance()));

        lightQuery(expression, "block_light", (world, pos) -> NumericValue.of(world.getBrightness(LightLayer.BLOCK, pos)));
        lightQuery(expression, "sky_light", (world, pos) -> NumericValue.of(world.getBrightness(LightLayer.SKY, pos)));
        lightQuery(expression, "light", (world, pos) -> NumericValue.of(Math.max(
            world.getBrightness(LightLayer.SKY, pos), world.getBrightness(LightLayer.BLOCK, pos))));
        lightQuery(expression, "effective_light", (world, pos) -> NumericValue.of(world.getMaxLocalRawBrightness(pos)));
        lightQuery(expression, "see_sky", (world, pos) -> BooleanValue.of(world.canSeeSky(pos)));
        lightQuery(expression, "brightness", (world, pos) -> NumericValue.of(world.getLightLevelDependentMagicValue(pos)));
    }

    private static <T extends Comparable<T>> Value propertyValue(BlockState state, Property<T> property) {
        return StringValue.of(property.getName(state.getValue(property)));
    }

    private static void stateQuery(Expression expression, String name, Function<BlockState, Value> query) {
        expression.addContextFunction(name, -1, (c, t, args) -> query.apply(target(args, false, 0, 0).snapshot().state()));
    }

    private static void lightQuery(Expression expression, String name, BiFunction<ServerLevel, BlockPos, Value> query) {
        expression.addContextFunction(name, -1, (c, t, args) -> {
            BlockPos pos = target(args, false, 0, 0).position();
            requireLoaded(pos);
            return query.apply(level(), pos);
        });
    }

    // Resolve coordinates separately from the read: loaded() and pos_offset() never need block data.
    record Target(@Nullable BlockValue stored, @Nullable BlockPos coords, int next) {
        BlockPos position() {
            if (coords != null) return coords;
            if (stored == null || stored.location() == null) {
                throw new InternalExpressionException("A positioned block is required");
            }
            if (!stored.location().dimension().equals(level().dimension())) {
                throw new InternalExpressionException("Block belongs to another dimension");
            }
            return stored.location().pos();
        }

        BlockValue snapshot() {
            if (stored != null) return stored;
            BlockPos pos = position();
            return new BlockValue(requireLoaded(pos).getBlockState(pos), GlobalPos.of(level().dimension(), pos));
        }
    }

    static LevelChunk requireLoaded(BlockPos pos) {
        if (!level().isInWorldBounds(pos)) throw new InternalExpressionException("Block outside world bounds");
        LevelChunk chunk = level().getChunkIfLoaded(pos);
        if (chunk == null) throw new InternalExpressionException("Chunk is not loaded");
        return chunk;
    }

    static Target target(List<Value> args, boolean acceptState, int minExtra, int maxExtra) {
        if (args.isEmpty()) throw new InternalExpressionException("Expected a block or three coordinates");
        Value first = args.getFirst();
        Target target;
        if (first instanceof BlockValue block) {
            target = new Target(block, null, 1);
        } else if (acceptState && first instanceof StringValue) {
            target = new Target(parseState(first.getString()), null, 1);
        } else {
            boolean packed = first instanceof ListValue;
            List<Value> xyz = packed ? ((ListValue) first).getItems() : args;
            if (xyz.size() < 3 || (packed && xyz.size() != 3)) {
                throw new InternalExpressionException("Expected exactly three coordinates");
            }
            var pos = new BlockPos(integer(xyz.get(0)), integer(xyz.get(1)), integer(xyz.get(2)));
            target = new Target(null, pos, packed ? 1 : 3);
        }
        int extra = args.size() - target.next;
        if (extra < minExtra || extra > maxExtra) throw new InternalExpressionException("Incorrect number of block arguments");
        return target;
    }

    private static int integer(Value value) {
        NumericValue number = NumericValue.asNumber(value);
        long result = number.getLong();
        if (!Double.isFinite(number.getDouble()) || result < Integer.MIN_VALUE || result > Integer.MAX_VALUE) {
            throw new InternalExpressionException("Coordinate or distance out of range");
        }
        return (int) result;
    }

    private static Value coordinates(BlockPos pos) {
        return ListValue.ofNums(pos.getX(), pos.getY(), pos.getZ());
    }

    private static BlockValue parseState(String text) {
        StringReader reader = new StringReader(text);
        try {
            var blocks = level().registryAccess().lookupOrThrow(Registries.BLOCK);
            var result = BlockStateParser.parseForBlock(blocks, reader, false);
            if (!reader.canRead()) return new BlockValue(result.blockState(), null);
        } catch (CommandSyntaxException ignored) {
            // Invalid IDs, properties and trailing input all use the Scarpet unknown_block error.
        }
        throw new ThrowStatement(text, Throwables.UNKNOWN_BLOCK);
    }
}
