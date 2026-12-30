// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script;

import net.minecraft.resources.Identifier;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.ScoreHolder;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import org.leavesmc.leaves.carpet.script.value.BooleanValue;
import org.leavesmc.leaves.carpet.script.value.EntityValue;
import org.leavesmc.leaves.carpet.script.value.ListValue;
import org.leavesmc.leaves.carpet.script.value.NumericValue;
import org.leavesmc.leaves.carpet.script.value.StringValue;
import org.leavesmc.leaves.carpet.script.value.Value;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.leavesmc.leaves.carpet.script.LeavesScriptHost.source;

/** Read the main server scoreboard and command boss bars. Do not create missing scores or expose mutable handles. */
final class ScoreboardAccess {
    private ScoreboardAccess() {}

    static void apply(Expression expression) {
        expression.addContextFunction("scoreboard", -1, (c, t, args) -> {
            if (args.size() > 2) throw new InternalExpressionException("'scoreboard' only supports reading scores");
            var board = source().getServer().getScoreboard();
            if (args.isEmpty()) return names(board.getObjectiveNames().stream());
            var objective = board.getObjective(args.getFirst().getString());
            if (objective == null) return Value.NULL;
            if (args.size() == 1) return names(board.listPlayerScores(objective).stream().map(entry -> entry.owner()));
            Value key = args.get(1);
            ScoreHolder holder = key instanceof EntityValue entity ? entity.resolve() : ScoreHolder.forNameOnly(key.getString());
            if (holder == null) return Value.NULL;
            var score = board.getPlayerScoreInfo(holder, objective);
            return score == null ? Value.NULL : NumericValue.of(score.value());
        });
        expression.addContextFunction("scoreboard_property", 2, (c, t, args) -> {
            var board = source().getServer().getScoreboard();
            var objective = board.getObjective(args.getFirst().getString());
            if (objective == null) return Value.NULL;
            String property = args.get(1).getString();
            return switch (property) {
                case "criterion" -> StringValue.of(objective.getCriteria().getName());
                case "display_name" -> StringValue.of(objective.getDisplayName().getString());
                case "display_slot" -> names(Arrays.stream(DisplaySlot.values())
                    .filter(slot -> board.getDisplayObjective(slot) == objective).map(DisplaySlot::getSerializedName));
                case "render_type" -> StringValue.of(objective.getRenderType().getId());
                default -> throw new InternalExpressionException("Unknown scoreboard property: " + property);
            };
        });
        expression.addContextFunction("team_list", -1, (c, t, args) -> {
            if (args.size() > 1) throw new InternalExpressionException("'team_list' takes at most one team");
            var board = source().getServer().getScoreboard();
            if (args.isEmpty()) return names(board.getTeamNames().stream());
            var team = board.getPlayerTeam(args.getFirst().getString());
            return team == null ? Value.NULL : names(team.getPlayers().stream());
        });
        expression.addContextFunction("team_property", 2, (c, t, args) -> {
            var team = source().getServer().getScoreboard().getPlayerTeam(args.getFirst().getString());
            if (team == null) return Value.NULL;
            String property = args.get(1).getString();
            return switch (property) {
                case "collisionRule" -> StringValue.of(team.getCollisionRule().name);
                case "color" -> team.getColor().map(color -> StringValue.of(color.getSerializedName())).orElse(Value.NULL);
                case "deathMessageVisibility" -> StringValue.of(team.getDeathMessageVisibility().name);
                case "displayName" -> StringValue.of(team.getDisplayName().getString());
                case "friendlyFire" -> BooleanValue.of(team.isAllowFriendlyFire());
                case "nametagVisibility" -> StringValue.of(team.getNameTagVisibility().name);
                case "prefix" -> StringValue.of(team.getPlayerPrefix().getString());
                case "seeFriendlyInvisibles" -> BooleanValue.of(team.canSeeFriendlyInvisibles());
                case "suffix" -> StringValue.of(team.getPlayerSuffix().getString());
                default -> throw new InternalExpressionException("Unknown team property: " + property);
            };
        });
        expression.addContextFunction("bossbar", -1, (c, t, args) -> bossbar(args));
    }

    private static Value names(Stream<String> stream) {
        return ListValue.wrap(stream.map(name -> {
            ExecutionBudget.step();
            return StringValue.of(name);
        }));
    }

    private static Value bossbar(List<Value> args) {
        var bars = source().getServer().getCustomBossEvents();
        if (args.isEmpty()) return names(bars.getEvents().stream().map(bar -> bar.customId().toString()));
        // In upstream Scarpet the one-argument form creates a bar.
        if (args.size() != 2) throw new InternalExpressionException("'bossbar' supports only listing bars and reading a property");
        var id = Identifier.tryParse(args.getFirst().getString());
        if (id == null) throw new InternalExpressionException("Invalid bossbar identifier");
        String property = args.get(1).getString();
        if (property.equals("remove") || property.equals("add_player")) {
            throw new InternalExpressionException("Cannot modify a bossbar");
        }
        var bar = bars.get(id);
        if (bar == null) return Value.NULL;
        return switch (property) {
            case "name" -> StringValue.of(bar.getName().getString());
            case "color" -> StringValue.of(bar.getColor().getName());
            case "style" -> StringValue.of(bar.getOverlay().getName());
            case "max" -> NumericValue.of(bar.max());
            case "value" -> NumericValue.of(bar.value());
            case "visible" -> BooleanValue.of(bar.isVisible());
            case "players" -> ListValue.wrap(bar.getPlayers().stream().map(player -> {
                ExecutionBudget.step();
                return EntityValue.of(player);
            }));
            default -> throw new InternalExpressionException("Unknown bossbar property: " + property);
        };
    }
}
