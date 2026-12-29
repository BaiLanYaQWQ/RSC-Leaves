package org.leavesmc.leaves.carpet;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.TimeArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.network.chat.Component;
import org.leavesmc.leaves.bot.ServerBot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class CarpetFakeCommands {
    private CarpetFakeCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        var root = literal("playerManager").requires(CarpetFakeManager::permitted);
        root.then(literal("save").then(online().executes(ctx -> save(ctx, "", false))
            .then(argument("comment", StringArgumentType.string()).executes(ctx -> save(ctx, arg(ctx, "comment"), false)))));
        root.then(literal("kill").then(online().executes(ctx -> run(ctx, (manager, source) ->
            manager.kill(source, onlineActor(ctx)) ? 1 : 0))));
        root.then(literal("spawn").then(saved().executes(ctx -> run(ctx, (manager, source) ->
            manager.spawn(source, manager.profiles.canonical(name(ctx)), manager.profiles.load(source, name(ctx)), false) ? 1 : 0))));
        root.then(literal("remove").then(saved().executes(ctx -> run(ctx, (manager, source) -> {
            manager.profiles.remove(source, name(ctx));
            manager.forget(name(ctx));
            return 1;
        }))));
        root.then(literal("reload").requires(CarpetFakeCommands::admin).executes(ctx -> run(ctx, (manager, source) -> {
            manager.profiles.reload();
            return 1;
        })));
        root.then(literal("list").executes(ctx -> list(ctx, null, null, false))
            .then(argument("filter", StringArgumentType.string()).executes(ctx -> list(ctx, arg(ctx, "filter"), null, false))));
        root.then(literal("autologin").requires(source -> admin(source) && CarpetOrgPermissions.allowed(source, "playerManager.autologin")).then(saved().then(autoLogin())));
        var modify = saved().then(literal("comment").then(argument("comment", StringArgumentType.string())
            .executes(ctx -> modify(ctx, profile -> profile.addProperty("annotation", arg(ctx, "comment"))))))
            .then(literal("resave").executes(ctx -> save(ctx, "", true)))
            .then(literal("autologin").requires(source -> admin(source) && CarpetOrgPermissions.allowed(source, "playerManager.autologin")).then(autoLogin()))
            .then(startup());
        root.then(literal("modify").then(modify));
        root.then(groups()).then(schedule()).then(batch()).then(safeAfk());
        root.then(literal("respawn").requires(CarpetFakeCommands::admin)
            .executes(ctx -> run(ctx, (manager, source) -> manager.respawn(source, null)))
            .then(argument("time", StringArgumentType.string()).executes(ctx -> run(ctx,
                (manager, source) -> manager.respawn(source, arg(ctx, "time"))))));
        dispatcher.register(root);
        CarpetFakeActionCommands.register(dispatcher, context);
    }

    private static boolean admin(CommandSourceStack source) {
        return Commands.LEVEL_GAMEMASTERS.check(source.permissions());
    }

    private static CarpetFakeManager manager(CommandSourceStack source) {
        return source.getServer().getBotList().carpetManager;
    }

    @FunctionalInterface private interface Operation {
        int execute(CarpetFakeManager manager, CommandSourceStack source) throws Exception;
    }

    private static int run(CommandContext<CommandSourceStack> context, Operation operation) {
        var source = context.getSource();
        CarpetFakeManager manager = manager(source);
        try {
            manager.start();
            int result = operation.execute(manager, source);
            if (result > 0) source.sendSuccess(() -> Component.literal("playerManager " + result), false);
            return result;
        } catch (Exception failure) {
            source.sendFailure(Component.literal("playerManager: " + failure.getMessage()));
            return 0;
        }
    }

    private static int save(CommandContext<CommandSourceStack> context, String comment, boolean replace) {
        return run(context, (manager, source) -> {
            manager.save(source, replace ? name(context) : onlineActor(context).getScoreboardName(), comment, replace);
            return 1;
        });
    }

    private static int modify(CommandContext<CommandSourceStack> context, java.util.function.Consumer<JsonObject> operation) {
        return run(context, (manager, source) -> {
            var profile = manager.profiles.load(source, name(context));
            operation.accept(profile);
            manager.profiles.save(name(context), profile, true);
            return 1;
        });
    }

    private static String name(CommandContext<CommandSourceStack> ctx) { return arg(ctx, "name"); }

    private static String arg(CommandContext<CommandSourceStack> ctx, String arg) {
        return StringArgumentType.getString(ctx, arg);
    }

    static RequiredArgumentBuilder<CommandSourceStack, EntitySelector> online() {
        var type = EntityArgument.player();
        return argument("player", type).suggests((ctx, builder) -> {
            if (builder.getRemaining().startsWith("@")) return type.listSuggestions(ctx, builder);
            return SharedSuggestionProvider.suggest(ctx.getSource().getServer().getBotList().bots.stream()
                .filter(bot -> CarpetPlayerCommand.canManage(ctx.getSource(), bot)).map(ServerBot::getScoreboardName), builder);
        });
    }

    static ServerBot onlineActor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        var target = CarpetOrgCommands.player(ctx, "player");
        var source = ctx.getSource();
        if (!(target instanceof ServerBot bot) || !CarpetPlayerCommand.canManage(source, bot)
            || bot.isRemoved() || bot.isDeadOrDying() || source.getServer().getBotList().getBot(bot.getUUID()) != bot) {
            throw EntityArgument.NO_PLAYERS_FOUND.create();
        }
        return bot;
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> saved() {
        return argument("name", StringArgumentType.string()).suggests((ctx, builder) ->
            SharedSuggestionProvider.suggest(manager(ctx.getSource()).profiles.names(ctx.getSource()), builder));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Boolean> autoLogin() {
        return argument("autologin", BoolArgumentType.bool()).executes(ctx -> modify(ctx,
            profile -> profile.addProperty("autologin", BoolArgumentType.getBool(ctx, "autologin"))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> startup() {
        var root = literal("startup");
        for (String kind : List.of("use", "attack", "kill")) {
            root.then(literal(kind).executes(ctx -> startup(ctx, "simple", kind, 1))
                .then(argument("delay", TimeArgument.time(1)).executes(ctx ->
                    startup(ctx, "simple", kind, IntegerArgumentType.getInteger(ctx, "delay"))))
                .then(literal("clear").executes(ctx -> startup(ctx, "simple", kind, -1))));
        }
        root.then(literal("run").requires(source -> Commands.LEVEL_OWNERS.check(source.permissions()))
            .then(argument("command", StringArgumentType.string()).executes(ctx -> startup(ctx, "command", arg(ctx, "command"), 1))
                .then(argument("delay", TimeArgument.time(1)).executes(ctx ->
                    startup(ctx, "command", arg(ctx, "command"), IntegerArgumentType.getInteger(ctx, "delay"))))
                .then(literal("clear").executes(ctx -> startup(ctx, "command", arg(ctx, "command"), -1)))));
        return root;
    }

    private static int startup(CommandContext<CommandSourceStack> ctx, String type, String value, int delay) {
        if ("command".equals(type) && !CarpetFakeManager.allowStartupCommands(ctx.getSource())) return 0;
        return modify(ctx, profile -> {
            var next = new JsonArray();
            if (profile.has("startup_action")) for (var item : profile.getAsJsonArray("startup_action")) {
                var function = item.getAsJsonObject().getAsJsonObject("function");
                if (!type.equals(function.get("type").getAsString()) || !value.equals(function.get("value").getAsString())) next.add(item);
            }
            if (delay > 0) {
                var function = new JsonObject();
                function.addProperty("type", type);
                function.addProperty("value", value);
                var entry = new JsonObject();
                entry.addProperty("delay", delay);
                entry.add("function", function);
                next.add(entry);
            }
            profile.add("startup_action", next);
        });
    }

    private static List<String> groups(JsonObject profile) {
        var names = new ArrayList<String>();
        if (profile.has("group")) profile.getAsJsonArray("group").forEach(item -> names.add(item.getAsString()));
        return names;
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> group() {
        return argument("group", StringArgumentType.string()).suggests((ctx, builder) -> {
            var source = ctx.getSource();
            var store = manager(source).profiles;
            var names = new TreeSet<String>();
            for (var name : store.names(source)) names.addAll(groups(store.load(source, name)));
            return SharedSuggestionProvider.suggest(names.stream().map(StringArgumentType::escapeIfRequired), builder);
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> groups() {
        var node = literal("group");
        for (String operation : List.of("add", "remove")) {
            node.then(literal(operation).then(saved().then(group().executes(ctx -> modify(ctx, profile -> {
                var names = groups(profile);
                String group = arg(ctx, "group");
                boolean add = operation.equals("add");
                if (group.isBlank() || names.contains(group) == add) throw new IllegalArgumentException("Invalid group selection");
                if (add) names.add(group);
                else names.remove(group);
                var result = new JsonArray();
                names.forEach(result::add);
                profile.add("group", result);
            })))));
        }
        node.then(literal("list")
            .then(literal("all").executes(ctx -> list(ctx, null, null, false)))
            .then(literal("ungrouped").executes(ctx -> list(ctx, null, null, true)))
            .then(literal("group").then(group().executes(ctx -> list(ctx, null, arg(ctx, "group"), false)))));
        for (String operation : List.of("spawn", "kill")) {
            node.then(literal(operation).then(group().executes(ctx -> run(ctx, (manager, source) -> {
                int count = 0;
                for (var name : manager.profiles.names(source)) {
                    var profile = manager.profiles.load(source, name);
                    if (!groups(profile).contains(arg(ctx, "group"))) continue;
                    var target = source.getServer().getBotList().getBotByName(name);
                    if (operation.equals("spawn") ? manager.spawn(source, name, profile, true) : manager.kill(source, target)) count++;
                }
                return count;
            }))));
        }
        return node;
    }

    private static int list(CommandContext<CommandSourceStack> ctx, String filter, String group, boolean ungrouped) {
        return run(ctx, (manager, source) -> {
            int count = 0;
            for (var name : manager.profiles.names(source)) {
                var profile = manager.profiles.load(source, name);
                var groups = groups(profile);
                if (ungrouped && !groups.isEmpty() || group != null && !groups.contains(group)) continue;
                String comment = profile.has("annotation") ? profile.get("annotation").getAsString() : "";
                String line = name + " " + groups + " " + comment;
                if (filter != null && !line.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) continue;
                var action = CarpetOrgPlayerActionPresentation.profileName(profile.getAsJsonObject("script_action"),
                    CarpetOrgTranslations.forSource(source));
                source.sendSuccess(() -> Component.literal(line).append(" ").append(action), false);
                count++;
            }
            return count;
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> schedule() {
        var root = literal("schedule").requires(CarpetFakeCommands::admin);
        for (String kind : List.of("login", "logout")) {
            var delay = argument("delayed", IntegerArgumentType.integer(1));
            for (var unit : Map.of("t", 1L, "s", 20L, "min", 1200L, "h", 72000L).entrySet()) {
                delay.then(literal(unit.getKey()).executes(ctx -> run(ctx, (manager, source) -> {
                    String target = kind.equals("login") ? name(ctx) : onlineActor(ctx).getScoreboardName();
                    manager.schedule(source, target, kind, IntegerArgumentType.getInteger(ctx, "delayed") * unit.getValue(), 0);
                    return 1;
                })));
            }
            root.then(literal(kind).then((kind.equals("login") ? saved() : online()).then(delay)));
        }
        root.then(literal("relogin").requires(source -> CarpetOrgPermissions.allowed(source, "playerManager.schedule.relogin")).then(saved()
            .then(argument("interval", IntegerArgumentType.integer(1)).executes(ctx -> run(ctx, (manager, source) -> {
                int interval = IntegerArgumentType.getInteger(ctx, "interval");
                manager.schedule(source, name(ctx), "relogin", interval, interval);
                return interval;
            })))
            .then(literal("stop").executes(ctx -> run(ctx, (manager, source) -> manager.cancel(source, name(ctx), "relogin"))))));
        root.then(literal("cancel").then(argument("name", StringArgumentType.string())
            .executes(ctx -> run(ctx, (manager, source) -> manager.cancel(source, name(ctx), null)))));
        root.then(literal("list").executes(ctx -> run(ctx, (manager, source) -> {
            var jobs = manager.scheduled();
            source.sendSuccess(() -> Component.literal(String.join(", ", jobs)), false);
            return jobs.size();
        })));
        return root;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> safeAfk() {
        var root = literal("safeafk");
        root.then(literal("set").then(online().executes(ctx -> threshold(ctx, 5F, false))
            .then(argument("threshold", FloatArgumentType.floatArg()).executes(ctx -> threshold(ctx,
                FloatArgumentType.getFloat(ctx, "threshold"), false)).then(argument("save", BoolArgumentType.bool())
                .executes(ctx -> threshold(ctx, FloatArgumentType.getFloat(ctx, "threshold"), BoolArgumentType.getBool(ctx, "save")))))));
        root.then(literal("cancel").then(online().executes(ctx -> threshold(ctx, -1F, false))
            .then(argument("save", BoolArgumentType.bool()).executes(ctx -> threshold(ctx, -1F, BoolArgumentType.getBool(ctx, "save"))))));
        root.then(literal("query").then(online().executes(ctx -> run(ctx, (manager, source) -> {
            var actor = onlineActor(ctx);
            float amount = manager.threshold(actor);
            source.sendSuccess(() -> Component.literal("SafeAFK " + actor.getScoreboardName() + " " + amount), false);
            return Math.max(0, (int) amount);
        }))));
        root.then(literal("list").executes(ctx -> run(ctx, (manager, source) -> {
            int count = 0;
            for (var actor : source.getServer().getBotList().bots) {
                if (CarpetPlayerCommand.canManage(source, actor) && manager.threshold(actor) > 0) {
                    source.sendSuccess(() -> Component.literal(actor.getScoreboardName() + " " + manager.threshold(actor)), false);
                    count++;
                }
            }
            return count;
        })));
        return root;
    }

    private static int threshold(CommandContext<CommandSourceStack> ctx, float value, boolean save) {
        return run(ctx, (manager, source) -> {
            manager.setThreshold(onlineActor(ctx), value <= 0 ? -1F : value, save);
            return 1;
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> batch() {
        var end = argument("end", IntegerArgumentType.integer(1));
        for (String op : List.of("spawn", "kill", "trial", "drop")) {
            var node = literal(op).executes(ctx -> batch(ctx, op, false));
            if (op.equals("spawn") || op.equals("trial")) {
                node.then(argument("at", Vec3Argument.vec3()).requires(CarpetPlayerCommand::remote).executes(ctx -> batch(ctx, op, true)));
            }
            end.then(node);
        }
        return literal("batch").then(argument("prefix", StringArgumentType.word())
            .then(argument("start", IntegerArgumentType.integer(1)).then(end)));
    }

    private static int batch(CommandContext<CommandSourceStack> ctx, String operation, boolean at) {
        return run(ctx, (manager, source) -> manager.batch(source, arg(ctx, "prefix"), IntegerArgumentType.getInteger(ctx, "start"),
            IntegerArgumentType.getInteger(ctx, "end"), operation, at ? Vec3Argument.getVec3(ctx, "at") : source.getPosition()));
    }
}
