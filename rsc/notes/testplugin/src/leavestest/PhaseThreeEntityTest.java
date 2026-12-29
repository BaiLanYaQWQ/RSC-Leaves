package leavestest;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.script.LeavesScriptHost;

import java.util.List;

final class PhaseThreeEntityTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final CommandSourceStack console = server.createCommandSourceStack().withSuppressedOutput();

    PhaseThreeEntityTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        var level = server.overworld();
        check(Bukkit.isPrimaryThread() && level.isFlat() && Bukkit.getOnlinePlayers().isEmpty(), "requires an isolated flat world");
        var far = new BlockPos(12000000, 64, -12000000);
        check(level.getChunkIfLoaded(far) == null, "far chunk already loaded");
        check(level.getChunkIfLoaded(new BlockPos(7, 246, 7)) != null, "fixture chunk missing");
        rules.set("commandScript", "true");
        rules.set("commandScriptACE", "ops");
        var stand = new ArmorStand(level, 7.5, 246, 7.5);
        // LivingEntity assigns a random yaw in its constructor.
        stand.snapTo(7.5, 246, 7.5, 0.0F, 0.0F);
        stand.setCustomName(Component.literal("LeavesFixture"));
        stand.addTag("fixture");
        stand.setNoGravity(true);
        stand.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STONE, 4));
        stand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        var actor = console.withEntity(stand);
        var nether = server.getLevel(Level.NETHER);
        check(nether != null, "test dimension missing");
        var other = console.withLevel(nether);
        var host = new LeavesScriptHost(null);
        try {
            check(level.addFreshEntity(stand), "cannot add fixture");
            String uuid = "'" + stand.getUUID() + "'";
            String id = Integer.toString(stand.getId());
            for (boolean optimize : List.of(true, false)) {
                rules.set("scriptsOptimization", optimize);
                expect(console, "p==null && player()==null && player('Missing_123')==null");
                check(command(actor, "test(p)->p+1; if(test(41)==42 && type(p)=='entity',1,0)") == 1, "shadowed p");
                for (String mode : List.of("all", "*", "survival", "creative", "spectating", "!spectating")) {
                    expect(console, "player('" + mode + "')==[]");
                }
                for (String test : List.of(
                    "type(p)=='entity' && entity_id(" + id + ")==p && entity_id(" + uuid + ")==p",
                    "query(p,'id')==" + id + " && query(p,'uuid')==" + uuid,
                    "query(p,'type')=='armor_stand' && query(p,'dimension')=='overworld'",
                    "query(p,'name')=='LeavesFixture' && query(p,'custom_name')=='LeavesFixture'",
                    "pos(p)==[7.5,246,7.5] && query(p,'pos')==pos(p) && (p~'x')==7.5",
                    "query(p,'location')==[7.5,246,7.5,0,0] && query(p,'facing')=='south'",
                    "query(p,'health')==" + stand.getHealth() + " && query(p,'gamemode')==null && !query(p,'removed')",
                    "query(p,'has_scoreboard_tag','fixture') && !query(p,'gravity') && query(p,'passengers')==[]",
                    "inventory_size(p)==6 && query(p,'holds')==inventory_get('equipment',p,0) && get(p~'holds',1)==4",
                    "get(query(p,'holds','head'),0)=='iron_helmet' && query(p,'holds','offhand')==null",
                    "entity_area('armor_stand',[7.5,246,7.5],[1,1,1])==[p]",
                    "entity_area('living',p,1,1,1)==[p] && entity_area('!living',p,[1,1,1])==[]",
                    "entity_area('armor_stand',block(7,246,7),[1,1,1])==[p]",
                    "entity_area('*',12000000,64,-12000000,1,1,1)==[]")) expect(actor, test);
                expect(other, "entity_id(" + uuid + ")==null && entity_id(" + id + ")==null");
            }
            for (String bad : List.of("query(null,'pos')", "query(p,'unknown')", "query(p,'facing',-7)",
                    "entity_id('bad')", "query(p,'holds','bogus')", "entity_area('*',p,[1,1,129])", "entity_area('*',p,[-1,0,0])",
                    "entity_area('*',[0,0],1,1,1)", "entity_area('unknown_type',p,1,1,1)",
                    "modify(p,'health',0)", "spawn('cow',pos(p))")) {
                check(command(actor, bad) == 0, bad);
            }
            check(level.getChunkIfLoaded(far) == null && stand.isAlive(), "unexpected load or mutation");
            var drop = new ItemEntity(level, 8.5, 246, 7.5, new ItemStack(Items.EMERALD, 5));
            drop.setPickUpDelay(17);
            try {
                check(level.addFreshEntity(drop), "add dropped item");
                expect(console.withEntity(drop), "get(query(p,'item'),0)=='emerald' && query(p,'count')==5"
                    + " && query(p,'pickup_delay')==17 && inventory_size(p)==null && query(p,'holds')==null");
            } finally {
                if (!drop.isRemoved()) drop.discard();
            }
            var frame = new ItemFrame(level, new BlockPos(8, 240, 8), Direction.NORTH);
            try {
                frame.setItem(new ItemStack(Items.DIAMOND), false, false);
                check(level.addFreshEntity(frame), "add item frame");
                expect(console.withEntity(frame), "get(query(p,'item'),2,'id')=='minecraft:diamond' && query(p,'count')==null");
            } finally {
                if (!frame.isRemoved()) frame.discard();
            }
            LeavesScriptHost.execute(actor, () -> host.run("global_saved=p"));
            stand.setPos(8.5, 246, 7.5);
            check(LeavesScriptHost.execute(other, () -> host.run("pos(global_saved)==[8.5,246,7.5]")).getBoolean(), "live handle");
            stand.discard();
            check(LeavesScriptHost.execute(console, () -> host.run("query(global_saved,'removed') && pos(global_saved)==null"
                + " && query(global_saved,'health')==null && entity_id(" + uuid + ")==null")).getBoolean(), "stale handle");
        } finally {
            if (!stand.isRemoved()) stand.discard();
            rules.set("scriptsOptimization", true);
        }
        Bukkit.getLogger().info("[PHASE3] PASS Scarpet player modes, entity identity, live and retired handles, equipment, drops and bounded loaded area");
    }

    private void expect(CommandSourceStack source, String condition) throws Exception {
        check(command(source, "if(" + condition + ",1,throw('condition'))") == 1, condition);
    }

    private int command(CommandSourceStack source, String code) throws Exception {
        return server.getCommands().getDispatcher().execute("script run " + code, source);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError("Scarpet entity: " + message);
    }
}
