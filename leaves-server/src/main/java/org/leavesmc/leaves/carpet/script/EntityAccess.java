// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import org.leavesmc.leaves.carpet.script.value.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import static org.leavesmc.leaves.carpet.script.LeavesScriptHost.level;
import static org.leavesmc.leaves.carpet.script.LeavesScriptHost.source;

final class EntityAccess {
    private static final int MAX_RANGE = 128;
    private static final int MAX_RESULTS = 1024;

    private EntityAccess() {}

    static void apply(Expression expression) {
        expression.addContextFunction("player", -1, (c, t, args) -> player(args));
        expression.addContextFunction("entity_id", 1, (c, t, args) -> byId(args.getFirst()));
        expression.addContextFunction("entity_area", -1, (c, t, args) -> area(args));
        expression.addContextFunction("query", -1, (c, t, args) -> {
            if (args.size() < 2 || !(args.getFirst() instanceof EntityValue entity)) {
                throw new InternalExpressionException("'query' requires an entity and a feature");
            }
            return entity.query(args.subList(1, args.size()));
        });
    }

    private static Value player(List<Value> args) {
        if (args.isEmpty()) {
            if (source().getEntity() instanceof ServerPlayer caller) return EntityValue.of(caller);
            Vec3 pos = source().getPosition();
            return EntityValue.of(level().players().stream().filter(p -> {
                ExecutionBudget.step();
                return p.isAlive();
            })
                .min(Comparator.comparingDouble(p -> p.distanceToSqr(pos))).orElse(null));
        }
        if (args.size() != 1) throw new InternalExpressionException("'player' takes at most one argument");
        var online = source().getServer().getPlayerList();
        String name = args.getFirst().getString();
        return switch (name) {
            case "all" -> players(online.getPlayers(), p -> true);
            case "*" -> players(level().players(), p -> true);
            case "survival" -> players(level().players(), p -> p.gameMode.isSurvival());
            case "creative" -> players(level().players(), ServerPlayer::isCreative);
            case "spectating" -> players(level().players(), ServerPlayer::isSpectator);
            case "!spectating" -> players(level().players(), p -> !p.isSpectator());
            default -> EntityValue.of(online.getPlayerByName(name));
        };
    }

    private static Value players(List<ServerPlayer> online, Predicate<ServerPlayer> filter) {
        var result = new ArrayList<Value>();
        for (var player : online) {
            ExecutionBudget.step();
            if (filter.test(player)) result.add(EntityValue.of(player));
        }
        return ListValue.wrap(result);
    }

    private static Value byId(Value key) {
        if (key.isNull()) return Value.NULL;
        if (key instanceof NumericValue number) {
            long id = number.getLong();
            if (id < Integer.MIN_VALUE || id > Integer.MAX_VALUE) return Value.NULL;
            return EntityValue.of(level().getEntity((int) id));
        }
        try {
            return EntityValue.of(level().getEntity(UUID.fromString(key.getString())));
        } catch (IllegalArgumentException ex) {
            throw new InternalExpressionException("Expected an entity ID or UUID");
        }
    }

    private static Value area(List<Value> args) {
        if (args.size() < 3) throw new InternalExpressionException("'entity_area' requires a type, center and range");
        Predicate<Entity> filter = descriptor(args.getFirst().getString());
        var it = args.listIterator(1);
        AABB center;
        if (args.get(1) instanceof EntityValue handle) {
            it.next();
            Entity entity = handle.resolve();
            if (entity == null || entity.level() != level()) throw new InternalExpressionException("Invalid entity center");
            center = entity.getBoundingBox();
        } else if (args.get(1) instanceof BlockValue block) {
            it.next();
            if (block.location() == null || !block.location().dimension().equals(level().dimension())) {
                throw new InternalExpressionException("Expected a positioned block in this dimension");
            }
            Vec3 point = Vec3.atCenterOf(block.location().pos());
            center = new AABB(point, point);
        } else {
            Vec3 point = vector(it);
            center = new AABB(point, point);
        }
        Vec3 range = vector(it);
        if (it.hasNext() || range.x < 0 || range.y < 0 || range.z < 0
            || range.x > MAX_RANGE || range.y > MAX_RANGE || range.z > MAX_RANGE) {
            throw new InternalExpressionException("Expected three ranges from 0 to " + MAX_RANGE);
        }
        AABB box = center.inflate(range.x, range.y, range.z);
        if (!(box.getXsize() <= 2 * MAX_RANGE + 32 && box.getYsize() <= 2 * MAX_RANGE + 32 && box.getZsize() <= 2 * MAX_RANGE + 32)) {
            throw new InternalExpressionException("Entity search area too large");
        }
        // The level's spatial index only visits loaded entities. Charge candidates, including rejected ones.
        List<Entity> matches = new ArrayList<>();
        level().getEntities(EntityTypeTest.forClass(Entity.class), box, e -> {
            ExecutionBudget.step();
            return filter.test(e);
        }, matches, MAX_RESULTS + 1);
        if (matches.size() > MAX_RESULTS) throw new InternalExpressionException("Too many entities in search area");
        return ListValue.wrap(matches.stream().map(EntityValue::of));
    }

    private static Vec3 vector(Iterator<Value> it) {
        if (!it.hasNext()) throw new InternalExpressionException("Expected a vector");
        Value first = it.next();
        if (first instanceof ListValue list) {
            var xyz = list.getItems();
            if (xyz.size() != 3) throw new InternalExpressionException("Expected a three-element vector");
            return new Vec3(coordinate(xyz.get(0)), coordinate(xyz.get(1)), coordinate(xyz.get(2)));
        }
        double x = coordinate(first);
        if (!it.hasNext()) throw new InternalExpressionException("Missing Y coordinate");
        double y = coordinate(it.next());
        if (!it.hasNext()) throw new InternalExpressionException("Missing Z coordinate");
        return new Vec3(x, y, coordinate(it.next()));
    }

    private static double coordinate(Value value) {
        double n = NumericValue.asNumber(value).getDouble();
        if (!Double.isFinite(n) || Math.abs(n) > 30_000_000) throw new InternalExpressionException("Invalid coordinate");
        return n;
    }

    private static Predicate<Entity> descriptor(String name) {
        if (name.equals("*")) return e -> true;
        boolean negate = name.startsWith("!");
        String type = negate ? name.substring(1) : name;
        if (type.equals("valid")) return e -> e.isAlive() != negate;
        Predicate<Entity> test = switch (type) {
            case "living" -> LivingEntity.class::isInstance;
            case "projectile" -> Projectile.class::isInstance;
            case "minecarts" -> AbstractMinecart.class::isInstance;
            default -> {
                for (var category : MobCategory.values()) {
                    if (category.getName().equals(type)) yield e -> e.getType().getCategory() == category;
                }
                var id = Identifier.tryParse(type);
                if (id == null) throw new InternalExpressionException("Invalid entity type: " + type);
                var target = BuiltInRegistries.ENTITY_TYPE.getOptional(id);
                if (target.isPresent()) yield e -> e.getType() == target.get();
                var tag = TagKey.create(Registries.ENTITY_TYPE, id);
                if (BuiltInRegistries.ENTITY_TYPE.get(tag).isEmpty()) {
                    throw new InternalExpressionException("Unknown entity type or tag: " + type);
                }
                yield e -> e.getType().builtInRegistryHolder().is(tag);
            }
        };
        return e -> e.isAlive() && test.test(e) != negate;
    }
}
