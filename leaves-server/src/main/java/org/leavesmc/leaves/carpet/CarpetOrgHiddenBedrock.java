// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1 BedrockAction.
package org.leavesmc.leaves.carpet;

import com.google.gson.JsonObject;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.concurrent.CompletableFuture;

final class CarpetOrgHiddenBedrock extends CarpetOrgHiddenEngine {
    enum Step {CONTINUE, COMPLETION, TICK_COMPLETION, FAIL}

    enum State {PLACE_THE_PISTON_FACING_UP, PLACE_AND_ACTIVATE_THE_LEVER, PISTON_BREAK_BEDROCK, CLEAN_PISTON, COMPLETE}

    enum Phase {EAT, WORK, COLLECT}

    static final class Context {
        final BlockPos bedrock;
        BlockPos lever;
        State state = State.PLACE_THE_PISTON_FACING_UP;

        Context(BlockPos bedrock) {
            this.bedrock = bedrock.immutable();
        }

        void next() {
            state = State.values()[state.ordinal() + 1];
        }

        void fail() {
            state = State.COMPLETE;
        }

        public boolean equals(Object other) {
            return other instanceof Context context && bedrock.equals(context.bedrock);
        }

        public int hashCode() {
            return bedrock.hashCode();
        }
    }

    private static final List<Direction> HORIZONTAL = Arrays.stream(Direction.values()).filter(direction -> direction.getAxis().isHorizontal()).toList();
    final CarpetOrgHiddenBedrockSelection selection;
    final boolean ai;
    int recycleTimer;
    private final LinkedHashSet<Context> contexts = new LinkedHashSet<>();
    private final Set<BlockPos> lava = new HashSet<>();
    private final Map<Long, BitSet> columns = new HashMap<>();
    private BlockPos waiting;
    private CompletableFuture<org.bukkit.Chunk> loading;
    private final Map<BlockPos, Integer> invalid = new HashMap<>();
    private Iterator<BlockPos> scanning;
    private final CarpetOrgHiddenPathfinder path;
    private final Vec3 initial;
    private Context current;
    private Phase phase = Phase.WORK, previous = Phase.WORK;
    private BlockPos target;
    private boolean movingNearby, hasAction, collected;
    private long nonAction;
    private final List<Drop> drops = new ArrayList<>();
    private Drop recent;
    private final CarpetOrgHiddenMaterialStorage storage;

    private record Column(BlockPos horizontal, List<BlockPos> blocks) {
    }

    record Drop(ItemEntity entity, Vec3 position, BlockPos block) {
    }

    CarpetOrgHiddenBedrock(ServerPlayer player, CarpetOrgHiddenBedrockSelection selection, boolean ai, boolean recycle) {
        super(player);
        this.selection = selection;
        this.ai = ai;
        recycleTimer = recycle ? 2400 : -1;
        scanning = selection.columns();
        initial = player.position();
        storage = new CarpetOrgHiddenMaterialStorage(inventory);
        path = new CarpetOrgHiddenPathfinder(() -> player, () -> Optional.ofNullable(phase == Phase.WORK ? target : phase == Phase.COLLECT && recent != null ? recent.block : null));
    }

    String name() {
        return "bedrock";
    }

    List<Component> info() {
        String key = "carpet-org-addition.command.playerAction.bedrock.info";
        var lines = new ArrayList<Component>();
        lines.add(CarpetOrgHiddenEngine.localized(key, "%s is breaking the bedrock", player.getDisplayName()));
        JsonObject data = selection.write(ai, recycleTimer != -1);
        if (data.get("region_type").getAsString().equals("cuboid"))
            lines.add(CarpetOrgHiddenEngine.localized(key + ".cuboid.range", "Range: from %s to %s",
                    CarpetOrgHiddenEngine.coordinates(selection.from()), CarpetOrgHiddenEngine.coordinates(selection.to())));
        else {
            var center = data.getAsJsonArray("center");
            BlockPos block = new BlockPos(center.get(0).getAsInt(), center.get(1).getAsInt(), center.get(2).getAsInt());
            lines.add(CarpetOrgHiddenEngine.localized(key + ".cylinder.center", "Center: %s", CarpetOrgHiddenEngine.coordinates(block)));
            lines.add(CarpetOrgHiddenEngine.localized(key + ".cylinder.radius", "Radius: %s blocks", data.get("radius").getAsInt()));
            lines.add(CarpetOrgHiddenEngine.localized(key + ".cylinder.height", "Height: %s blocks", data.get("height").getAsInt()));
        }
        if (ai) lines.add(CarpetOrgHiddenEngine.localized(key + ".ai.enable", "AI enabled"));
        return List.copyOf(lines);
    }

    JsonObject data() {
        return selection.write(ai, recycleTimer != -1);
    }

