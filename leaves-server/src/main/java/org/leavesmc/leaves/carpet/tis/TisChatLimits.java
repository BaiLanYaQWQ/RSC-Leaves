package org.leavesmc.leaves.carpet.tis;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Resolve the live rule when a packet is processed, not when packet types are initialized. */
public final class TisChatLimits {
    private TisChatLimits() {}

    public static int limit(int vanilla) {
        return GeneralCompatConfig.chatMessageLengthLimitUnlocked ? Math.max(32000, vanilla) : vanilla;
    }

    public static StreamCodec<ByteBuf, String> codec(int vanilla) {
        var standard = ByteBufCodecs.stringUtf8(vanilla);
        var extended = ByteBufCodecs.stringUtf8(Math.max(32000, vanilla));
        return new StreamCodec<>() {
            private StreamCodec<ByteBuf, String> current() {
                return GeneralCompatConfig.chatMessageLengthLimitUnlocked ? extended : standard;
            }

            @Override
            public String decode(ByteBuf input) {
                return current().decode(input);
            }

            @Override
            public void encode(ByteBuf output, String value) {
                current().encode(output, value);
            }
        };
    }
}
