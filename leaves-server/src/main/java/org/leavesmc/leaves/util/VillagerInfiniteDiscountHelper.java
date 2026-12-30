package org.leavesmc.leaves.util;

import net.minecraft.world.entity.ai.gossip.GossipType;

public class VillagerInfiniteDiscountHelper {

    private static boolean leavesEnabled;
    private static boolean carpetEnabled;

    public static synchronized void doVillagerInfiniteDiscount(boolean value) {
        leavesEnabled = value;
        apply();
    }

    public static synchronized void carpet(boolean value) {
        carpetEnabled = value;
        apply();
    }

    private static void apply() {
        if (leavesEnabled || carpetEnabled) {
            GossipType.MAJOR_POSITIVE.max = 100;
            GossipType.MAJOR_POSITIVE.decayPerTransfer = 100;
            GossipType.MINOR_POSITIVE.max = 200;
        } else {
            GossipType.MAJOR_POSITIVE.max = 20;
            GossipType.MAJOR_POSITIVE.decayPerTransfer = 20;
            GossipType.MINOR_POSITIVE.max = 25;
        }
    }
}
