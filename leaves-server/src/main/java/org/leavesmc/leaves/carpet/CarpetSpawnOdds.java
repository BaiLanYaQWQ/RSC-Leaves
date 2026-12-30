// SPDX-License-Identifier: LGPL-3.0-or-later
// Adapted from Carpet TIS Addition and Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.concurrent.ThreadLocalRandom;

/** Evaluate vanilla's random roll first to keep the world's RNG sequence intact. */
public final class CarpetSpawnOdds {
    private CarpetSpawnOdds() {}

    private static boolean decide(double chance, boolean vanilla) {
        return chance < 0 ? vanilla : chance > 0 && ThreadLocalRandom.current().nextFloat() <= chance;
    }

    public static boolean baby(boolean vanilla) {
        return decide(GeneralCompatConfig.spawnBabyProbably, vanilla);
    }

    public static boolean jockey(boolean vanilla) {
        return decide(GeneralCompatConfig.spawnJockeyProbably, vanilla);
    }

    public static boolean leader(boolean vanilla) {
        return decide(GeneralCompatConfig.spawnLeaderZombieProbably, vanilla);
    }

    /** Both branches refer to one decision, with a 1:3 piglin to baby strider ratio. */
    public static StriderRider strider() {
        double chance = GeneralCompatConfig.spawnJockeyProbably;
        if (chance < 0) return StriderRider.VANILLA;
        if (!decide(chance, false)) return StriderRider.NONE;
        return ThreadLocalRandom.current().nextInt(4) == 0 ? StriderRider.PIGLIN : StriderRider.BABY;
    }

    public enum StriderRider {
        VANILLA, NONE, PIGLIN, BABY;

        public boolean piglin(boolean vanilla) {
            return this == VANILLA ? vanilla : this == PIGLIN;
        }

        public boolean baby(boolean vanilla) {
            return this == VANILLA ? vanilla : this == BABY;
        }
    }
}
