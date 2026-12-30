package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Runs in the disposable server, never on the manual server or on pre-existing scripts. */
final class PhaseThreeScriptTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final CommandSourceStack console = server.createCommandSourceStack().withSuppressedOutput();
    private final List<Path> created = new ArrayList<>();

    PhaseThreeScriptTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && server.overworld().isFlat() && Bukkit.getOnlinePlayers().isEmpty(), "not an isolated fixture");
        Path directory = server.getWorldPath(LevelResource.ROOT).resolve("scripts");
        boolean makeDirectory = !Files.exists(directory, LinkOption.NOFOLLOW_LINKS);
        if (makeDirectory) Files.createDirectory(directory);
        check(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS), "scripts must not be a symlink");
        String app = "leavestest_" + Long.toUnsignedString(System.nanoTime());
        try {
            rules.set("commandScript", "true");
            rules.set("commandScriptACE", "0");
            var guest = console.withPermission(PermissionSet.NO_PERMISSIONS);
            check(command(guest, "list") == 1, "ordinary list");
            for (String cmd : List.of("run 1", "load test", "load_app test", "invoke hello", "in test run 1", "unload test")) denied(guest, cmd);
            rules.set("commandScriptACE", "4");
            denied(console.withPermission(LevelBasedPermissionSet.GAMEMASTER), "run 1");
            rules.set("commandScriptACE", "ops");
            rules.set("commandScript", "false");
            denied(console, "list");
            rules.set("commandScript", "true");
            for (boolean optimize : List.of(true, false)) {
                rules.set("scriptsOptimization", optimize);
                var at = console.withPosition(new Vec3(-7.5, -60, 9.5));
                check(command(at, "run coords(x,y,z)->[x,y,z]; if(coords(2,3,5)==[2,3,5] && [x,y,z]==[-7.5,-60,9.5],1,throw('binding'))") == 1,
                    "coordinate parameters must shadow the command position, optimization=" + optimize);
                check(command(at, "run x+=1; y=2; z=3; if([x,y,z]==[-6.5,2,3],1,throw('assign'))") == 1, "local coordinate assignment");
                check(command(at, "run if([x,y,z]==[-7.5,-60,9.5],1,throw('leak'))") == 1, "fresh command coordinates");
                expect(0, "run invalid_arg(7)->7");
                expect(1, "run if(reduce(range(10),_a+_,0)==45,1,throw('reduce'))");
                expect(1, "run if(map(filter(range(5),_%2==0),_*_)==[0,4,16],1,throw('map'))");
                expect(1, "run if(tick_time()>=0 && world_time()>=0 && day_time()>=0,1,throw('clock'))");
            }
            rules.set("scriptsOptimization", true);
            rules.set("scriptsDebugging", true);
            expect(1, "run 1+2*3");
            rules.set("scriptsDebugging", false);
            for (String bad : List.of("1+", "loop(999999999,_)", "'x'*999999999", "join('x'*1024,range(1000))",
                 "run('list')", "day_time(1)", "task(1)", "write_file('bad','text','bad')", "import('../bad')")) expect(0, "run " + bad);
            expect(1, "run 2+2");
            Path lib = create(directory.resolve(app + "lib.scl"));
            Files.writeString(lib, "twice(x) -> x*2; whereami() -> current_dimension();");
            Path file = create(directory.resolve(app + ".sc"));
            Files.writeString(file, "// Scarpet test\nimport('" + app + "lib','twice','whereami'); global_count=2;\n"
                + "increase(y) -> (global_count+=twice(y);global_count);\n"
                + "_hidden() -> 77; echo(s) -> if(s=='hello world',1,throw('quote'));\n");
            expect(1, "load_app " + app);
            String in = "in " + app + " ";
            worldQueries(in);
            expect(1, in + "invoke increase 5");
            expect(1, in + "invoke echo \"hello world\"");
            expect(0, in + "invoke _hidden");
            expect(0, "invoke increase 3");
            Files.writeString(file, "1+");
            expect(0, "load " + app);
            expect(1, in + "run if(global_count==12,1,throw('lost state'))");
            Files.writeString(file, "newfunc() -> 33;");
            expect(1, "load " + app);
            expect(0, in + "invoke increase 1");
            expect(1, in + "invoke newfunc");
            expect(1, "unload " + app);
            expect(0, in + "run 3");
            Path link = directory.resolve(app + "link.sc");
            created.add(Files.createSymbolicLink(link, file.getFileName()));
            expect(0, "load " + app + "link");
            Files.writeString(file, "1".repeat(65537));
            expect(0, "load " + app);
            for (String key : List.of("fakePlayerNamePrefix", "fakePlayerNameSuffix", "tntRandomRange")) {
                try {
                    CarpetRuleRegistry.get(key).parse(key.startsWith("fake") ? "bad name" : "1e90");
                    throw new AssertionError("accepted invalid " + key);
                } catch (IllegalArgumentException expected) { /* validated at command and YAML boundaries */ }
            }
        } finally {
            for (Path file : created.reversed()) Files.deleteIfExists(file);
            if (makeDirectory) Files.delete(directory);
        }
        Bukkit.getLogger().info("[PHASE3] PASS Scarpet coordinate bindings, run, optimizer, clocks, limits, ACE, local app/library, invoke, reload rollback and unload");
    }

    private void worldQueries(String in) throws Exception {
        var level = server.overworld();
        var pos = new BlockPos(7, 246, 7);
        var far = new BlockPos(12000000, 64, -12000000);
        var original = level.getBlockStateIfLoaded(pos);
        check(original != null && original.isAir(), "expected empty loaded test position");
        check(level.getChunkIfLoaded(far) == null, "expected unloaded far chunk");
        var nether = server.getLevel(Level.NETHER);
        check(nether != null, "test dimension missing");
        var other = console.withLevel(nether);
        String run = in + "run ";
        try {
            level.setBlock(pos, Blocks.OAK_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
            // StarLight may publish the opaque block after we have built the list of expressions.
            // Sample both the native and script readings after the same finite batch completes.
            var chunks = level.getChunkSource();
            var queue = chunks.getLightEngine().starlight$getLightEngine().getServerLightQueue();
            check(queue != null && !queue.carpetPaused(), "world query lighting must be active");
            int initialSky = level.getBrightness(LightLayer.SKY, pos);
            var ready = queue.carpetSnapshotPendingTasks();
            long deadline = System.nanoTime() + 5_000_000_000L;
            chunks.mainThreadProcessor.managedBlock(() -> ready.getAsBoolean() || System.nanoTime() >= deadline);
            check(ready.getAsBoolean(), "pending light did not settle");
            int sky = level.getBrightness(LightLayer.SKY, pos);
            int above = level.getBrightness(LightLayer.SKY, pos.above());
            check(sky == 0 && above == 15, "log sky light before=" + initialSky + " after=" + sky + " above=" + above);
            expect(1, run + "global_log=block([7,246,7]); if(type(global_log)=='block' && global_log=='oak_log',1,throw('log'))");
            for (boolean optimize : List.of(false, true)) {
                rules.set("scriptsOptimization", optimize);
                for (String condition : List.of(
                    "whereami()=='overworld' && view_distance()==" + server.getPlayerList().getViewDistance(),
                    "loaded(7,246,7) && loaded(global_log) && !loaded([12000000,64,-12000000])",
                    "pos(global_log)==[7,246,7] && pos_offset(global_log,'north',2)==[7,246,5]",
                    "pos_offset([-0.5,0,-2.5],'x')==[0,0,-3] && pos_offset(1,2,3,'up',-3)==[1,-1,3]",
                    "block_state(7,246,7,'axis')=='y' && get(block_state(global_log),'axis')=='y'",
                    "block_state('minecraft:oak_log[axis=z]','axis')=='z' && block_state(global_log,'lit')==null",
                    "try(block('leaves:no_such_block'),'unknown_block',_)=='leaves:no_such_block'",
                    "air(7,247,7) && !air(global_log) && !transparent(global_log) && flammable(global_log)",
                    "liquid(block('water')) && blocks_movement(global_log) && !ticks_randomly(global_log)",
                    "hardness(global_log)==2 && blast_resistance(global_log)==2 && emitted_light(block('glowstone'))==15",
                    "block_light(global_log)==" + level.getBrightness(LightLayer.BLOCK, pos)
                        + " && sky_light(7,246,7)==" + level.getBrightness(LightLayer.SKY, pos),
                    "sky_light(global_log)==0 && sky_light(7,247,7)==15",
                    "light([7,246,7])==max(block_light(global_log),sky_light(global_log))",
                    "effective_light(global_log)==" + level.getMaxLocalRawBrightness(pos)
                        + " && see_sky(global_log)==" + level.canSeeSky(pos) + " && brightness(global_log)>=0")) {
                    expect(1, run + "if(" + condition + ",1,throw('condition'))");
                }
                check(command(other, run + "if(whereami()=='the_nether',1,throw('dimension'))") == 1, "library dimension");
                blockIterators(run, other);
                check(command(other, run + "light(global_log)") == 0, "cross-dimension live query");
            }
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            expect(1, run + "if(global_log=='oak_log' && block(pos(global_log))=='stone',1,throw('snapshot'))");
            for (String bad : List.of("pos(block('stone'))", "block('stone{}')", "block('oak_log[axis=bad]')",
                    "block([])", "block(1,2)", "block(7,246,7,4)", "block(7,5000,7)", "block(4294967303,246,7)",
                    "pos_offset([1,2,3],'sideways')", "light(block('stone'))", "block(12000000,64,-12000000)",
                    "sky_light(12000000,64,-12000000)", "set(7,246,7,'air')")) expect(0, run + bad);
            check(level.getChunkIfLoaded(far) == null && level.getBlockState(pos).is(Blocks.STONE), "unexpected load or write");
            Bukkit.getLogger().info("[PHASE3] PASS Scarpet sky light at log immediate=" + initialSky + " settled=" + sky + " above=" + above);
        } finally {
            level.setBlock(pos, original, Block.UPDATE_CLIENTS);
        }
        Bukkit.getLogger().info("[PHASE3] PASS Scarpet block iterators, nested scans, snapshots, properties, positions, light, invoker dimension, invalid and unloaded targets");
    }


    private void blockIterators(String run, CommandSourceStack other) throws Exception {
        for (String condition : List.of(
                "map(neighbours(global_log),pos(_))==[[7,247,7],[7,245,7],[7,246,6],[7,246,8],[8,246,7],[6,246,7]]",
                "length(map(rect(7,246,7),_))==27",
                "map(rect(global_log,[0,0,0],1,0,1),pos(_))==[[7,246,7],[8,246,7],[7,246,8],[8,246,8]]",
                "map(rect([7,246,7],[-1.9,0,0]),_=='oak_log')==[false,true,false]",
                "length(map(rect(global_log,block(8,246,7)),_))==3",
                "map(diamond(7,246,7),pos(_))==[[7,245,7],[7,246,7],[6,246,7],[7,246,6],[8,246,7],[7,246,8],[7,247,7]]",
                "map(diamond(global_log,1),pos(_))==[[7,246,7],[6,246,7],[7,246,8],[8,246,7],[7,246,6]]",
                "map(diamond([7,246,7],0,1),pos(_))==[[7,245,7],[7,246,7],[7,247,7]]",
                "length(map(diamond([7,246,7],2,1),_))==15",
                "scan([7,246,7],[1,0,1],_=='oak_log')==1",
                "scan(7,246,7,1,0,1,pos(_)==[_x,_y,_z])==9",
                "scan(global_log,[0,0,0],1,0,1,air(_))==3",
                "volume([8,246,8],[6,246,6],air(_))==8",
                "volume(8,246,8,global_log,if(_z==8,break(),true))==1",
                "scan(global_log,[1,0,0],if(_x==7,continue(),continue(true)))==2",
                "scan(global_log,[1,0,0],volume(global_log,global_log,_=='oak_log')==1 && pos(_)==[_x,_y,_z])==3",
                "scan(global_log,[1,0,0],(try(volume([9,245,8],[9,245,8],throw(1)));pos(_)==[_x,_y,_z] && _y==246))==3",
                "map([3,5],(scan(global_log,[1,0,0],true);_))==[3,5]",
                "pos(first(rect(global_log,[0,0,0],[12000000,0,0]),true))==[7,246,7]")) {
            expect(1, run + "if(" + condition + ",1,throw('iterator'))");
        }
        expect(1, run + "global_area=rect(global_log,[1,0,0]); global_ring=diamond(global_log,1); 1");
        for (String name : List.of("global_area", "global_ring")) {
            check(command(other, run + "map(" + name + ",pos(_))") == 0, "iterator crossed dimensions");
            expect(1, run + "if(length(map(" + name + ",_))==length(map(" + name + ",_)),1,throw('reset'))");
        }
        for (String bad : List.of("rect(block('stone'))", "rect(global_log,1,2)", "rect(global_log,[0,0,0],[1,1,1],1)",
                "rect(global_log,[0,5000,0])", "rect(global_log,[4294967296,0,0])", "diamond(global_log,-1)",
                "diamond(global_log,1,-1)", "neighbours(7,319,7)", "neighbours(12000000,64,-12000000)",
                "map(rect([12000000,64,-12000000]),_)", "map(diamond([12000000,64,-12000000],1),_)",
                "volume([12000000,64,-12000000],global_log,true)", "scan([12000000,64,-12000000],[0,0,0],true)",
                "scan(global_log,true)", "volume(global_log,global_log,2,true)")) {
            expect(0, run + bad);
        }
    }

    private Path create(Path file) throws Exception {
        created.add(Files.createFile(file));
        return file;
    }

    private int command(CommandSourceStack source, String tail) throws CommandSyntaxException {
        return server.getCommands().getDispatcher().execute("script " + tail, source);
    }

    private void denied(CommandSourceStack source, String tail) throws Exception {
        try {
            command(source, tail);
            throw new AssertionError("unexpected access: " + tail);
        } catch (CommandSyntaxException expected) { /* Brigadier hides denied nodes */ }
    }

    private void expect(int expected, String tail) throws Exception {
        check(command(console, tail) == expected, tail);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError("Scarpet: " + message);
    }
}
