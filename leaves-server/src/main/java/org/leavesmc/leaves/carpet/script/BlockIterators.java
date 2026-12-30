// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.leavesmc.leaves.carpet.script.exception.BreakStatement;
import org.leavesmc.leaves.carpet.script.exception.ContinueStatement;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import org.leavesmc.leaves.carpet.script.value.*;

import java.util.List;
import java.util.NoSuchElementException;

import static org.leavesmc.leaves.carpet.script.LeavesScriptHost.level;
import static org.leavesmc.leaves.carpet.script.WorldAccess.target;

/** Read the next block on demand, without retaining a world, chunk or command source in an app. */
final class BlockIterators {
    private BlockIterators() {}

    static void apply(Expression expression) {
        expression.addContextFunction("neighbours", -1, (c, t, args) -> {
            BlockPos pos = target(args, false, 0, 0).position();
            return ListValue.of(read(pos.above()), read(pos.below()), read(pos.north()),
                read(pos.south()), read(pos.east()), read(pos.west()));
        });
        expression.addContextFunction("rect", -1, (c, t, args) -> rectangle(bounds(args, true)));
        expression.addContextFunction("diamond", -1, (c, t, args) -> diamond(args));
        expression.addLazyFunction("scan", (c, t, args) -> scan(c, t, args, false));
        expression.addLazyFunction("volume", (c, t, args) -> scan(c, t, args, true));
    }

    private static BlockValue read(BlockPos pos) {
        ExecutionBudget.step();
        return new BlockValue(WorldAccess.requireLoaded(pos).getBlockState(pos), GlobalPos.of(level().dimension(), pos));
    }

    private static BlockPos checked(BlockPos pos) {
        if (!level().isInWorldBounds(pos)) throw new InternalExpressionException("Block outside world bounds");
        return pos;
    }

    private record Bounds(BlockPos min, BlockPos max) {
        static Bounds corners(List<Value> args) {
            var first = target(args, false, 1, 3);
            var a = checked(first.position());
            var b = checked(target(args.subList(first.next(), args.size()), false, 0, 0).position());
            return new Bounds(BlockPos.min(a, b), BlockPos.max(a, b));
        }
    }

    private record Extent(BlockPos size, int next) {}

    private static int radius(double n) {
        if (!Double.isFinite(n) || n < 0 || n > 30_000_000) throw new InternalExpressionException("Invalid block radius");
        return (int)n;
    }

    private static int magnitude(Value value) {
        return radius(Math.abs(NumericValue.asNumber(value).getDouble()));
    }

    private static Extent extent(List<Value> args, int start, BlockPos center) {
        var first = args.get(start);
        if (first instanceof BlockValue) {
            BlockPos block = checked(target(List.of(first), false, 0, 0).position());
            // Scarpet treats a block used as a range vector as the centre of that block.
            return new Extent(new BlockPos(radius(Math.abs(block.getX() + 0.5 - center.getX())),
                radius(Math.abs(block.getY() + 0.5 - center.getY())),
                radius(Math.abs(block.getZ() + 0.5 - center.getZ()))), start + 1);
        }
        boolean packed = first instanceof ListValue;
        var values = packed ? ((ListValue)first).getItems() : args.subList(start, args.size());
        if (values.size() < 3 || (packed && values.size() != 3)) {
            throw new InternalExpressionException("Expected three range components");
        }
        return new Extent(new BlockPos(magnitude(values.get(0)), magnitude(values.get(1)), magnitude(values.get(2))),
            start + (packed ? 1 : 3));
    }

    private static Bounds bounds(List<Value> args, boolean allowDefault) {
        var origin = target(args, false, allowDefault ? 0 : 1, 6);
        var center = checked(origin.position());
        if (origin.next() == args.size()) {
            return new Bounds(checked(center.offset(-1, -1, -1)), checked(center.offset(1, 1, 1)));
        }
        var lower = extent(args, origin.next(), center);
        var upper = lower.next == args.size() ? lower : extent(args, lower.next, center);
        if (upper.next != args.size()) throw new InternalExpressionException("Too many range arguments");
        return new Bounds(checked(center.subtract(lower.size)), checked(center.offset(upper.size)));
    }

