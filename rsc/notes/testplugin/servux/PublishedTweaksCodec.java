import fi.dy.masa.tweakeroo.network.ServuxTweaksPacket;

import java.io.IOException;

/** Optional real Tweakeroo v2 codec, in a separate process from the server. */
public final class PublishedTweaksCodec {
    public static void main(String[] args) throws IOException {
        int version = ServuxTweaksPacket.PROTOCOL_VERSION;
        switch (args[0]) {
            case "encode" -> {
                PublishedServuxCodec.write("tweaks_data", ServuxTweaksPacket.MetadataRequest(PublishedServuxCodec.version(version)));
                PublishedServuxCodec.write("tweaks_be", ServuxTweaksPacket.BlockEntityRequest(PublishedServuxCodec.BARREL));
                System.out.println("PASS Tweakeroo handshake and block query encoded");
            }
            case "decode" -> {
                var hello = ServuxTweaksPacket.fromPacket(PublishedServuxCodec.read("tweaks_data"));
                PublishedServuxCodec.metadata("tweaks_data", hello.getCompound(), version);
                var reply = ServuxTweaksPacket.fromPacket(PublishedServuxCodec.read("tweaks_be"));
                if (!PublishedServuxCodec.BARREL.equals(reply.getPos())) throw new AssertionError("wrong preview position");
                PublishedServuxCodec.barrel(reply.getCompound());
                System.out.println("PASS Tweakeroo decoded the barrel position and seven gold ingots");
            }
            default -> throw new IllegalArgumentException("Use encode or decode");
        }
    }
}