    AABB footprint() {
        double range = ai ? Math.max(50, player.entityInteractionRange() + 2) : Math.min(player.blockInteractionRange(), 10) + 3;
        return new AABB(player.blockPosition()).inflate(range);
    }

    void stop() {
        path.onStop();
    }

    CompletableFuture<Void> tick() {
        excavator.tick();
        if (!ai) return work();
        if (scanning != null) return scan();
        if (target != null && !movingNearby) {
            BlockPos requested = target;
            return column(requested).thenCompose(result -> ownerFuture(() -> {
                if (!result.blocks.contains(requested)) target = null;
                return aiTick();
            }));
        }
        return aiTick();
    }

    private CompletableFuture<Void> aiTick() {
        path.tick();

        if (falling(3, player.blockPosition())) {
            path.pause(3);

        }
        return refreshDrops().thenCompose(ignored -> ownerFuture(() -> {
            if (shouldEat()) {
                if (phase != Phase.EAT) previous = phase;
                setPhase(Phase.EAT);
            } else if (recycleTimer > 0 && --recycleTimer == 0) setPhase(Phase.COLLECT);
            if (recycleTimer < -1) throw new IllegalStateException("Invalid material recycling time " + recycleTimer);
            CompletableFuture<Boolean> danger = phase == Phase.EAT ? CompletableFuture.completedFuture(false) : deflect();
            return danger.thenCompose(deflected -> ownerFuture(() -> {
                if (deflected) return done();
                return (phase == Phase.EAT ? CompletableFuture.completedFuture(false) : extinguish()).thenCompose(extinguished -> ownerFuture(() -> {
                    if (extinguished) return done();
                    return switch (phase) {
                        case WORK -> cycle();
                        case EAT -> eat();
                        case COLLECT -> recycle();
                    };
                }));
            }));
        }));
    }

    private CompletableFuture<Void> scan() {
        // One outstanding chunk request per actor. Consume the result only in a later server tick.
        // Store occupied X/Z columns in 256-bit masks instead of millions of BlockPos instances.
        for (int count = 0; count < 512 && (waiting != null || scanning.hasNext()); ++count) {
            var horizontal = waiting == null ? scanning.next() : waiting;
            if (loading != null) {
                if (!loading.isDone()) return done();
                if (loading.isCancelled() || loading.isCompletedExceptionally()) throw new IllegalStateException("Cannot load bedrock scan chunk");
                loading = null;
            }
            if (!world.getWorldBorder().isWithinBounds(horizontal)) {
                waiting = null;
                continue;
            }
            if (world.getChunkIfLoaded(horizontal) == null) {
                waiting = horizontal;
                loading = world.getWorld().getChunkAtAsync(horizontal.getX() >> 4, horizontal.getZ() >> 4, true);
                return done();
            }
            waiting = null;
            var cell = new BlockPos.MutableBlockPos();
            for (int y = Math.max(selection.from().getY(), world.getMinY()); y <= Math.min(selection.to().getY(), world.getMaxY()); ++y) {
                if (!world.getBlockState(cell.set(horizontal.getX(), y, horizontal.getZ())).is(Blocks.BEDROCK)) continue;
                columns.computeIfAbsent(chunk(horizontal), ignored -> new BitSet(256)).set(index(horizontal));
                break;
            }
        }
        if (waiting == null && !scanning.hasNext()) scanning = null;
        return done();
    }

    private static int index(BlockPos pos) {
        return (pos.getZ() & 15) << 4 | pos.getX() & 15;
    }

    private List<BlockPos> positions(long chunk, BitSet occupied) {
        var result = new ArrayList<BlockPos>(occupied.cardinality());
        int x = ChunkPos.getX(chunk) << 4, z = ChunkPos.getZ(chunk) << 4;
        for (int i = occupied.nextSetBit(0); i >= 0; i = occupied.nextSetBit(i + 1)) {
            result.add(new BlockPos(x + (i & 15), selection.from().getY(), z + (i >> 4)));
        }
        return result;
    }

    private CompletableFuture<Column> column(BlockPos horizontal) {
        var found = new ArrayList<BlockPos>();
        for (int y = Math.max(selection.from().getY(), world.getMinY()); y <= Math.min(selection.to().getY(), world.getMaxY()); y++) {
            BlockPos block = new BlockPos(horizontal.getX(), y, horizontal.getZ());
            if (world.getBlockState(block).is(Blocks.BEDROCK)) found.add(block);
        }
        return CompletableFuture.completedFuture(new Column(horizontal, List.copyOf(found)));
    }

