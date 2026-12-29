package org.leavesmc.leaves.carpet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.Map;

/** Each world owns the proofs for its queue. A completed action authorizes exactly its original piston event. */
public final class CarpetOrgHiddenBedrockSignals {
    private static final ThreadLocal<Execution> EXECUTING = new ThreadLocal<>();
    private final Map<BlockPos, CarpetOrgHiddenBedrockEventProof<BlockEventData>> proofs = new HashMap<>();

    private record Execution(ServerLevel level, BlockEventData event) {}

    final class Ticket implements AutoCloseable {
        private final BlockPos position;
        private final CarpetOrgHiddenBedrockEventProof<BlockEventData>.Ticket delegate;

        Ticket(BlockPos position, CarpetOrgHiddenBedrockEventProof<BlockEventData>.Ticket delegate) {
            this.position = position;
            this.delegate = delegate;
        }

        void replaced() {
            delegate.replaced();
        }

        @Override public void close() {
            delegate.close();
            prune(position);
        }
    }

    static Ticket arm(ServerLevel level, BlockPos position) {
        if (!level.getServer().isSameThread() || !CarpetOrgFinder.hidden()) throw new IllegalStateException("Invalid bedrock action");
        var owner = level.carpetBedrockSignals;
        var key = position.immutable();
        var proof = owner.proofs.computeIfAbsent(key, ignored -> new CarpetOrgHiddenBedrockEventProof<>());
        return owner.new Ticket(key, proof.arm());
    }

    private static boolean matching(BlockEventData event) {
        return event.block() == Blocks.PISTON && (event.paramA() == 1 || event.paramA() == 2)
            && Direction.from3DDataValue(event.paramB() & 7) == Direction.UP;
    }

    public void queued(BlockEventData event) {
        if (!matching(event) || !CarpetOrgFinder.hidden()) return;
        proofs.computeIfAbsent(event.pos().immutable(), ignored -> new CarpetOrgHiddenBedrockEventProof<>()).queued(event);
    }

    public boolean defer(BlockEventData event) {
        if (proofs.isEmpty() || !matching(event)) return false;
        var proof = proofs.get(event.pos());
        return proof != null && proof.defer(event);
    }

    public void consumed(BlockEventData event) {
        if (proofs.isEmpty() || !matching(event)) return;
        var proof = proofs.get(event.pos());
        if (proof != null) {
            proof.consumed(event);
            prune(event.pos());
        }
    }

    private void prune(BlockPos pos) {
        var proof = proofs.get(pos);
        if (proof != null && proof.empty()) proofs.remove(pos);
    }

    public Scope executing(ServerLevel level, BlockEventData event) {
        var previous = EXECUTING.get();
        var proof = proofs.isEmpty() || !matching(event) ? null : proofs.get(event.pos());
        if (proof != null && proof.ready(event)) EXECUTING.set(new Execution(level, event));
        else if (previous != null) EXECUTING.remove();
        else return null;
        return new Scope(previous);
    }

    public static final class Scope implements AutoCloseable {
        private final Execution previous;

        private Scope(Execution previous) {
            this.previous = previous;
        }

        @Override public void close() {
            if (previous == null) EXECUTING.remove();
            else EXECUTING.set(previous);
        }
    }

    public static boolean allows(Level level, BlockPos position, int type, int data, Direction actual) {
        if (actual != Direction.DOWN) return false;
        var scope = EXECUTING.get();
        if (scope == null || scope.level != level || !scope.event.pos().equals(position)
                || scope.event.paramA() != type || scope.event.paramB() != data
                || !level.getBlockState(position.below()).is(Blocks.BEDROCK)) return false;
        EXECUTING.remove();
        return true;
    }
}
