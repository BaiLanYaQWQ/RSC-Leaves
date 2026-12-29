// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ARGB;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import org.joml.Vector3fc;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import org.leavesmc.leaves.carpet.script.exception.ThrowStatement;
import org.leavesmc.leaves.carpet.script.exception.Throwables;
import org.leavesmc.leaves.carpet.script.value.*;

import java.util.List;
import java.util.Locale;

import static org.leavesmc.leaves.carpet.script.LeavesScriptHost.level;
import static org.leavesmc.leaves.carpet.script.WorldAccess.requireLoaded;
import static org.leavesmc.leaves.carpet.script.WorldAccess.target;

/** Live, read-only queries. Resolve the level afresh for each command and app invocation. */
final class EnvironmentAccess {
    private EnvironmentAccess() {}

    static void apply(Expression expression) {
        expression.addContextFunction("tick_time", 0, (c, t, args) -> NumericValue.of(level().getServer().getTickCount()));
        expression.addContextFunction("world_time", 0, (c, t, args) -> NumericValue.of(level().getGameTime()));
        expression.addContextFunction("day_time", 0, (c, t, args) -> NumericValue.of(level().getOverworldClockTime()));
        expression.addContextFunction("weather", -1, (c, t, args) -> weather(args));
        expression.addContextFunction("inhabited_time", -1, (c, t, args) ->
            NumericValue.of(requireLoaded(target(args, false, 0, 0).position()).getInhabitedTime()));
        expression.addContextFunction("top", -1, (c, t, args) -> {
            if (args.isEmpty()) throw new InternalExpressionException("'top' requires a heightmap and a position");
            var type = switch (args.getFirst().getString().toLowerCase(Locale.ROOT)) {
                case "motion" -> Heightmap.Types.MOTION_BLOCKING;
                case "terrain" -> Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;
                case "ocean_floor" -> Heightmap.Types.OCEAN_FLOOR;
                case "surface" -> Heightmap.Types.WORLD_SURFACE;
                default -> throw new InternalExpressionException("Unknown heightmap type: " + args.getFirst().getString());
            };
            BlockPos pos = target(args.subList(1, args.size()), false, 0, 0).position();
            return NumericValue.of(requireLoaded(pos).getHeight(type, pos.getX() & 15, pos.getZ() & 15) + 1);
        });
        expression.addContextFunction("biome", -1, (c, t, args) -> biome(args));
        expression.addContextFunction("loaded_status", -1, (c, t, args) -> NumericValue.of(status(args).ordinal()));
        expression.addContextFunction("loaded_ep", -1, (c, t, args) ->
            BooleanValue.of(status(args).isOrAfter(FullChunkStatus.ENTITY_TICKING)));
        expression.addContextFunction("block_list", -1, (c, t, args) -> {
            var blocks = level().registryAccess().lookupOrThrow(Registries.BLOCK);
            if (args.isEmpty()) return ListValue.wrap(blocks.listElements().map(h -> name(h.key().identifier())));
            if (args.size() != 1) throw new InternalExpressionException("'block_list' takes at most one tag");
            var group = blocks.get(blockTag(args.getFirst()));
            return group.isEmpty() ? Value.NULL : ListValue.wrap(group.get().stream().map(h -> name(blocks.getKey(h.value()))));
        });
        expression.addContextFunction("block_tags", -1, (c, t, args) -> {
            var blocks = level().registryAccess().lookupOrThrow(Registries.BLOCK);
            if (args.isEmpty()) return ListValue.wrap(blocks.getTags().map(group -> name(group.key().location())));
            var location = target(args, true, 0, 1);
            var state = location.snapshot().state();
            if (location.next() == args.size()) return ListValue.wrap(state.typeHolder().tags().map(tag -> name(tag.location())));
            var tag = blockTag(args.get(location.next()));
            return blocks.get(tag).isEmpty() ? Value.NULL : BooleanValue.of(state.is(tag));
        });
    }

    private static FullChunkStatus status(List<Value> args) {
        var chunk = level().getChunkIfLoaded(target(args, false, 0, 0).position());
        return chunk == null ? FullChunkStatus.INACCESSIBLE : chunk.getFullStatus();
    }