    private CompletableFuture<Void> cycle() {
        nonAction = hasAction ? 0 : nonAction + 1;
        if (nonAction > 0 && nonAction % 1200 == 0) {
            long minute = nonAction / 1200;
            if (minute <= 2) {
                var location = new org.bukkit.Location(world.getWorld(), initial.x, initial.y, initial.z, player.getYRot(), player.getXRot());
                if (player.getBukkitEntity().teleport(location, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN)) {
                    world.broadcastEntityEvent(player, EntityEvent.TELEPORT);
                }
                return done();
            }
            announce(Component.empty(), false);
            announce(CarpetOrgHiddenEngine.localized("carpet-org-addition.command.playerAction.bedrock.no_action.first", "%s has had no bedrock-breaking actions for %s minutes", player.getDisplayName(), minute)
                    .withStyle(net.minecraft.ChatFormatting.GRAY, net.minecraft.ChatFormatting.ITALIC), false);
            if (minute == 5) {
                world.getServer().getBotList().removeBot(player,
                    org.leavesmc.leaves.event.bot.BotRemoveEvent.RemoveReason.COMMAND, null, true, false);
                player.carpetActions.stop();
                return done();
            }
            announce(CarpetOrgHiddenEngine.localized("carpet-org-addition.command.playerAction.bedrock.no_action.second", "Wait %s more minutes. If the player does not resume breaking bedrock, they will be kicked automatically", 5 - minute)
                    .withStyle(net.minecraft.ChatFormatting.GRAY, net.minecraft.ChatFormatting.ITALIC), true);
        }
        return work();
    }

    private void announce(Component text, boolean sound) {
        var server = world.getServer();
        Component immutable = text.copy();
        for (ServerPlayer recipient : List.copyOf(server.getPlayerList().getPlayers())) {
            if (recipient.isRemoved()) continue;
            recipient.sendSystemMessage(immutable);
            if (sound) recipient.level().playSound(null, recipient.getX(), recipient.getY(), recipient.getZ(),
                SoundEvents.ANVIL_PLACE, SoundSource.PLAYERS, 1, 1);
        }
    }

