// SPDX-License-Identifier: MIT
package carpet.script.external;

import carpet.script.CarpetContext;
import carpet.script.CarpetEventServer.Event;
import carpet.script.CarpetScriptServer;
import carpet.script.argument.Vector3Argument;
import carpet.script.exception.InternalExpressionException;
import carpet.script.value.EntityValue;
import carpet.script.value.NumericValue;
import carpet.script.value.Value;
import carpet.script.value.ValueConversions;
import net.minecraft.core.particles.ExplosionParticleInfo;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * VM entry: actual Native explosion, damage continuations and audience packets finish before returning.
 */
public final class ScarpetExplosions {
    private static final WeightedList<ExplosionParticleInfo> PARTICLES = WeightedList.<ExplosionParticleInfo>builder()
            .add(new ExplosionParticleInfo(ParticleTypes.POOF, 0.5F, 1.0F)).add(new ExplosionParticleInfo(ParticleTypes.SMOKE, 1.0F, 1.0F)).build();

    private ScarpetExplosions() {
    }

    /** One decision per native explosion. Callers send sound, particles and knockback only after the real result. */
    public static boolean defer(ServerExplosion explosion, boolean fire, Runnable proceed) {
        if (!ScarpetNativeEvents.enabled() || !Event.EXPLOSION.isNeeded()) return false;
        var level = explosion.level();
        var server = level.getServer();
        if (!ScarpetRuntime.nativeEventsAllowed(server)) return false;
        Entity source = explosion.getDirectSourceEntity();
        var decision = ScarpetRuntime.captureEvent(() -> Event.EXPLOSION.onExplosion(level, source,
                explosion::getIndirectSourceEntity, explosion.center(), explosion.radius(), fire,
                List.of(), List.of(), explosion.getBlockInteraction()));
        var actual = decision.handle((cancelled, failure) -> {
            if (failure != null) CarpetScriptServer.LOG.error("Scarpet explosion decision failed", failure);
            return Boolean.TRUE.equals(cancelled);
        }).thenCompose(ScarpetRuntime.captureNativeFunction(cancelled ->
                ScarpetRuntime.atGlobalFuture(server, () -> {
                    if (cancelled || server.getLevel(level.dimension()) != level) {
                        explosion.wasCanceled = true;
                        return CompletableFuture.<Void>completedFuture(null);
                    }
                    return ScarpetNativeWork.<Void>observeNative(source, () -> {
                        proceed.run();
                        return null;
                    });
                }))).thenCompose(result -> result);
        ScarpetNativeWork.record(actual);
        ScarpetNativeWork.trackNative(server, actual).exceptionally(failure -> {
            CarpetScriptServer.LOG.error("Scarpet deferred explosion failed", failure);
            return null;
        });
        return true;
    }

    public static Value create(CarpetContext context, List<Value> args) {
        if (args.isEmpty())
            throw new InternalExpressionException("'create_explosion' requires at least a position to explode");
        List<Value> captured = ActorFunctions.snapshotArguments(args);
        Vector3Argument location = Vector3Argument.findIn(captured, 0, false, true);
        Vec3 center = location.vec;
        float power = captured.size() > location.offset ? NumericValue.asNumber(captured.get(location.offset), "explosion power").getFloat() : 4;
        if (power < 0) throw new InternalExpressionException("Explosion power cannot be negative");
        if (!Float.isFinite(power)) throw new InternalExpressionException("Explosion power must be finite");
        Explosion.BlockInteraction interaction = Explosion.BlockInteraction.DESTROY;
        if (captured.size() > location.offset + 1) {
            String name = captured.get(location.offset + 1).getString();
            try {
                interaction = Explosion.BlockInteraction.valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException invalid) {
                throw new InternalExpressionException("Illegal explosions block behaviour: " + name);
            }
        }
        boolean fire = captured.size() > location.offset + 2 && captured.get(location.offset + 2).getBoolean();
        Entity source = entity(captured, location.offset + 3, "Fourth");
        Entity attacking = entity(captured, location.offset + 4, "Fifth");
        if (attacking != null && !(attacking instanceof LivingEntity))
            throw new InternalExpressionException("Attacking entity needs to be a living thing, " + ValueConversions.of(context.registry(net.minecraft.core.registries.Registries.ENTITY_TYPE).getKey(attacking.getType())).getString() + " ain't it.");
        LivingEntity attacker = (LivingEntity) attacking;
        Explosion.BlockInteraction mode = interaction;
        var world = context.level();
        // Preserve Scarpet's explicit BlockInteraction, including DESTROY_WITH_DECAY,
        // independently of the level's explosion gamerules.
        var observed = ScarpetRuntime.atGlobal(world.getServer(), () -> ScarpetNativeWork.observeNative(source, () -> {
            ServerExplosion explosion = new ServerExplosion(world, source, null, null, center, power, fire, mode) {
                @Override
                public LivingEntity getIndirectSourceEntity() {
                    return attacker;
                }
            };
            explosion.carpetExplode(count -> {
                var particle = explosion.isSmall() ? ParticleTypes.EXPLOSION : ParticleTypes.EXPLOSION_EMITTER;
                for (var player : world.players()) {
                    if (player.distanceToSqr(center) >= 4096.0) continue;
                    var impulse = java.util.Optional.ofNullable(explosion.getHitPlayers().get(player));
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundExplodePacket(
                            center, power, count, impulse, particle, SoundEvents.GENERIC_EXPLODE,
                            PARTICLES, source == null || !source.isSilent()));
                }
            });
            return (Void) null;
        }));
        ScarpetRuntime.await(ScarpetNativeWork.trackNative(context.server(), observed));
        return Value.TRUE;
    }

    private static Entity entity(List<Value> args, int offset, String number) {
        if (args.size() <= offset || args.get(offset).isNull()) return null;
        Value value = args.get(offset);
        if (value instanceof EntityValue entity) return entity.getEntity();
        throw new InternalExpressionException(number + " parameter of the explosion has to be " + (number.equals("Fifth") ? "a living entity" : "an entity") + ", not " + value.getTypeString());
    }
}
