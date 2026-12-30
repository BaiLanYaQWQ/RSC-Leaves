package leavestest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.bukkit.Bukkit;

final class PhaseThreeEnvironmentTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final ServerLevel world = server.overworld();

    PhaseThreeEnvironmentTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && world.isFlat() && Bukkit.getOnlinePlayers().isEmpty(), "isolated environment");
        rules.set("commandScript", "true");
        rules.set("commandScriptACE", "ops");
        var source = server.createCommandSourceStack().withSuppressedOutput();
        var dispatcher = server.getCommands().getDispatcher();
        var pos = new BlockPos(7, 246, 7);
        var far = new BlockPos(12000000, 64, -12000000);
        var chunk = world.getChunkIfLoaded(pos);
        check(chunk != null && world.getChunkIfLoaded(far) == null && world.isEmptyBlock(pos), "environment fixture");
        var original = world.getBlockState(pos);
        var data = world.getWeatherData();
        var weather = world.isThundering() ? "thunder" : world.isRaining() ? "rain" : "clear";
        long day = world.getOverworldClockTime();
        int clear = data.getClearWeatherTime(), rain = data.getRainTime(), thunder = data.getThunderTime();
        var status = chunk.getFullStatus();
        String biome = world.getBiome(pos).unwrapKey().orElseThrow().identifier().toString().replace("minecraft:", "");
        var edge = findEdgeSample();
        try {
            world.setBlock(pos, Blocks.OAK_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (boolean optimize : List.of(false, true)) {
                rules.set("scriptsOptimization", optimize);
                for (String expr : List.of(
                    "weather()=='" + weather + "' && weather('clear')==" + clear,
                    "weather('RAIN')==" + (world.isRaining() ? rain : 0) + " && weather('thunder')==" + (world.isThundering() ? thunder : 0),
                    "day_time()==" + day + " && world_time()==" + world.getGameTime() + " && tick_time()==" + server.getTickCount(),
                    "top('surface',7,246,7)==247 && top('ocean_floor',block(7,246,7))==247",
                    "top('motion',[7,246,7])==247 && top('TERRAIN',7,246,7)==247",
                    "inhabited_time([7,64,7])==" + chunk.getInhabitedTime(),
                    "loaded_status(7,64,7)==" + status.ordinal() + " && loaded_ep(block(7,246,7))==" + status.isOrAfter(FullChunkStatus.ENTITY_TICKING),
                    "loaded_status([12000000,64,-12000000])==0 && !loaded_ep(12000000,64,-12000000)",
                    "biome(7,246,7)=='" + biome + "' && biome(block(7,246,7))==biome([7,246,7])",
                    "length(biome())>1 && biome('minecraft:plains')=='plains' && biome('plains','precipitation')=='rain'",
                    "biome('plains','temperature')==0.8 && biome('plains','humidity')==0.4",
                    "length(biome('plains','tags'))>0 && type(biome('plains','features'))=='list'",
                    "try(biome('leavestest:absent'),'unknown_biome',_)=='leavestest:absent'",
                    "length(block_list())>100 && length(filter(block_list('logs'),_=='oak_log'))==1",
                    "length(block_tags())>10 && length(block_tags('oak_log'))>0 && block_tags(7,246,7,'logs')",
                    "block_tags(block('oak_log'),'minecraft:logs') && !block_tags('stone','logs')",
                    "block_list('leavestest:missing')==null && block_tags('oak_log','leavestest:missing')==null")) {
                    check(dispatcher.execute("script run if(" + expr + ",1,throw('condition'))", source) == 1, expr);
                }
                for (String prop : List.of("fog_color", "sky_color", "water_color", "water_fog_color", "foliage_color")) {
                    check(dispatcher.execute("script run if(type(biome('plains','" + prop + "'))=='number',1,throw('color'))", source) == 1, prop);
                }
                for (String expr : List.of("weather('rain',1000)", "weather('hail')", "day_time(10)", "top('water',7,64,7)",
                    "top('surface',block('stone'))", "top('motion',12000000,64,-12000000)", "biome(12000000,64,-12000000)",
                    "inhabited_time(12000000,64,-12000000)", "biome('plains','bad')", "set_biome(7,64,7,'desert')",
                    "block_tags('stone','BAD TAG')", "block_list('logs',0)", "loaded_status(7,64,7,0)",
                    "biome(" + edge.getX() + "," + edge.getY() + "," + edge.getZ() + ")")) {
                    check(dispatcher.execute("script run " + expr, source) == 0, "accepted " + expr);
                }
                check(world.getChunkIfLoaded(far) == null && world.getChunkIfLoaded(edge.east()) == null, "forced chunk");
                check(data.getClearWeatherTime() == clear && data.getThunderTime() == thunder && data.getRainTime() == rain
                    && world.getOverworldClockTime() == day && world.getBlockState(pos).is(Blocks.OAK_LOG), "environment changed");
            }
        } finally {
            world.setBlock(pos, original, Block.UPDATE_CLIENTS);
            rules.set("scriptsOptimization", true);
        }
        Bukkit.getLogger().info("[PHASE3] PASS Scarpet weather, heights, chunk activity, biome properties, block tags, unloaded border and write rejection");
    }

    // Find a loaded block whose vanilla biome zoom selects a sample just outside the loaded area.
    private BlockPos findEdgeSample() {
        int x = 15;
        while (x < 2048 && world.getChunkIfLoaded(new BlockPos(x + 1, 64, 7)) != null) x += 16;
        check(x < 2048, "no unloaded neighbour");
        var sample = world.getBiome(new BlockPos(7, 64, 7));
        int boundary = x + 1;
        boolean[] beyond = {false};
        var manager = world.getBiomeManager().withDifferentSource((qx, qy, qz) -> {
            beyond[0] = QuartPos.toBlock(qx) == boundary;
            return sample;
        });
        for (int y = 64; y < 128; y++) for (int z = 3; z < 13; z++) {
            var pos = new BlockPos(x, y, z);
            manager.getBiome(pos);
            if (beyond[0]) return pos;
        }
        throw new AssertionError("no cross-chunk biome position");
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