    private void look(Direction direction) {
        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
            player.getEyePosition().add(Vec3.atLowerCornerOf(direction.getUnitVec3i())));
    }

    private CompletableFuture<Void> work() {
        hasAction = false;
        if (collected) {
            collected = false;
            target = null;
        }
        return drain(new ArrayList<>(lava).iterator()).thenCompose(ignored -> ownerFuture(() -> {
            invalid.replaceAll((block, count) -> count - 1);
            invalid.values().removeIf(count -> count <= 0);
            if (current != null && contexts.contains(current) && interact(current.bedrock)) {
                if (!movingNearby) {
                    movingNearby = true;
                    target = current.bedrock;
                }
                return process(current, 0).thenCompose(stop -> ownerFuture(() -> stop ? done() : remainingWork()));
            }
            current = null;
            return remainingWork();
        }));
    }

    private CompletableFuture<Void> remainingWork() {
        contexts.removeIf(context -> {
            if (context.state == State.COMPLETE) return true;
            if (world.getBlockState(context.bedrock).is(Blocks.BEDROCK)) return !interact(context.bedrock);
            return context.state != State.CLEAN_PISTON;
        });
        AABB box = new AABB(player.blockPosition()).inflate(Math.min(player.blockInteractionRange(), 10));
        var cells = new CarpetOrgHiddenPlant.Positions((int) box.minX, (int) box.minY, (int) box.minZ, (int) box.maxX, (int) box.maxY, (int) box.maxZ);
        cells.forEachRemaining(block -> {
            if (interact(block) && selection.contains(block)) {
                var state = world.getBlockState(block);
                if (state.is(Blocks.BEDROCK)) contexts.add(new Context(block));
                else if (state.is(Blocks.LAVA)) lava.add(block);
            }
        });
        return contexts(new ArrayList<>(contexts).iterator());
    }

    private CompletableFuture<Void> contexts(Iterator<Context> iterator) {
        while (iterator.hasNext() && !cancelled) {
            Context context = iterator.next();
            if (context == current) continue;
            var operation = process(context, 0);
            if (operation.isDone() && !operation.isCompletedExceptionally()) {
                if (operation.getNow(false)) return done();
                continue;
            }
            return operation.thenCompose(stop -> ownerFuture(() -> stop ? done() : contexts(iterator)));
        }
        return ai ? chooseTarget() : done();
    }

    private CompletableFuture<Boolean> process(Context context, int depth) {
        if (cancelled) return CompletableFuture.completedFuture(true);
        if (depth >= 10) throw new IllegalStateException("Bedrock context exceeded the source ten-step loop bound");
        return execute(context).thenCompose(step -> ownerFuture(() -> {
            if (step == Step.COMPLETION) return CompletableFuture.completedFuture(false);
            if (step == Step.TICK_COMPLETION) {
                current = context;
                return CompletableFuture.completedFuture(true);
            }
            return process(context, depth + 1);
        }));
    }

    private CompletableFuture<Step> execute(Context context) {
        return switch (context.state) {
            case PLACE_THE_PISTON_FACING_UP -> {
                if (!material()) {
                    setPhase(Phase.COLLECT);
                    yield step(Step.TICK_COMPLETION);
                }
                yield placeUp(context.bedrock).thenCompose(value -> owner(() -> {
                    if (value == Step.CONTINUE) context.next();
                    return value;
                }));
            }
            case PLACE_AND_ACTIVATE_THE_LEVER -> lever(context, 0, null).thenCompose(value -> owner(() -> {
                if (value == Step.CONTINUE) {
                    context.next();
                    return Step.COMPLETION;
                }
                return value;
            }));
            case PISTON_BREAK_BEDROCK -> breakBedrock(context).thenCompose(value -> owner(() -> {
                if (value == Step.COMPLETION) context.next();
                else if (value == Step.FAIL) {
                    context.fail();
                    return Step.COMPLETION;
                }
                return value;
            }));
            case CLEAN_PISTON -> clean(context.bedrock.above()).thenCompose(cleaned -> owner(() -> {
                if (cleaned) {
                    context.next();
                    return Step.CONTINUE;
                }
                return Step.TICK_COMPLETION;
            }));
            case COMPLETE -> step(Step.COMPLETION);
        };
    }

    private boolean material() {
        int pistons = 0, levers = 0;
        for (int slot = 0; slot < inventory.size(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.is(Items.PISTON)) pistons += stack.getCount();
            else if (stack.is(Items.LEVER)) levers += stack.getCount();
            if (pistons >= 2 && levers >= 1) return true;
        }
        if (GeneralCompatConfig.fakePlayerShulkerBoxItemHandling) for (int slot = 0; slot < inventory.size(); slot++) {
            ItemStack box = inventory.getItem(slot);
            if (!CarpetOrgGameplay.isShulkerBox(box) || box.getCount() != 1) continue;
            for (ItemStack stack : box.getOrDefault(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.EMPTY).itemCopies().toList()) {
                if (stack.is(Items.PISTON)) pistons += stack.getCount();
                else if (stack.is(Items.LEVER)) levers += stack.getCount();
                if (pistons >= 2 && levers >= 1) return true;
            }
        }
        return false;
    }

    private CompletableFuture<Step> placeUp(BlockPos bedrock) {
        if (torch() && falling(0, bedrock)) return step(Step.COMPLETION);
        BlockPos above = bedrock.above();
        var state = world.getBlockState(above);
        boolean piston = false;
        if (replaceable(state)) {
        } else if (state.is(Blocks.PISTON) && state.getValue(PistonBaseBlock.FACING) == Direction.UP) piston = true;
        else return canMine(state, above) ? breakObstruction(above) : step(Step.COMPLETION);
        above = bedrock.above(2);
        state = world.getBlockState(above);
        if (piston && state.is(Blocks.PISTON_HEAD) && state.getValue(PistonHeadBlock.FACING) == Direction.UP)
            return step(Step.CONTINUE);
        if (state.isAir() || state.getPistonPushReaction() == PushReaction.POPPED) {
            if (piston) return step(Step.CONTINUE);
            return piston(bedrock, Direction.UP).thenApply(result -> result.consumesAction() ? Step.CONTINUE : Step.COMPLETION);
        }
        return canMine(state, above) ? breakObstruction(above) : step(Step.COMPLETION);
    }

    private boolean canMine(BlockState state, BlockPos block) {
        if (state.isAir()) return true;
        boolean piston = state.is(Blocks.PISTON);
        if (piston && (state.getValue(PistonBaseBlock.FACING).getAxis() != Direction.Axis.Y || !world.getBlockState(block.below()).is(Blocks.BEDROCK)
                || state.getValue(PistonBaseBlock.FACING) == Direction.DOWN)) return true;
        if (state.is(Blocks.LEVER)) return state.getValue(LeverBlock.FACE) != AttachFace.WALL;
        if (piston || state.is(Blocks.PISTON_HEAD)) return false;
        return state.getDestroySpeed(world, block) != -1 && excavator.canBreak(block);
    }

    private CompletableFuture<Step> lever(Context context, int index, Direction candidate) {
        while (index < HORIZONTAL.size()) {
            Direction face = HORIZONTAL.get(index++);
            BlockPos offset = context.bedrock.relative(face);
            var state = world.getBlockState(offset);
            if (replaceable(state)) {
                candidate = face;
                continue;
            }
            if (state.is(Blocks.LEVER)) {
                if (state.getValue(LeverBlock.FACE) != AttachFace.WALL) return breakObstruction(offset);
                BlockPos support = offset.relative(state.getValue(LeverBlock.FACING), -1);
                if (context.bedrock.equals(support)) {
                    if (context.lever != null) return breakObstruction(offset);
                    context.lever = offset;
                    if (!state.getValue(LeverBlock.POWERED)) {
                        int next = index;
                        Direction nextCandidate = candidate;
                        return clickLever(offset).thenCompose(ignored -> ownerFuture(() -> lever(context, next, nextCandidate)));
                    }
                } else if (!world.getBlockState(support).is(Blocks.BEDROCK) || !selection.contains(support))
                    return breakObstruction(offset);
            } else if (selection.contains(offset) && interact(offset) && canMine(state, offset))
                return breakObstruction(offset);
        }
        if (context.lever != null) return step(Step.CONTINUE);
        if (candidate == null) return step(Step.COMPLETION);
        BlockPos offset = context.bedrock.relative(candidate);
        var below = world.getBlockState(offset.below());
        if (below.is(Blocks.MOVING_PISTON) || below.is(Blocks.PISTON) && below.getValue(PistonBaseBlock.FACING) == Direction.UP)
            return step(Step.COMPLETION);
        inventory.replenish(InteractionHand.OFF_HAND, stack -> stack.is(Items.LEVER));
        look(candidate.getOpposite());
        var hit = new BlockHitResult(Vec3.atCenterOf(context.bedrock), candidate, context.bedrock, false);
        return click(InteractionHand.OFF_HAND, hit).thenCompose(result -> ownerFuture(() -> clickLever(offset)))
                .thenCompose(ignored -> owner(() -> {
                    context.lever = offset;
                    return Step.CONTINUE;
                }));
    }

    static boolean replaceable(BlockState state) {
        return state.isAir() || state.is(BlockTags.REPLACEABLE) && (!state.is(Blocks.SNOW) || state.getValue(SnowLayerBlock.LAYERS) == 1);
    }

    private CompletableFuture<Step> breakBedrock(Context context) {
        BlockPos up = context.bedrock.above();
        var state = world.getBlockState(up);
        if (!state.is(Blocks.PISTON) || !state.getValue(PistonBaseBlock.EXTENDED)) return step(Step.FAIL);
        inventory.switchToAppropriateTool(world, up);
        if (excavator.remaining(up) != 1) return mine(up, false).thenApply(ignored -> Step.TICK_COMPLETION);
        if (context.lever == null || !world.getBlockState(context.lever).is(Blocks.LEVER)) return step(Step.COMPLETION);
        if (!world.getBlockState(context.bedrock).is(Blocks.BEDROCK) || !world.mayInteract(player, context.bedrock)) return step(Step.FAIL);
        var ticket = CarpetOrgHiddenBedrockSignals.arm(world, up);
        try {
            var critical = CarpetOrgHiddenBedrockCycle.unpowerAndReplace(
                    () -> world.getBlockState(context.lever).getValue(LeverBlock.POWERED) ? clickLever(context.lever) : done(),
                    () -> ownerFuture(() -> closeLevers(up)),
                    () -> ownerFuture(() -> {
                        context.lever = null;
                        return mine(up, false);
                    }),
                    () -> ownerFuture(() -> piston(context.bedrock, Direction.DOWN, result -> {
                        // Observe the true placement before later cancelled actor bookkeeping.
                        if (result.consumesAction() && world.getBlockState(up).is(Blocks.PISTON)
                                && world.getBlockState(up).getValue(PistonBaseBlock.FACING) == Direction.DOWN) ticket.replaced();
                    })));
            return critical.whenComplete((result, failure) -> ticket.close()).thenApply(ignored -> Step.COMPLETION);
        } catch (Throwable failure) {
            ticket.close();
            return CompletableFuture.failedFuture(failure);
        }
    }

    private CompletableFuture<Void> closeLevers(BlockPos piston) {
        var positions = new ArrayList<BlockPos>();
        for (int dy = 0; dy <= 1; dy++)
            for (Direction a : HORIZONTAL) {
                BlockPos offset = piston.above(dy).relative(a);
                positions.add(offset);
                for (Direction b : HORIZONTAL) positions.add(offset.relative(b));
            }
        positions.add(piston.above(2));
        for (Direction direction : HORIZONTAL) positions.add(piston.above(2).relative(direction));
        return close(positions.iterator()).thenCompose(ignored -> ownerFuture(() -> {
            BlockPos above = piston.above(3);
            var state = world.getBlockState(above);
            CompletableFuture<Void> a = state.is(Blocks.LEVER) && state.getValue(LeverBlock.POWERED) && state.getValue(LeverBlock.FACE) == AttachFace.FLOOR ? clickLever(above) : done();
            return a.thenCompose(value -> ownerFuture(() -> {
                BlockPos below = piston.below(2);
                var lower = world.getBlockState(below);
                return lower.is(Blocks.LEVER) && lower.getValue(LeverBlock.POWERED) && lower.getValue(LeverBlock.FACE) == AttachFace.CEILING ? clickLever(below) : done();
            }));
        }));
    }

    private CompletableFuture<Void> close(Iterator<BlockPos> iterator) {
        while (iterator.hasNext()) {
            BlockPos block = iterator.next();
            var state = world.getBlockState(block);
            if (state.is(Blocks.LEVER) && state.getValue(LeverBlock.POWERED))
                return clickLever(block).thenCompose(ignored -> ownerFuture(() -> close(iterator)));
        }
        return done();
    }

    private CompletableFuture<Boolean> clean(BlockPos block) {
        var state = world.getBlockState(block);
        if (state.isAir()) return CompletableFuture.completedFuture(true);
        if (state.is(Blocks.MOVING_PISTON)) return CompletableFuture.completedFuture(false);
        return state.is(Blocks.PISTON) ? mine(block, true) : CompletableFuture.completedFuture(true);
    }

    private CompletableFuture<Step> breakObstruction(BlockPos block) {
        if (FallingBlock.isFree(world.getBlockState(block.above())) && torch() && falling(0, block))
            return step(Step.COMPLETION);
        var state = world.getBlockState(block);
        if (state.is(Blocks.TORCH) || state.is(Blocks.WALL_TORCH)) for (int dy = 1; dy <= 2; dy++) {
            BlockPos above = block.above(dy);
            if (world.getBlockState(above).getBlock() instanceof FallingBlock)
                return interact(above) ? mine(above, true).thenApply(done -> done ? Step.COMPLETION : Step.TICK_COMPLETION) : step(Step.COMPLETION);
        }
        if (state.getBlock() instanceof FallingBlock) {
            boolean torch = torch();
            while (true) {
                Direction direction = torch ? Direction.DOWN : Direction.UP;
                BlockPos offset = block.relative(direction);
                if (world.getBlockState(offset).getBlock() instanceof FallingBlock && interact(offset.relative(direction)))
                    block = offset;
                else break;
            }
            if (!interact(block)) return step(Step.COMPLETION);
            BlockPos finalBlock = block;
            return mine(block, true).thenCompose(broken -> ownerFuture(() -> {
                if (!broken || !torch) return step(Step.TICK_COMPLETION);
                inventory.replenish(InteractionHand.OFF_HAND, item -> item.is(Items.TORCH));
                return place(finalBlock).thenApply(ignored -> Step.COMPLETION);
            }));
        }
        return mine(block, true).thenApply(broken -> broken ? Step.COMPLETION : Step.TICK_COMPLETION);
    }

    private boolean torch() {
        return inventory.contains(stack -> stack.is(Items.TORCH));
    }

    private boolean falling(int range, BlockPos block) {
        var box = new AABB(block.getX() - range, block.getY(), block.getZ() - range, block.getX() + range + 1, (double) world.getMaxY() + 1, block.getZ() + range + 1);
        return !world.getEntities(player, box, entity -> entity instanceof FallingBlockEntity).isEmpty();
    }

    private CompletableFuture<Boolean> mine(BlockPos block, boolean tool) {
        hasAction = true;
        if (tool) inventory.switchToAppropriateTool(world, block);
        return excavator.mine(block, Direction.DOWN, false);
    }

    private CompletableFuture<InteractionResult> piston(BlockPos bedrock, Direction direction) {
        return piston(bedrock, direction, result -> {
        });
    }

    private CompletableFuture<InteractionResult> piston(BlockPos bedrock, Direction direction, java.util.function.Consumer<InteractionResult> actualResult) {
        look(direction.getOpposite());
        inventory.replenish(InteractionHand.OFF_HAND, stack -> stack.is(Items.PISTON));
        return click(InteractionHand.OFF_HAND, new BlockHitResult(Vec3.upFromBottomCenterOf(bedrock, 1), direction, bedrock.above(), false))
                .thenApply(result -> {
                    actualResult.accept(result);
                    return result;
                })
                .thenCompose(result -> owner(() -> {
                    if (result.consumesAction()) hasAction = true;
                    return result;
                }));
    }

    private CompletableFuture<Void> place(BlockPos block) {
        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(block));
        return click(InteractionHand.OFF_HAND,
                new BlockHitResult(Vec3.upFromBottomCenterOf(block, 1), Direction.DOWN, block, false)).thenApply(ignored -> null);
    }

    private CompletableFuture<Void> clickLever(BlockPos block) {
        return click(InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(block), Direction.UP, block, false))
                .thenCompose(result -> owner(() -> {
                    if (result.consumesAction()) hasAction = true;
                    return null;
                }));
    }

    private CompletableFuture<Void> drain(Iterator<BlockPos> iterator) {
        while (iterator.hasNext()) {
            BlockPos block = iterator.next();
            if (interact(block) && (inventory.replenish(InteractionHand.OFF_HAND, stack -> drainMaterial(stack, block)) || inventory.replenish(InteractionHand.OFF_HAND, stack -> stack.is(Items.PISTON))))
                return place(block).thenCompose(ignored -> ownerFuture(() -> {
                    lava.remove(block);
                    return drain(iterator);
                }));
            lava.remove(block);
        }
        return done();
    }

    private boolean drainMaterial(ItemStack stack, BlockPos block) {
        if (stack.is(Items.PISTON) || stack.is(Items.REDSTONE_BLOCK) || !(stack.getItem() instanceof BlockItem item) || item.getBlock() instanceof BaseEntityBlock)
            return false;
        return item.getBlock().defaultBlockState().isRedstoneConductor(world, block);
    }

    private boolean shouldEat() {
        return inventory.contains(stack -> stack.has(DataComponents.FOOD)) && !player.getAbilities().invulnerable
                && (player.getFoodData().getFoodLevel() <= 10 || player.getFoodData().needsFood() && player.getMaxHealth() - player.getHealth() > 2);
    }

    private CompletableFuture<Void> eat() {
        Phase previous = this.previous == Phase.EAT ? Phase.WORK : this.previous;
        if (player.getAbilities().invulnerable || !player.canEat(false)) {
            setPhase(previous);
            return done();
        }
        if (player.getUseItem().isEmpty()) {
            if (inventory.replenish(stack -> stack.has(DataComponents.FOOD)))
                return owner(() -> {
                    org.leavesmc.leaves.bot.agent.actions.ServerUseItemAction.useItem(player, InteractionHand.MAIN_HAND);
                    return null;
                });
            setPhase(previous);
        }
        return done();
    }

    private CompletableFuture<Boolean> deflect() {
        Vec3 eyes = player.getEyePosition();
        double range = player.entityInteractionRange();
        AABB box = new AABB(eyes.x - range, eyes.y - range, eyes.z - range, eyes.x + range, eyes.y + range, eyes.z + range);
        var fireballs = world.getEntities(player, box, entity -> entity instanceof LargeFireball ball && ball.getOwner() != player)
                .stream().map(entity -> (LargeFireball) entity).toList();
        for (LargeFireball fireball : fireballs) {
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, fireball.getEyePosition());
            if (player.hasLineOfSight(fireball) && player.isWithinEntityInteractionRange(fireball, 0)) {
                player.attack(fireball);
                swing(InteractionHand.MAIN_HAND);
                break;
            }
        }
        return CompletableFuture.completedFuture(!fireballs.isEmpty());
    }

    private CompletableFuture<Boolean> extinguish() {
        var iterator = new CarpetOrgHiddenPlant.Positions(player.blockPosition().getX() - 1, player.blockPosition().getY() - 1, player.blockPosition().getZ() - 1,
                player.blockPosition().getX() + 1, player.blockPosition().getY() + 1, player.blockPosition().getZ() + 1);
        while (iterator.hasNext()) {
            BlockPos block = iterator.next();
            if (world.getBlockState(block).is(Blocks.FIRE))
                return excavator.mine(block, Direction.DOWN, false).thenApply(broken -> !broken);
        }
        return CompletableFuture.completedFuture(false);
    }

    private CompletableFuture<Void> chooseTarget() {
        if (hasAction) {
            if (path.isFinished()) target = null;
            return done();
        }
        movingNearby = false;
        if (target != null && interact(target)) {
            BlockPos previous = target;
            return select().thenCompose(ignored -> owner(() -> {
                invalid.put(previous, 200);
                return null;
            }));
        }
        for (Context context : contexts)
            if (!invalid.containsKey(context.bedrock)) {
                target = context.bedrock;
                return done();
            }
        return select();
    }

    private CompletableFuture<Void> select() {
        if (!path.isInvalid() || columns.isEmpty()) return done();
        BlockPos location = player.blockPosition();
        int chunkX = location.getX() >> 4, chunkZ = location.getZ() >> 4;
        var nearby = new ArrayList<BlockPos>();
        for (int x = chunkX - 2; x <= chunkX + 2; x++)
            for (int z = chunkZ - 2; z <= chunkZ + 2; z++) {
                long key = ChunkPos.pack(x, z);
                BitSet positions = columns.get(key);
                if (positions == null) continue;
                if (positions.isEmpty()) {
                    columns.remove(key, positions);
                    continue;
                }
                nearby.addAll(positions(key, positions));
            }
        var requests = nearby.stream().map(this::column).toList();
        return CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).thenCompose(ignored -> ownerFuture(() -> {
            BlockPos nearest = null;
            for (var request : requests) {
                Column column = request.getNow(null);
                if (column.blocks.isEmpty())
                    columns.get(chunk(column.horizontal)).clear(index(column.horizontal));
                for (int index = column.blocks.size() - 1; index >= 0; index--) {
                    BlockPos block = column.blocks.get(index);
                    if (invalid.containsKey(block)) continue;
                    if (nearest == null || manhattan(block, location) < manhattan(nearest, location)) nearest = block;
                    break;
                }
            }
            if (columns.isEmpty()) return done();
            if (nearest != null) {
                target = nearest;
                return done();
            }
            return randomTarget();
        }));
    }

    private CompletableFuture<Void> randomTarget() {
        var entries = new ArrayList<>(columns.entrySet());
        if (entries.isEmpty()) return done();
        var selected = entries.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(entries.size()));
        if (selected.getValue().isEmpty()) {
            columns.remove(selected.getKey(), selected.getValue());
            return done();
        }
        var positions = positions(selected.getKey(), selected.getValue());
        BlockPos horizontal = positions.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(positions.size()));
        return column(horizontal).thenCompose(column -> owner(() -> {
            for (int index = column.blocks.size() - 1; index >= 0; index--) {
                BlockPos block = column.blocks.get(index);
                if (!invalid.containsKey(block)) {
                    target = block;
                    return null;
                }
            }
            selected.getValue().clear(index(horizontal));
            return null;
        }));
    }

    private static int manhattan(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ());
    }

    private CompletableFuture<Drop> snapshot(ItemEntity item, AABB box) {
        if (item.isRemoved() || item.level() != world || !item.valid || !material(item.getItem())
                || box != null && !item.getBoundingBox().intersects(box)) return CompletableFuture.completedFuture(null);
        return CompletableFuture.completedFuture(new Drop(item, item.position(), item.blockPosition().immutable()));
    }

    private CompletableFuture<Void> refreshDrops() {
        var remembered = List.copyOf(drops);
        ItemEntity previous = recent == null ? null : recent.entity;
        var queries = remembered.stream().map(drop -> snapshot(drop.entity, null)).toList();
        return CompletableFuture.allOf(queries.toArray(CompletableFuture[]::new)).thenCompose(ignored -> owner(() -> {
            drops.clear();
            recent = null;
            for (var query : queries) {
                Drop drop = query.getNow(null);
                if (drop != null) {
                    drops.add(drop);
                    if (drop.entity == previous) recent = drop;
                }
            }
            return null;
        }));
    }

    private CompletableFuture<Void> discoverDrops() {
        AABB box = selection.box().inflate(10);
        var items = new ArrayList<ItemEntity>();
        for (Entity entity : world.getAllEntities()) if (entity instanceof ItemEntity item) items.add(item);
        var queries = items.stream().map(item -> snapshot(item, box)).toList();
        return CompletableFuture.allOf(queries.toArray(CompletableFuture[]::new)).thenCompose(ignored -> owner(() -> {
            for (var query : queries) {
                Drop drop = query.getNow(null);
                if (drop != null) drops.add(drop);
            }
            return null;
        }));
    }

    private CompletableFuture<Void> recycle() {
        if (path.isFinished()) storage.collect(() -> setPhase(Phase.WORK));
        boolean tooFar = recent != null && recent.position.distanceTo(player.position()) > 25;
        if ((path.isInvalid() || path.isInaccessible() && tooFar) && !drops.isEmpty()) {
            drops.remove(recent);
            path.pause(1);

            collected = true;
            recent = null;
            if (drops.isEmpty()) {
                setPhase(Phase.WORK);
                return done();
            }
        }
        CompletableFuture<Void> found = drops.isEmpty() ? discoverDrops() : done();
        return found.thenCompose(ignored -> owner(() -> {
            if (drops.isEmpty()) {
                setPhase(Phase.WORK);
                return null;
            }
            if (recent != null) return null;
            Drop nearest = drops.getFirst();
            for (Drop drop : drops)
                if (nearest.position.distanceTo(player.position()) > drop.position.distanceTo(player.position()))
                    nearest = drop;
            recent = nearest;
            return null;
        }));
    }

    static boolean material(ItemStack stack) {
        return stack.is(Items.PISTON) || stack.is(Items.LEVER);
    }

    private boolean interact(BlockPos block) {
        return player.isWithinBlockInteractionRange(block, 0);
    }

    private void setPhase(Phase phase) {
        this.phase = phase;
        if (recycleTimer != -1 && phase == Phase.WORK) recycleTimer = 2400;
    }

    private static long chunk(BlockPos block) {
        return ChunkPos.pack(block.getX() >> 4, block.getZ() >> 4);
    }

    private static CompletableFuture<Step> step(Step step) {
        return CompletableFuture.completedFuture(step);
    }

    private static CompletableFuture<Void> done() {
        return CompletableFuture.completedFuture(null);
    }
}
