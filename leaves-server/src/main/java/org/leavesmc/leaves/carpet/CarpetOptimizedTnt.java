package org.leavesmc.leaves.carpet;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;

/** Carpet's block rays only. World, entity and resistance caches belong to each ServerExplosion. */
public final class CarpetOptimizedTnt {
    private CarpetOptimizedTnt() {}

    /** Negative means roll normally. The range replaces nextFloat(), not the radius or the final power. */
    public static float fixedPower(float radius, double range) {
        if (!(range >= 0.0D && range <= Float.MAX_VALUE) || !Float.isFinite(radius) || radius < 0) return -1.0F;
        float power = radius * (0.7F + (float) range * 0.6F);
        // A finite double can overflow the product or make subtracting 0.22500001F ineffective.
        // Don't let a rule amplify beyond the maximum vanilla TNT (NBT power 128) envelope.
        // A plugin that already supplies a larger radius retains its normal power envelope.
        float limit = Math.max(128.0F, radius) * (0.7F + 0.6F);
        return power <= limit && power - 0.22500001F < power ? power : -1.0F;
    }

    /** Caller owns the table. The face order assigns the world's random draws to specific directions. */
    public static double[] createRays() {
        var rays = new DoubleArrayList(3 * (16 * 16 * 16 - 14 * 14 * 14));
        for (int y = 0; y <= 15; y += 15) {
            for (int z = 0; z <= 15; z++) {
                for (int x = 0; x <= 15; x++) addRay(rays, x, y, z);
            }
        }
        for (int x = 0; x <= 15; x += 15) {
            for (int z = 0; z <= 15; z++) {
                for (int y = 1; y < 15; y++) addRay(rays, x, y, z);
            }
        }
        for (int z = 0; z <= 15; z += 15) {
            for (int x = 1; x < 15; x++) {
                for (int y = 1; y < 15; y++) addRay(rays, x, y, z);
            }
        }
        return rays.toDoubleArray();
    }

    private static void addRay(DoubleArrayList rays, int x, int y, int z) {
        double dx = x / 15.0D * 2.0D - 1.0D;
        double dy = y / 15.0D * 2.0D - 1.0D;
        double dz = z / 15.0D * 2.0D - 1.0D;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        rays.add(dx / length * 0.3D);
        rays.add(dy / length * 0.3D);
        rays.add(dz / length * 0.3D);
    }
}
