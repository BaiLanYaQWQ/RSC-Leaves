// SPDX-License-Identifier: MIT
package carpet.script.external;

import carpet.script.CarpetEventServer.Event;
import carpet.script.CarpetScriptServer;
import carpet.script.EntityEventsGroup;
import carpet.script.value.EntityValue;
import carpet.script.value.NumericValue;
import carpet.script.value.StringValue;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * Keep the Paper damage event on the server thread. Queue the inner health decision and its native
 * remainder per target. Other hits during the decision must see the same cooldown as a synchronous hit.
 */
public final class ScarpetNativeDamage {
    private ScarpetNativeDamage() {}

    private static final WeakIdentityMap<LivingEntity, Hit> PENDING = new WeakIdentityMap<>();

    private static final class Hit {
        final ServerLevel world;
        final long expires;
        final float amount;
        final CompletableFuture<Boolean> result = new CompletableFuture<>();
        boolean skipHealth;
        boolean success;

        Hit(ServerLevel world, float amount, int duration) {
            this.world = world;
            this.expires = world.getGameTime() + duration;
            this.amount = amount;
        }
    }

    private static Hit current(LivingEntity target, ServerLevel level) {
        if (PENDING.size() == 0) return null;
        Hit hit = PENDING.get(target);
        return hit != null && hit.world == level && !ScarpetRuntime.isDamageCallbackFor(target) ? hit : null;
    }

    public static float cooldown(LivingEntity target, ServerLevel world, int actual) {
        Hit hit = current(target, world);
        return hit == null ? actual : Math.max(actual, hit.expires - world.getGameTime());
    }

    public static float lastHurt(LivingEntity target, ServerLevel world, float actual) {
        Hit hit = current(target, world);
        return hit == null ? actual : Math.max(actual, hit.amount);
    }

    public static CompletableFuture<Boolean> pending(Entity target) {
        if (PENDING.size() == 0) return null;
        Hit hit = target instanceof LivingEntity living ? PENDING.get(living) : null;
        return hit == null ? null : hit.result;
    }

    public static boolean defer(LivingEntity target, ServerLevel level, DamageSource source, float amount,
                                float rawAmount, int cooldown, Predicate<Boolean> apply) {
        if (!ScarpetNativeEvents.enabled() || ScarpetRuntime.isDamageCallbackFor(target)) return false;
        EntityEventsGroup group = target.carpetPeekEventContainer();
        boolean observe = group != null && group.hasEvent(EntityEventsGroup.Event.ON_DAMAGE);
        boolean taking = target instanceof ServerPlayer && Event.PLAYER_TAKES_DAMAGE.isNeeded();
        boolean dealing = source.getEntity() instanceof ServerPlayer && Event.PLAYER_DEALS_DAMAGE.isNeeded();
        Hit previous = current(target, level);
        if (!observe && !taking && !dealing && previous == null) return false;
        Hit hit = new Hit(level, rawAmount, cooldown);
        PENDING.put(target, hit);
        boolean deferred = false;
        try {
            deferred = ScarpetRuntime.deferDecisions(target, hit, () -> {
                CompletableFuture<Void> ready = previous == null ? CompletableFuture.completedFuture(null)
                        : previous.result.handle((v, failure) -> null);
                return ready.thenCompose(ignored -> ScarpetRuntime.atEntityFuture(target, () ->
                        decide(target, source, amount, group, observe, taking, dealing))).thenCompose(f -> f)
                        .handle((cancelled, failure) -> {
                            // A broken app must not make a player invulnerable.
                            if (failure != null && !target.isRemoved()) CarpetScriptServer.LOG.error("Scarpet damage callback failed", failure);
                            hit.skipHealth = Boolean.TRUE.equals(cancelled);
                            return false;
                        });
            }, () -> target.level() == level && target.isAlive() && !target.isInvulnerableTo(level, source)
                    && (!(target instanceof ServerPlayer player) || (player.connection != null && !player.hasDisconnected() && player.connection.player == player)),
                    () -> {
                        if (target instanceof ServerPlayer player) {
                            hit.success = player.carpetWithDamageUpdates(() -> apply.test(hit.skipHealth));
                        } else hit.success = apply.test(hit.skipHealth);
                    }, () -> {});
            return deferred;
        } finally {
            var receipt = deferred ? ScarpetRuntime.nativeDecisionFuture(target, hit) : null;
            if (receipt == null) finish(target, hit);
            else receipt.whenComplete((ignored, failure) -> finish(target, hit));
        }
    }

    private static void finish(LivingEntity target, Hit hit) {
        PENDING.remove(target, hit);
        hit.result.complete(hit.success);
    }

    private static CompletableFuture<Boolean> decide(LivingEntity target, DamageSource source, float amount,
                                                     EntityEventsGroup group, boolean observe, boolean taking, boolean dealing) {
        Entity attacker = source.getEntity();
        var damaged = new EntityValue(target);
        var damage = NumericValue.of(amount);
        var cause = StringValue.of(source.getMsgId());
        var owner = EntityValue.of(attacker);
        CompletableFuture<Void> observed = observe ? group.onEventFuture(EntityEventsGroup.Event.ON_DAMAGE, amount, source)
                : CompletableFuture.completedFuture(null);
        CompletableFuture<Boolean> result = observed.thenCompose(ignored -> taking
                ? ScarpetRuntime.ownerEventDecision(Event.PLAYER_TAKES_DAMAGE.handler, List.of(damaged, damage, cause, owner), target, target)
                : CompletableFuture.completedFuture(false));
        if (dealing) result = result.thenCompose(first ->
                ScarpetRuntime.ownerEventDecision(Event.PLAYER_DEALS_DAMAGE.handler, List.of(owner, damage, damaged), attacker, target)
                        .thenApply(second -> first || second));
        return result;
    }

    /** Paper may cancel death and revive the entity. Only publish a death that was accepted. */
    public static void died(LivingEntity target, DamageSource source) {
        if (!ScarpetNativeEvents.enabled()) return;
        EntityEventsGroup group = target.carpetPeekEventContainer();
        if (group != null && group.hasEvent(EntityEventsGroup.Event.ON_DEATH)) {
            group.onEvent(EntityEventsGroup.Event.ON_DEATH, source.getMsgId());
        }
        if (target instanceof ServerPlayer player && Event.PLAYER_DIES.isNeeded()) Event.PLAYER_DIES.onPlayerEvent(player);
    }
}