    private static LazyValue scan(Context c, Context.Type type, List<LazyValue> args, boolean corners) {
        if (args.size() < 3) throw new InternalExpressionException("Expected two positions or ranges and an expression");
        var values = Fluff.AbstractFunction.unpackLazy(args.subList(0, args.size() - 1), c, Context.NONE);
        var region = corners ? Bounds.corners(values) : bounds(values, false);
        var body = args.getLast();
        var oldBlock = c.getVariable("_");
        var oldX = c.getVariable("_x");
        var oldY = c.getVariable("_y");
        var oldZ = c.getVariable("_z");
        int count = 0;
        try {
            // scan and volume iterate Z first. The rect iterator below iterates X first.
            outer:
            for (int y = region.min.getY(); y <= region.max.getY(); y++) {
                for (int x = region.min.getX(); x <= region.max.getX(); x++) {
                    for (int z = region.min.getZ(); z <= region.max.getZ(); z++) {
                        var block = read(new BlockPos(x, y, z));
                        c.setVariable("_", LazyValue.ofConstant(block.bindTo("_")));
                        c.setVariable("_x", LazyValue.ofConstant(new NumericValue(x).bindTo("_x")));
                        c.setVariable("_y", LazyValue.ofConstant(new NumericValue(y).bindTo("_y")));
                        c.setVariable("_z", LazyValue.ofConstant(new NumericValue(z).bindTo("_z")));
                        Value result;
                        try {
                            result = body.evalValue(c, type);
                        } catch (ContinueStatement skip) {
                            result = skip.retval;
                        } catch (BreakStatement stop) {
                            break outer;
                        }
                        if (type != Context.VOID && result != null && result.getBoolean()) count++;
                    }
                }
            }
        } finally {
            c.setVariable("_", oldBlock);
            c.setVariable("_x", oldX);
            c.setVariable("_y", oldY);
            c.setVariable("_z", oldZ);
        }
        return LazyValue.ofConstant(new NumericValue(count));
    }

    private abstract static class Region extends LazyListValue {
        private final ResourceKey<Level> dimension = level().dimension();

        final Value at(int x, int y, int z) {
            if (!dimension.equals(level().dimension())) throw new InternalExpressionException("Region belongs to another dimension");
            return read(new BlockPos(x, y, z));
        }
    }

    private static Value rectangle(Bounds region) {
        var min = region.min;
        var max = region.max;
        return new Region() {
            int x = min.getX(), y = min.getY(), z = min.getZ();

            @Override public boolean hasNext() { return y <= max.getY(); }
            @Override public void reset() { x = min.getX(); y = min.getY(); z = min.getZ(); }
            @Override public Value next() {
                if (!hasNext()) throw new NoSuchElementException();
                Value block = at(x, y, z);
                if (++x > max.getX()) {
                    x = min.getX();
                    if (++z > max.getZ()) {
                        z = min.getZ();
                        y++;
                    }
                }
                return block;
            }
            @Override public String getString() {
                return "rect[(" + min.getX() + "," + min.getY() + "," + min.getZ() + "),..,("
                    + max.getX() + "," + max.getY() + "," + max.getZ() + ")]";
            }
        };
    }

    private static Value diamond(List<Value> args) {
        var origin = target(args, false, 0, 2);
        var center = checked(origin.position());
        if (args.size() == origin.next()) {
            return ListValue.of(read(center.below()), read(center), read(center.west()), read(center.north()),
                read(center.east()), read(center.south()), read(center.above()));
        }
        int width = radius(NumericValue.asNumber(args.get(origin.next())).getDouble());
        int height = args.size() == origin.next() + 1 ? 0 : radius(NumericValue.asNumber(args.getLast()).getDouble());
        checked(center.offset(-width, -height, -width));
        checked(center.offset(width, height, width));
        return new Region() {
            int dy = -height, ring, index;

            @Override public boolean hasNext() { return dy <= height; }
            @Override public void reset() { dy = -height; ring = index = 0; }
            @Override public Value next() {
                if (!hasNext()) throw new NoSuchElementException();
                int dx = ring - Math.abs(index - 2 * ring);
                int dz = Math.abs(Math.abs(index - ring) - 2 * ring) - ring;
                Value block = at(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                if (++index >= ring * 4) {
                    index = 0;
                    int limit = height == 0 ? width : width - (int)Math.abs((long)width * dy / height);
                    if (++ring > limit) {
                        ring = 0;
                        dy++;
                    }
                }
                return block;
            }
            @Override public String getString() {
                return "diamond[(" + center.getX() + "," + center.getY() + "," + center.getZ() + ")," + width + "," + height + "]";
            }
        };
    }
}
