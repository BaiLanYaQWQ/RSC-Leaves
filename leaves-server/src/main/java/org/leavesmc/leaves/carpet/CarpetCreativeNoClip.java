package org.leavesmc.leaves.carpet;

import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;

/** Use the shared Leaves toggle only while a creative player is flying. */
public final class CarpetCreativeNoClip {
    private CarpetCreativeNoClip() {}

    public static boolean active(@Nullable Player player) {
        return LeavesConfig.modify.creativeNoClip && player != null && player.isCreative() && player.getAbilities().flying;
    }
}
