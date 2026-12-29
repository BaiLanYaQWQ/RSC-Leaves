package org.leavesmc.leaves.carpet.script;

import java.util.function.Supplier;
import java.util.stream.Stream;

/** Cooperative limits for trusted, synchronous operator expressions, not a sandbox for untrusted code. */
public final class ExecutionBudget {
    private static final ScopedValue<ExecutionBudget> CURRENT = ScopedValue.newInstance();
    private int remaining = 100_000;
    private final long start = System.nanoTime();

    public static final class Limit extends RuntimeException {
        private Limit() { super("Scarpet execution limit exceeded"); }
    }

    public static <T> T evaluate(Supplier<T> task) {
        return ScopedValue.where(CURRENT, new ExecutionBudget()).call(task::get);
    }

    public static void step() {
        if (!CURRENT.isBound()) return;
        var budget = CURRENT.get();
        if (--budget.remaining < 0 || ((budget.remaining & 255) == 0 && System.nanoTime() - budget.start > 100_000_000L)) {
            throw new Limit();
        }
    }

    public static String join(Stream<String> parts, String delimiter) {
        StringBuilder out = new StringBuilder();
        var iterator = parts.iterator();
        boolean first = true;
        while (iterator.hasNext()) {
            step();
            String part = iterator.next();
            size((long) out.length() + part.length() + (first ? 0 : delimiter.length()));
            if (!first) out.append(delimiter);
            out.append(part);
            first = false;
        }
        return out.toString();
    }

    public static void size(long size) {
        if (size > 65_536L) throw new Limit();
    }
}
