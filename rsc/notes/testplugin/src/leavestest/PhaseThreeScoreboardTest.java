package leavestest;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.TeamColor;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.bukkit.Bukkit;

import java.util.List;
import java.util.Optional;

final class PhaseThreeScoreboardTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();

    PhaseThreeScoreboardTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && server.overworld().isFlat() && Bukkit.getOnlinePlayers().isEmpty(), "requires isolated server");
        rules.set("commandScript", "true");
        rules.set("commandScriptACE", "ops");
        var board = server.getScoreboard();
        var bars = server.getCustomBossEvents();
        var id = Identifier.parse("leavestest:sc120");
        var absentBar = Identifier.parse("leavestest:empty120");
        var oldSlot = board.getDisplayObjective(DisplaySlot.SIDEBAR);
        check(board.getObjective("sc120") == null && board.getPlayerTeam("sc120") == null
            && bars.get(id) == null && bars.get(absentBar) == null, "occupied scoreboard fixture");
        var stand = new ArmorStand(server.overworld(), 7.5, 246, 7.5);
        var source = server.createCommandSourceStack().withSuppressedOutput().withEntity(stand);
        var objective = board.addObjective("sc120", ObjectiveCriteria.DUMMY, Component.literal("Scarpet score"),
            ObjectiveCriteria.RenderType.INTEGER, false, null);
        try {
            check(server.overworld().addFreshEntity(stand), "add stand");
            board.setDisplayObjective(DisplaySlot.SIDEBAR, objective);
            board.getOrCreatePlayerScore(stand, objective).set(42);
            board.getOrCreatePlayerScore(ScoreHolder.forNameOnly("#test"), objective).set(-7);
            var team = board.addPlayerTeam("sc120");
            board.addPlayerToTeam(stand.getScoreboardName(), team);
            team.setPlayerPrefix(Component.literal("[Test]"));
            team.setAllowFriendlyFire(false);
            var bar = bars.create(server.overworld().getRandom(), id, Component.literal("Scarpet bar"));
            bar.setMax(64);
            bar.setValue(19);
            bar.setVisible(false);
            var dispatcher = server.getCommands().getDispatcher();
            for (boolean optimize : List.of(false, true)) {
                rules.set("scriptsOptimization", optimize);
                team.setColor(Optional.empty());
                check(dispatcher.execute("script run if(team_property('sc120','color')==null,1,throw('color'))", source) == 1, "unset color");
                team.setColor(Optional.of(TeamColor.GOLD));
                for (var code : List.of(
                    "length(filter(scoreboard(),_=='sc120'))==1 && length(scoreboard('sc120'))==2",
                    "scoreboard('sc120',p)==42 && scoreboard('sc120','#test')==-7 && scoreboard('sc120','#no')==null",
                    "scoreboard_property('sc120','criterion')=='dummy' && scoreboard_property('sc120','render_type')=='integer'",
                    "scoreboard_property('sc120','display_name')=='Scarpet score' && scoreboard_property('sc120','display_slot')==['sidebar']",
                    "length(filter(team_list(),_=='sc120'))==1 && team_list('sc120')==[p~'uuid'] && query(p,'team')=='sc120'",
                    "team_property('sc120','color')=='gold' && !team_property('sc120','friendlyFire') && team_property('sc120','prefix')=='[Test]'",
                    "team_property('sc120','collisionRule')=='always' && team_property('sc120','nametagVisibility')=='always'",
                    "length(filter(bossbar(),_=='leavestest:sc120'))==1 && bossbar('leavestest:sc120','players')==[]",
                    "bossbar('leavestest:sc120','value')==19 && bossbar('leavestest:sc120','max')==64",
                    "!bossbar('leavestest:sc120','visible') && bossbar('leavestest:sc120','name')=='Scarpet bar'",
                    "bossbar('leavestest:empty120','value')==null && team_list('empty120')==null && scoreboard('empty120')==null")) {
                    check(dispatcher.execute("script run if(" + code + ",1,throw('condition'))", source) == 1, code);
                }
                for (var code : List.of("scoreboard('sc120',p,7)", "scoreboard('sc120',p,null)", "scoreboard_remove('sc120')",
                    "scoreboard_property('sc120','display_name','x')", "scoreboard_property('sc120','bad')", "team_remove('sc120')",
                    "team_property('sc120','friendlyFire',true)", "team_list('sc120',1)", "bossbar('leavestest:empty120')",
                    "bossbar('leavestest:sc120','remove')", "bossbar('leavestest:sc120','value',1)", "bossbar('BAD ID','name')")) {
                    check(dispatcher.execute("script run " + code, source) == 0, "accepted " + code);
                }
                check(board.listPlayerScores(objective).size() == 2 && board.getPlayerScoreInfo(stand, objective).value() == 42
                    && !team.isAllowFriendlyFire() && bars.get(id) == bar && bar.value() == 19 && bars.get(absentBar) == null, "mutation");
            }
        } finally {
            board.setDisplayObjective(DisplaySlot.SIDEBAR, oldSlot);
            if (board.getObjective("sc120") == objective) board.removeObjective(objective);
            if (board.getPlayerTeam("sc120") != null) board.removePlayerTeam(board.getPlayerTeam("sc120"));
            for (var key : List.of(id, absentBar)) if (bars.get(key) != null) bars.remove(bars.get(key));
            if (!stand.isRemoved()) stand.discard();
            rules.set("scriptsOptimization", true);
        }
        Bukkit.getLogger().info("[PHASE3] PASS Scarpet scoreboard, teams, boss bars, missing values and write rejection");
    }

    private static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
}
