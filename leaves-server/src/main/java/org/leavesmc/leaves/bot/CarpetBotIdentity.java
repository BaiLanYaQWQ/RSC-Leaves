package org.leavesmc.leaves.bot;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.TeamColor;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** AMS identity rules. A bot never loads a human's player data, including in offline UUID mode. */
public final class CarpetBotIdentity {
    private final MinecraftServer server;
    private String current = "false";
    private PlayerTeam created;
    private record Membership(PlayerTeam team, PlayerTeam previous) {}
    private final Map<String, Membership> members = new HashMap<>();

    CarpetBotIdentity(MinecraftServer server) {
        this.server = server;
    }

    public static UUID id(String name) {
        return GeneralCompatConfig.fakePlayerUseOfflinePlayerUUID ? UUIDUtil.createOfflinePlayerUUID(name) : BotUtil.getBotUUID(name);
    }

    public static boolean allowed(CommandSourceStack source, String name) {
        var list = source.getServer().getPlayerList();
        var id = id(name);
        if (list.getPlayer(id) != null) return false;
        var offline = NameAndId.createOffline(name);
        var known = source.getServer().services().nameToIdCache().getIfCached(name);
        var bans = list.getBans();
        if (bans.isBanned(offline) || bans.isBanned(new NameAndId(id, name)) || known != null && bans.isBanned(known)) return false;
        for (var ban : bans.getEntries()) {
            var user = ban.getUser();
            if (user != null && name.equalsIgnoreCase(user.name()) && bans.get(user) != null) return false;
        }
        if (!Commands.LEVEL_GAMEMASTERS.check(source.permissions())) {
            // An offline UUID must never grant the command sender access to an operator's authority.
            if (list.isOp(new NameAndId(id, name))) return false;
            if (list.isUsingWhitelist() || GeneralCompatConfig.onlyOpCanSpawnRealPlayerInWhitelist) {
                for (var entry : list.getWhiteList().getEntries()) {
                    var user = entry.getUser();
                    if (user != null && (name.equalsIgnoreCase(user.name()) || user.id().equals(id)
                            || known != null && user.id().equals(known.id()))) return false;
                }
            }
        }
        return true;
    }

    public static void announce(CommandSourceStack source, ServerBot actor) {
        if (!GeneralCompatConfig.displayPlayerSummoner) return;
        var hover = Component.literal(actor.level().dimension().identifier() + ": " + actor.blockPosition().toShortString());
        var message = Component.literal("Summoner: " + source.getTextName())
            .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(true).withHoverEvent(new HoverEvent.ShowText(hover)));
        source.getServer().getPlayerList().broadcastSystemMessage(message, false);
    }

    void refresh(List<ServerBot> bots) {
        String requested = GeneralCompatConfig.fancyFakePlayerName;
        if (requested.equals(this.current)) return;
        var board = server.getScoreboard();
        for (String name : List.copyOf(members.keySet())) restore(board, name);
        // A team that existed before Carpet or gained other members belongs to the server.
        if (created != null && board.getPlayerTeam(created.getName()) == created && created.getPlayers().isEmpty()) {
            board.removePlayerTeam(created);
        }
        this.created = null;
        this.current = requested;
        if (!"false".equals(requested)) {
            for (var bot : bots) if (bot.isCarpetBot()) join(bot);
        }
    }

    void join(ServerBot bot) {
        if (bot.isCarpetShadow()) return;
        String name = bot.getScoreboardName();
        if ("false".equals(current) || members.containsKey(name)) return;
        var board = server.getScoreboard();
        PlayerTeam team = board.getPlayerTeam(current);
        if (team == null) {
            team = board.addPlayerTeam(current);
            team.setPlayerPrefix(Component.literal("[" + current + "] ").withStyle(ChatFormatting.BOLD));
            team.setColor(Optional.of(TeamColor.DARK_GREEN));
            this.created = team;
        }
        PlayerTeam previous = board.getPlayersTeam(name);
        if (team != previous && board.addPlayerToTeam(name, team)) {
            members.put(name, new Membership(team, previous));
        }
    }

    void leave(ServerBot bot) {
        restore(server.getScoreboard(), bot.getScoreboardName());
    }

    private void restore(Scoreboard board, String name) {
        Membership saved = members.remove(name);
        if (saved == null || board.getPlayersTeam(name) != saved.team()) return;
        board.removePlayerFromTeam(name, saved.team());
        var previous = saved.previous();
        if (previous != null && board.getPlayerTeam(previous.getName()) == previous) board.addPlayerToTeam(name, previous);
    }
}
