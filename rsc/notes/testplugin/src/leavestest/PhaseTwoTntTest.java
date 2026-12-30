package leavestest;

import io.papermc.paper.configuration.type.number.IntOr;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.persistence.PersistentDataType;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Consumer;

/** Opt-in, disposable flat server only. Tick real entities in the spawn chunk held by TestPlugin. */
final class PhaseTwoTntTest implements Listener {
    private static final String COUNT = "Leaves.MergedTnt";
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private final List<PrimedTnt> fixture = new ArrayList<>();
    private final List<Float> yields = new ArrayList<>();
    private int primes;
    private boolean veto, primeFire, invalidSource;
    private float primeRadius;

    PhaseTwoTntTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 42, (spawn.getBlockZ() & ~15) + 8);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase2.test")) return;
        check(Bukkit.isPrimaryThread() && level.isFlat(), "requires the isolated flat test server");
        for (var p : BlockPos.betweenClosed(pos.offset(-3, -3, -3), pos.offset(3, 3, 3))) {
            check(level.getBlockState(p).isAir(), "occupied test space: " + p);
        }
        check(level.getEntitiesOfClass(Entity.class, new AABB(pos).inflate(5)).isEmpty(), "entities near TNT fixture");
        var floor = level.getBlockState(pos.below());
        var game = level.getGameRules();
        boolean explodes = game.get(GameRules.TNT_EXPLODES), decay = game.get(GameRules.TNT_EXPLOSION_DROP_DECAY);
        var spigot = level.spigotConfig;
        int limit = spigot.maxTntTicksPerTick, current = spigot.currentPrimedTnt;
        var fixes = level.paperConfig().fixes;
        var height = fixes.tntEntityHeightNerf;
        boolean merge = GeneralCompatConfig.mergeTNT, momentum = GeneralCompatConfig.tntPrimerMomentumRemoved;
        boolean protect = GeneralCompatConfig.explosionNoBlockDamage;
        double angle = GeneralCompatConfig.hardcodeTNTangle;
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            level.setBlock(pos.below(), Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            game.set(GameRules.TNT_EXPLODES, true, null);
            game.set(GameRules.TNT_EXPLOSION_DROP_DECAY, true, null);
            rules.set("explosionNoBlockDamage", true);
            rules.set("mergeTNT", true);
            spigot.maxTntTicksPerTick = 1;
            spigot.currentPrimedTnt = 2000; // Also above the Leaves technical-mode cap after increment.
            fixes.tntEntityHeightNerf = IntOr.Disabled.DISABLED;
            var capped = spawn(4);
            level.tickNonPassenger(capped);
            check(capped.getFuse() == 4 && !capped.isRemoved(), "Spigot/Leaves tick cap");
            spigot.maxTntTicksPerTick = 0;
            fixes.tntEntityHeightNerf = new IntOr.Disabled(OptionalInt.of(pos.getY() - 1));
            level.tickNonPassenger(capped);
            check(capped.removeEventCause == EntityRemoveEvent.Cause.OUT_OF_WORLD && primes == 0, "Paper height nerf");
            fixes.tntEntityHeightNerf = IntOr.Disabled.DISABLED;
            clear();
            compatibility();
            landingAndReload();
            cancellations();
            bounds();
        } finally {
            HandlerList.unregisterAll(this);
            clear();
            level.setBlock(pos.below(), floor, Block.UPDATE_CLIENTS);
            fixes.tntEntityHeightNerf = height;
            spigot.currentPrimedTnt = current;
            spigot.maxTntTicksPerTick = limit;
            game.set(GameRules.TNT_EXPLODES, explodes, null);
            game.set(GameRules.TNT_EXPLOSION_DROP_DECAY, decay, null);
            GeneralCompatConfig.mergeTNT = merge;
            GeneralCompatConfig.tntPrimerMomentumRemoved = momentum;
            GeneralCompatConfig.hardcodeTNTangle = angle;
            GeneralCompatConfig.explosionNoBlockDamage = protect;
        }
        Bukkit.getLogger().info("[PHASE2C] PASS mergeTNT tick order, compatibility, NBT, bounds, Paper events and vetoes");
    }

    private PrimedTnt add(PrimedTnt tnt) {
        fixture.add(tnt);
        check(level.addFreshEntity(tnt) && tnt.valid, "TNT spawn");
        return tnt;
    }

    private PrimedTnt spawn(int fuse) {
        var tnt = new PrimedTnt(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, null);
        tnt.setFuse(fuse);
        tnt.setDeltaMovement(Vec3.ZERO);
        return add(tnt);
    }

    private void clear() {
        for (var tnt : fixture) if (!tnt.isRemoved()) tnt.discard();
        fixture.clear();
        primes = 0;
        yields.clear();
        veto = invalidSource = false;
    }

    private void separate(String label, Consumer<PrimedTnt> change) {
        var first = spawn(4);
        var second = spawn(4);
        change.accept(second);
        int fuse = second.getFuse();
        level.tickNonPassenger(first);
        check(!second.isRemoved() && second.getFuse() == fuse, label + ": consumed pending TNT");
        level.tickNonPassenger(second);
        check(!first.isRemoved() && !second.isRemoved() && first.getFuse() == 3 && second.getFuse() == fuse - 1,
            label + ": merged or decremented incorrectly");
        clear();
    }

    private void compatibility() throws Exception {
        rules.set("mergeTNT", false);
        separate("disabled", t -> {});
        rules.set("mergeTNT", true);
        separate("pending fuse equals first post-tick fuse", t -> { t.setFuse(3); t.setOnGround(true); });
        separate("pending fuse one longer", t -> t.setFuse(5));
        separate("overlap is not equality", t -> t.setPos(t.getX() + 0.001, t.getY(), t.getZ()));
        separate("power", t -> t.explosionPower = 2);
        separate("fire", t -> t.isIncendiary = true);
        separate("visual state", t -> t.setBlockState(Blocks.STONE.defaultBlockState()));
        separate("portal calculator", this::portal);
        separate("unloaded owner vs none", t -> t.owner = EntityReference.of(UUID.randomUUID()));
        separate("origin", t -> t.origin = t.position().add(1, 0, 0));
        separate("Leaves data", t -> t.getLeavesData().putBoolean("test", true));
        separate("scoreboard tag", t -> t.entityTags().add("test"));
        separate("plugin data", t -> t.getBukkitEntity().getPersistentDataContainer().set(
            new NamespacedKey(TestPlugin.getPlugin(TestPlugin.class), "tnt"), PersistentDataType.INTEGER, 1));
        var a = spawn(4);
        var b = spawn(4);
        a.owner = EntityReference.of(UUID.randomUUID());
        b.owner = EntityReference.of(UUID.randomUUID());
        level.tickNonPassenger(a);
        level.tickNonPassenger(b);
        check(!a.isRemoved() && !b.isRemoved(), "distinct unresolved owners");
        clear();
        a = spawn(4);
        b = spawn(4);
        level.tickNonPassenger(a);
        a.setDeltaMovement(1.0e-10, 0, 0); // Impulse between ticks: same coordinates, no longer stationary.
        level.tickNonPassenger(b);
        check(!a.isRemoved() && !b.isRemoved() && a.position().equals(b.position()), "recheck target velocity");
        clear();
    }

    private void portal(PrimedTnt tnt) {
        check(tnt.teleport(new TeleportTransition(level, tnt.position(), tnt.getDeltaMovement(), 0, 0,
            TeleportTransition.DO_NOTHING)) == tnt, "same-level portal flag");
    }

    private void landingAndReload() throws Exception {
        rules.set("hardcodeTNTangle", 0.0);
        rules.set("tntPrimerMomentumRemoved", false);
        var initial = new PrimedTnt(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, null).getDeltaMovement();
        check(initial.x == 0 && initial.z == -0.02 && initial.y == (double)0.2F, "hardcoded angle");
        rules.set("tntPrimerMomentumRemoved", true);
        UUID owner = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            var tnt = add(new PrimedTnt(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, null));
            check(tnt.getDeltaMovement().horizontalDistance() == 0 && tnt.getDeltaMovement().y == (double)0.2F, "momentum");
            tnt.owner = EntityReference.of(owner);
            tnt.explosionPower = 1.25F;
            tnt.isIncendiary = true;
            portal(tnt);
        }
        var first = fixture.getFirst();
        for (int step = 1; step <= 20; step++) {
            for (var tnt : fixture) level.tickNonPassenger(tnt);
            check(first.getFuse() == 80 - step && !first.isRemoved(), "survivor fuse/order");
            if (first.onGround()) break;
            check(fixture.stream().noneMatch(Entity::isRemoved), "merged in flight");
        }
        check(first.onGround() && first.getDeltaMovement().lengthSqr() == 0 && fixture.get(1).isRemoved()
            && fixture.get(2).isRemoved() && fixture.get(2).removeEventCause == EntityRemoveEvent.Cause.MERGE, "three-way landing");
        rules.set("mergeTNT", false);
        first.setFuse(2);
        var bytes = new ByteArrayOutputStream();
        NbtIo.write(save(first), new DataOutputStream(bytes));
        clear();
        var reloaded = load(NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        check(reloaded.getFuse() == 2 && reloaded.owner != null && reloaded.owner.getUUID().equals(owner)
            && save(reloaded).getBooleanOr("Leaves.MergedTntPortal", false), "NBT fuse/owner/portal");
        level.tickNonPassenger(reloaded);
        check(primes == 0 && !reloaded.isRemoved() && reloaded.getFuse() == 1, "premature detonation");
        level.tickNonPassenger(reloaded);
        check(reloaded.removeEventCause == EntityRemoveEvent.Cause.EXPLODE && primes == 1 && primeRadius == 1.25F && primeFire
            && !invalidSource && yields.equals(List.of(0.5F, 0.5F, 0.5F)), "reload while disabled: " + primes + "/" + yields);
        clear();
    }

    private void cancellations() throws Exception {
        rules.set("mergeTNT", true);
        for (boolean plugin : List.of(true, false)) {
            var a = spawn(2);
            var b = spawn(2);
            level.tickNonPassenger(a);
            level.tickNonPassenger(b);
            check(!a.isRemoved() && b.isRemoved() && a.getFuse() == 1, "stationary pair");
            veto = plugin;
            level.getGameRules().set(GameRules.TNT_EXPLODES, plugin, null);
            level.tickNonPassenger(a);
            check(a.isRemoved() && primes == (plugin ? 1 : 0) && !invalidSource && yields.isEmpty(), "prime veto or gamerule");
            clear();
        }
        level.getGameRules().set(GameRules.TNT_EXPLODES, true, null);
    }

    private void bounds() throws Exception {
        var tag = save(spawn(4));
        check(!tag.contains(COUNT), "ordinary TNT wrote a count");
        clear();
        for (int invalid : new int[]{Integer.MIN_VALUE, 0, 129, Integer.MAX_VALUE}) {
            tag.putInt(COUNT, invalid);
            check(!save(load(tag)).contains(COUNT), "invalid count: " + invalid);
            clear();
        }
        tag.putInt(COUNT, 127);
        var stack = load(tag);
        var last = spawn(4);
        var extra = spawn(4);
        level.tickNonPassenger(stack);
        level.tickNonPassenger(last);
        level.tickNonPassenger(extra);
        check(!stack.isRemoved() && last.isRemoved() && !extra.isRemoved() && save(stack).getIntOr(COUNT, 0) == 128
            && !save(extra).contains(COUNT), "overflow must leave a separate entity");
        clear();

        // A donor can itself represent multiple TNT. Switching off must not drop either stack.
        var left = save(spawn(2));
        var right = save(spawn(2));
        clear();
        left.putInt(COUNT, 2);
        right.putInt(COUNT, 3);
        var a = load(left);
        var b = load(right);
        level.tickNonPassenger(a);
        level.tickNonPassenger(b);
        check(b.isRemoved() && save(a).getIntOr(COUNT, 0) == 5, "stack-to-stack transfer");
        rules.set("mergeTNT", false);
        level.tickNonPassenger(a);
        check(a.isRemoved() && primes == 1 && yields.size() == 5 && !invalidSource, "disabled after merge");
    }

    private CompoundTag save(PrimedTnt tnt) {
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        check(tnt.save(out), "entity save");
        return out.buildResult();
    }

    private PrimedTnt load(CompoundTag tag) {
        var tnt = new PrimedTnt(EntityTypes.TNT, level);
        tnt.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        return add(tnt);
    }

    @EventHandler public void onPrime(ExplosionPrimeEvent event) {
        if (fixture.stream().noneMatch(t -> t.getBukkitEntity() == event.getEntity())) return;
        invalidSource |= !event.getEntity().isValid();
        primes++;
        primeRadius = event.getRadius();
        primeFire = event.getFire();
        event.setRadius(2.0F);
        event.setFire(false);
        if (veto) event.setCancelled(true);
    }

    @EventHandler public void onBlast(EntityExplodeEvent event) {
        if (fixture.stream().noneMatch(t -> t.getBukkitEntity() == event.getEntity())) return;
        invalidSource |= !event.getEntity().isValid();
        yields.add(event.getYield()); // With decay enabled, Paper uses 1 / event radius.
        if (yields.size() == 1) event.setCancelled(true); // Veto only this blast, not the following two.
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError("mergeTNT: " + label);
    }
}
