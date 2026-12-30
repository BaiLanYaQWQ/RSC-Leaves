package leavestest;

import fun.bm.lophine.api.carpet.CarpetApi;
import fun.bm.lophine.api.carpet.CarpetRuleUpdate.Status;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetConfigLifecycle;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.carpet.tis.TisMicroTiming;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

/** The public API serializes accepted writes on the server thread. Never wait on that thread. */
final class CompatCounterObserverTest {
    private CompatCounterObserverTest() {}

    static CompletableFuture<Void> run(Plugin owner) throws ReflectiveOperationException {
        var level = MinecraftServer.getServer().overworld();
        var pos = new BlockPos(2, 264, 2);
        check(Bukkit.isPrimaryThread() && level.isFlat() && Bukkit.getOnlinePlayers().isEmpty()
            && level.getChunkIfLoaded(pos) != null && level.isEmptyBlock(pos), "observer fixture");
        var cached = MethodHandles.privateLookupIn(HopperBlockEntity.class, MethodHandles.lookup())
            .findVarHandle(HopperBlockEntity.class, "shouldCheckSleep", boolean.class);
        var field = TisMicroTiming.class.getDeclaredField("EPOCH");
        field.setAccessible(true);
        var epoch = (AtomicLong) field.get(null);
        var api = CarpetApi.get();
        var checks = new ArrayList<CompletableFuture<?>>();
        boolean previous = LeavesConfig.performance.sleepingBlockEntity;
        Runnable cleanup = () -> {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            LeavesConfig.performance.sleepingBlockEntity = previous;
        };
        try {
            LeavesConfig.performance.sleepingBlockEntity = true;
            level.setBlock(pos, Blocks.HOPPER.defaultBlockState(), FLAGS);
            var hopper = (HopperBlockEntity) level.getBlockEntity(pos);
            cached.set(hopper, true);
            for (String name : List.of("shulkerBoxStackable", "stackableShulkerBoxes", "largeBarrel",
                                       "hopperSuctionDisabled", "hopperCounters", "hopperXpCounters",
                                       "hopperCountersUnlimitedSpeed", "hopperNoItemCost")) {
                String old = CarpetRuleRegistry.get(name).value().toString();
                Object saved = CarpetConfigLifecycle.savedValue(name);
                String next = "false".equals(old) ? "true" : "false";
                checks.add(api.setRule(owner, name, next, false).thenAccept(result -> {
                    check(result.status() == Status.UPDATED && !(boolean) cached.get(hopper), name + " invalidates hopper caches");
                    cached.set(hopper, true);
                }));
                checks.add(api.setRule(owner, name, next, false).thenAccept(result ->
                    check(result.status() == Status.UNCHANGED && (boolean) cached.get(hopper), name + " unchanged preserves caches")));
                checks.add(api.setRule(owner, name, old, false).thenAccept(result -> {
                    check(result.status() == Status.UPDATED && !(boolean) cached.get(hopper)
                        && saved.equals(CarpetConfigLifecycle.savedValue(name)), name + " restored");
                    cached.set(hopper, true);
                }));
            }
            long start = epoch.get();
            for (String name : List.of("microTiming", "microTimingTarget", "microTimingDyeMarker")) {
                String old = CarpetRuleRegistry.get(name).value().toString();
                Object saved = CarpetConfigLifecycle.savedValue(name);
                String next = name.equals("microTimingTarget") ? ("all".equals(old) ? "marker_only" : "all")
                    : ("false".equals(old) ? "true" : "false");
                long changed = start + 1;
                checks.add(api.setRule(owner, name, next, false).thenAccept(result ->
                    check(result.status() == Status.UPDATED && epoch.get() == changed, name + " resets micro timing frames")));
                checks.add(api.setRule(owner, name, next, false).thenAccept(result ->
                    check(result.status() == Status.UNCHANGED && epoch.get() == changed, name + " unchanged preserves micro timing frames")));
                checks.add(api.setRule(owner, name, old, false).thenAccept(result ->
                    check(result.status() == Status.UPDATED && epoch.get() == changed + 1
                        && saved.equals(CarpetConfigLifecycle.savedValue(name)), name + " restored")));
                start += 2;
            }
            // Restore requests were already enqueued, so an assertion cannot leave a rule enabled.
            return CompletableFuture.allOf(checks.toArray(CompletableFuture[]::new)).whenComplete((ignored, failed) -> cleanup.run());
        } catch (RuntimeException | Error failure) {
            cleanup.run();
            throw failure;
        }
    }
}