    private static TagKey<Block> blockTag(Value value) {
        var id = Identifier.tryParse(value.getString());
        if (id == null) throw new InternalExpressionException("Invalid block tag");
        return TagKey.create(Registries.BLOCK, id);
    }

    private static Value weather(List<Value> args) {
        var world = level();
        if (args.isEmpty()) return StringValue.of(world.isThundering() ? "thunder" : world.isRaining() ? "rain" : "clear");
        if (args.size() != 1) throw new InternalExpressionException("'weather' is read-only");
        var data = world.getWeatherData();
        return NumericValue.of(switch (args.getFirst().getString().toLowerCase(Locale.ROOT)) {
            case "clear" -> data.getClearWeatherTime();
            case "rain" -> world.isRaining() ? data.getRainTime() : 0;
            case "thunder" -> world.isThundering() ? data.getThunderTime() : 0;
            default -> throw new InternalExpressionException("Weather must be 'clear', 'rain' or 'thunder'");
        });
    }

    private static Value biome(List<Value> args) {
        var world = level();
        var biomes = world.registryAccess().lookupOrThrow(Registries.BIOME);
        if (args.isEmpty()) return ListValue.wrap(biomes.listElements().map(h -> name(h.key().identifier())));
        Holder<Biome> holder;
        int next;
        if (args.getFirst() instanceof StringValue) {
            if (args.size() > 2) throw new InternalExpressionException("'biome' takes at most one property");
            String key = args.getFirst().getString();
            var id = Identifier.tryParse(key);
            if (id == null) throw new ThrowStatement(key, Throwables.UNKNOWN_BIOME);
            holder = biomes.get(id).orElseThrow(() -> new ThrowStatement(key, Throwables.UNKNOWN_BIOME));
            next = 1;
        } else {
            var location = target(args, false, 0, 1);
            BlockPos pos = location.position();
            requireLoaded(pos);
            // Vanilla zoom can choose a sample in another chunk. Never reach the generator fallback.
            holder = world.getBiomeManager().withDifferentSource((x, y, z) ->
                requireLoaded(new BlockPos(QuartPos.toBlock(x), pos.getY(), QuartPos.toBlock(z))).getNoiseBiome(x, y, z)
            ).getBiome(pos);
            next = location.next();
        }
        Biome biome = holder.value();
        if (args.size() == next) return name(biomes.getKey(biome));
        String property = args.get(next).getString();
        return switch (property) {
            case "tags" -> ListValue.wrap(holder.tags().map(tag -> name(tag.location())));
            case "temperature" -> NumericValue.of(biome.getBaseTemperature());
            case "humidity" -> NumericValue.of(biome.climateSettings.downfall());
            case "precipitation" -> StringValue.of(biome.getPrecipitationAt(new BlockPos(0, world.getSeaLevel(), 0),
                world.getSeaLevel()).name().toLowerCase(Locale.ROOT));
            case "fog_color" -> color(biome, EnvironmentAttributes.FOG_COLOR);
            case "sky_color" -> color(biome, EnvironmentAttributes.SKY_COLOR);
            case "water_fog_color" -> color(biome, EnvironmentAttributes.WATER_FOG_COLOR);
            case "foliage_color" -> NumericValue.of(biome.getSpecialEffects().foliageColorOverride().orElse(4764952) * 256 + 255);
            case "water_color" -> NumericValue.of(biome.getSpecialEffects().waterColor() * 256 + 255);
            case "features" -> {
                var features = world.registryAccess().lookupOrThrow(Registries.FEATURE);
                yield ListValue.wrap(biome.getGenerationSettings().features().stream().map(step -> {
                    ExecutionBudget.step();
                    return ListValue.wrap(step.stream().map(h -> name(features.getKey(h.value().feature().value()))));
                }));
            }
            default -> throw new InternalExpressionException("Unknown biome feature: " + property);
        };
    }

    private static Value color(Biome biome, EnvironmentAttribute<Vector3fc> attribute) {
        var base = level().dimensionType().attributes().applyModifier(attribute, attribute.defaultValue());
        return NumericValue.of(ARGB.colorFromVector3f(biome.getAttributes().applyModifier(attribute, base)));
    }

    private static Value name(Identifier id) {
        ExecutionBudget.step();
        return StringValue.of(id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? id.getPath() : id.toString());
    }
}
