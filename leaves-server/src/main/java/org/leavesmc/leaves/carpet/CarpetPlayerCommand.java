package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.commands.arguments.GameModeArgument;
import net.minecraft.commands.arguments.coordinates.RotationArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.bot.agent.actions.ServerAttackAction;
import org.leavesmc.leaves.bot.agent.actions.ServerBreakBlockAction;
import org.leavesmc.leaves.bot.agent.actions.ServerDropAction;
import org.leavesmc.leaves.bot.agent.actions.ServerJumpAction;
import org.leavesmc.leaves.bot.agent.actions.ServerMountAction;
import org.leavesmc.leaves.bot.agent.actions.ServerMoveAction;
import org.leavesmc.leaves.bot.agent.actions.ServerSwapAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.entity.bot.action.MoveAction.MoveDirection;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** /player never resolves a real player or a Leaves /bot, even for an operator. */
public final class CarpetPlayerCommand {
    private static final List<String> EXAMPLES = List.of("Steve", "Alex");
    private static final Pattern NAME_FRAGMENT = Pattern.compile("[A-Za-z0-9_]{1,16}");

    private CarpetPlayerCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var target = argument("player", StringArgumentType.word())
            .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(suggestions(ctx.getSource()), builder))
            .then(spawnCommand())
            .then(literal("kill").executes(ctx -> control(ctx, "kill", bot -> BotList.INSTANCE.removeBot(bot,
                BotRemoveEvent.RemoveReason.COMMAND, ctx.getSource().getBukkitSender(), false, false))))
            .then(literal("stop").executes(ctx -> perform(ctx, "stop", ServerBot::stopCarpetActions)))
            .then(literal("hotbar").then(argument("slot", IntegerArgumentType.integer(1, 9))
                .executes(ctx -> perform(ctx, "hotbar", bot -> bot.selectCarpetSlot(IntegerArgumentType.getInteger(ctx, "slot") - 1)))))
            .then(literal("mount").executes(ctx -> schedule(ctx, "mount", new ServerMountAction(), 1, 0, 1)))
            .then(literal("dismount").executes(ctx -> perform(ctx, "dismount", ServerBot::stopRiding)))
            .then(literal("wakeUp").executes(ctx -> perform(ctx, "wakeUp", bot -> {
                if (bot.isSleeping()) bot.stopSleepInBed(false, true);
            })))
            .then(literal("sneak").executes(ctx -> perform(ctx, "sneak", bot -> {
                bot.setSprinting(false);
                bot.setShiftKeyDown(true);
            })))
            .then(literal("unsneak").executes(ctx -> perform(ctx, "unsneak", bot -> bot.setShiftKeyDown(false))))
            .then(literal("sprint").executes(ctx -> perform(ctx, "sprint", bot -> {
                bot.setShiftKeyDown(false);
                bot.setSprinting(true);
            })))
            .then(literal("unsprint").executes(ctx -> perform(ctx, "unsprint", bot -> bot.setSprinting(false))))
            .then(look()).then(turn());
        var move = literal("move").executes(ctx -> perform(ctx, "move", ServerBot::stopCarpetMovement));
        for (MoveDirection direction : MoveDirection.values()) {
            move.then(literal(direction.name).executes(ctx -> {
                var action = new ServerMoveAction();
                action.setDirection(direction);
                return schedule(ctx, "move " + direction.name, action, -1, 0, 1);
            }));
        }
        target.then(move);
        for (String name : List.of("attack", "use", "mine", "jump", "swapHands", "drop", "dropStack")) {
            target.then(timedAction(name));
        }
        dispatcher.register(literal("player")
            .requires(source -> CarpetCommandPermissions.canUse(source, FakePlayerCompatConfig.commandPlayer))
            .executes(ctx -> usage(ctx.getSource()))
            .then(literal("list").executes(ctx -> {
                List<String> bots = names(ctx.getSource());
                ctx.getSource().sendSuccess(() -> Component.literal("Carpet (" + bots.size() + ") " + String.join(", ", bots)), false);
                if (bots.isEmpty()) usage(ctx.getSource());
                return bots.size();
            })).then(target));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> timedAction(String name) {
        var action = literal(name)
            .executes(ctx -> schedule(ctx, name, action(name), 1, 0, 1))
            .then(literal("once").executes(ctx -> schedule(ctx, name, action(name), 1, 0, 1)))
            .then(literal("continuous").executes(ctx -> schedule(ctx, name, action(name), -1, 0, 1)))
            .then(literal("interval").then(argument("ticks", IntegerArgumentType.integer(1)).executes(ctx -> {
                int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
                return schedule(ctx, name, action(name), -1, ticks - 1, ticks);
            })))
            .then(literal("after").then(argument("delay", IntegerArgumentType.integer(1))
                .executes(ctx -> schedule(ctx, name, action(name), 1, IntegerArgumentType.getInteger(ctx, "delay"), 1))));
        if (name.equals("drop") || name.equals("dropStack")) {
            action.then(literal("mainhand").executes(ctx -> drop(ctx, name, ServerDropAction.MAIN_HAND)))
                .then(literal("offhand").executes(ctx -> drop(ctx, name, 40)))
                .then(literal("all").executes(ctx -> drop(ctx, name, ServerDropAction.ALL)))
                .then(argument("slot", IntegerArgumentType.integer(0, 40))
                    .executes(ctx -> drop(ctx, name, IntegerArgumentType.getInteger(ctx, "slot"))));
        }
        return action;
    }

    private static AbstractBotAction<?> action(String name) {
        return switch (name) {
            case "attack" -> new ServerAttackAction();
            case "mine" -> new ServerBreakBlockAction();
            case "use" -> new ServerUseItemAutoAction();
            case "jump" -> new ServerJumpAction();
            case "swapHands" -> new ServerSwapAction();
            case "drop", "dropStack" -> new ServerDropAction(ServerDropAction.MAIN_HAND, name.equals("dropStack"));
            default -> throw new IllegalArgumentException(name);
        };
    }

    private static int drop(CommandContext<CommandSourceStack> ctx, String name, int slot) {
        return schedule(ctx, name, new ServerDropAction(slot, name.equals("dropStack")), 1, 0, 1);
    }

    private static int schedule(CommandContext<CommandSourceStack> ctx, String name, AbstractBotAction<?> action,
                                int count, int delay, int interval) {
        action.setDoNumber(count);
        action.setStartDelayTick(delay);
        // Leaves stores the number of whole ticks to skip, not the period.
        action.setDoIntervalTick(interval - 1);
        return control(ctx, name, bot -> bot.scheduleCarpetAction(action, ctx.getSource().getBukkitSender()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> look() {
        var look = literal("look");
        for (String direction : List.of("north", "south", "west", "east", "up", "down")) {
            look.then(literal(direction).executes(ctx -> perform(ctx, "look", bot -> {
                switch (direction) {
                    case "north" -> rotate(bot, 180, 0);
                    case "south" -> rotate(bot, 0, 0);
                    case "east" -> rotate(bot, -90, 0);
                    case "west" -> rotate(bot, 90, 0);
                    case "up" -> rotate(bot, bot.getYRot(), -90);
                    case "down" -> rotate(bot, bot.getYRot(), 90);
                }
            })));
        }
        return look.then(literal("at").then(argument("position", Vec3Argument.vec3()).executes(ctx ->
            perform(ctx, "look", bot -> bot.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3Argument.getVec3(ctx, "position"))))))
            .then(argument("rotation", RotationArgument.rotation()).executes(ctx -> {
                Vec2 rot = rotation(ctx);
                if (!Float.isFinite(rot.x) || !Float.isFinite(rot.y)) return fail(ctx.getSource(), "player.invalidRotation");
                return perform(ctx, "look", bot -> rotate(bot, rot.y, rot.x));
            }));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> turn() {
        return literal("turn")
            .then(literal("left").executes(ctx -> turn(ctx, -90, 0)))
            .then(literal("right").executes(ctx -> turn(ctx, 90, 0)))
            .then(literal("back").executes(ctx -> turn(ctx, 180, 0)))
            .then(argument("rotation", RotationArgument.rotation()).executes(ctx -> {
                Vec2 delta = RotationArgument.getRotation(ctx, "rotation").getRotation(ctx.getSource().withRotation(Vec2.ZERO));
                return turn(ctx, delta.y, delta.x);
            }));
    }

    private static int turn(CommandContext<CommandSourceStack> ctx, float yaw, float pitch) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) return fail(ctx.getSource(), "player.invalidRotation");
        return perform(ctx, "turn", bot -> rotate(bot, bot.getYRot() + yaw, bot.getXRot() + pitch));
    }

    private static Vec2 rotation(CommandContext<CommandSourceStack> ctx) {
        return RotationArgument.getRotation(ctx, "rotation").getRotation(ctx.getSource());
    }

    private static void rotate(ServerBot bot, float yaw, float pitch) {
        bot.setRot(Mth.wrapDegrees(yaw), Mth.clamp(pitch, -90, 90));
        bot.setYHeadRot(bot.getYRot());
    }

    private static boolean admin(CommandSourceStack source) {
        return Commands.LEVEL_GAMEMASTERS.check(source.permissions());
    }

    private static List<String> names(CommandSourceStack source) {
        return BotList.INSTANCE.bots.stream().filter(bot -> canManage(source, bot)).map(ServerBot::getScoreboardName).toList();
    }

    // Only creation transforms names. All later commands use the stored profile, even after a rule change.
    private static @Nullable String availableSpawnName(String name) {
        String prefix = GeneralCompatConfig.fakePlayerNamePrefix;
        String suffix = GeneralCompatConfig.fakePlayerNameSuffix;
        if (name.equalsIgnoreCase("list") || !NAME_FRAGMENT.matcher(name).matches()
                || !validAffix(prefix) || !validAffix(suffix)) return null;
        if (!"#none".equals(prefix) && !name.startsWith(prefix)) name = prefix + name;
        if (!"#none".equals(suffix) && !name.endsWith(suffix)) name += suffix;
        return BotList.INSTANCE.canCreateCarpetBot(name) ? name : null;
    }

    private static boolean validAffix(String value) {
        return "#none".equals(value) || value != null && NAME_FRAGMENT.matcher(value).matches();
    }

    private static List<String> examples() {
        return EXAMPLES.stream().map(CarpetPlayerCommand::availableSpawnName).filter(Objects::nonNull).toList();
    }

    private static List<String> suggestions(CommandSourceStack source) {
        var result = new ArrayList<>(names(source));
        result.addAll(examples());
        return result;
    }

    private static int usage(CommandSourceStack source) {
        String name = examples().stream().findFirst().orElse("<name>");
        String example = "/player " + name + " spawn";
        source.sendSuccess(() -> Component.literal(CarpetTranslations.forSender(source.getBukkitSender()).tr("player.spawnHint"))
            .append(Component.literal(example).withStyle(ChatFormatting.GREEN)
                .withStyle(style -> style.withClickEvent(new ClickEvent.SuggestCommand(example))))
            .append("\n/player <name> attack | use | move | stop | kill    /player list"), false);
        return 1;
    }

    private static boolean canManage(CommandSourceStack source, ServerBot bot) {
        return bot != null && bot.isCarpetBot() && (admin(source)
            || bot.gameMode().isSurvival() && source.getBukkitSender() instanceof org.bukkit.entity.Player player
                && player.getUniqueId().equals(bot.createPlayer));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> spawnCommand() {
        var mode = literal("in").requires(CarpetPlayerCommand::admin)
            .then(argument("gamemode", GameModeArgument.gameMode()).executes(CarpetPlayerCommand::spawn));
        var dimension = literal("in").requires(CarpetPlayerCommand::admin)
            .then(argument("dimension", DimensionArgument.dimension()).executes(CarpetPlayerCommand::spawn).then(mode));
        var facing = literal("facing").then(argument("rotation", RotationArgument.rotation())
            .executes(CarpetPlayerCommand::spawn).then(dimension));
        return literal("spawn").executes(CarpetPlayerCommand::spawn).then(mode)
            .then(literal("at").requires(CarpetPlayerCommand::admin)
                .then(argument("position", Vec3Argument.vec3()).executes(CarpetPlayerCommand::spawn).then(facing)));
    }

    private static boolean hasArgument(CommandContext<CommandSourceStack> ctx, String name) {
        return ctx.getNodes().stream().anyMatch(node -> node.getNode().getName().equals(name));
    }

    private static int spawn(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        var source = ctx.getSource();
        var sender = source.getPlayer();
        boolean at = hasArgument(ctx, "position");
        boolean dimension = hasArgument(ctx, "dimension");
        boolean explicitMode = hasArgument(ctx, "gamemode");
        boolean privileged = admin(source);
        // Do not inherit upstream remote-spawn permissions, even for a creative non-operator.
        if (!privileged && (at || dimension || explicitMode || sender == null || sender.getBukkitEntity() != source.getBukkitSender()
                || sender.level() != source.getLevel() || !sender.position().equals(source.getPosition()))) {
            return fail(source, "player.cancelled");
        }
        String rawName = StringArgumentType.getString(ctx, "player");
        String name = availableSpawnName(rawName);
        if (name == null) return fail(source, "player.unavailable");
        var level = dimension ? DimensionArgument.getDimension(ctx, "dimension") : source.getLevel();
        Vec3 pos = at ? Vec3Argument.getVec3(ctx, "position") : source.getPosition();
        Vec2 rot = hasArgument(ctx, "rotation") ? rotation(ctx) : source.getRotation();
        var block = BlockPos.containing(pos);
        if (!pos.isFinite() || !level.isInWorldBounds(block) || !level.getWorldBorder().isWithinBounds(block)
                || !Float.isFinite(rot.x) || !Float.isFinite(rot.y)) return fail(source, "player.invalidPosition");

        // AMS defaults non-player sources to creative. Only administrators may inherit elevated modes.
        GameType mode = GameType.SURVIVAL;
        boolean flying = false;
        if (privileged) {
            if (sender == null) {
                mode = GameType.CREATIVE;
            } else if (!FakePlayerCompatConfig.fakePlayerDefaultSurvivalMode) {
                mode = sender.gameMode();
                flying = sender.getAbilities().flying;
            }
            if (explicitMode) mode = GameModeArgument.getGameMode(ctx, "gamemode");
        }
        Location location = new Location(level.getWorld(), pos.x, pos.y, pos.z, Mth.wrapDegrees(rot.y), Mth.clamp(rot.x, -90, 90));
        var state = BotCreateState.builder(rawName, location).name(name).creator(source.getBukkitSender())
            .createReason(BotCreateEvent.CreateReason.COMMAND).build();
        if (BotList.INSTANCE.createCarpetBot(state, mode, flying) == null) return fail(source, "player.cancelled");
        source.sendSuccess(() -> message(source, "player.spawned", name), true);
        return 1;
    }

    private static int perform(CommandContext<CommandSourceStack> ctx, String action, Consumer<ServerBot> operation) {
        return control(ctx, action, bot -> { operation.accept(bot); return true; });
    }

    private static int control(CommandContext<CommandSourceStack> ctx, String action, Predicate<ServerBot> operation) {
        var source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        ServerBot bot = BotList.INSTANCE.getBotByName(name);
        if (!canManage(source, bot)) return fail(source, "player.noAccess", name);
        if (!operation.test(bot)) return fail(source, "player.actionCancelled");
        source.sendSuccess(() -> message(source, "player.action", name, action), false);
        return 1;
    }

    private static Component message(CommandSourceStack source, String key, Object... args) {
        return Component.literal(CarpetTranslations.forSender(source.getBukkitSender()).tr(key, args));
    }

    private static int fail(CommandSourceStack source, String key, Object... args) {
        source.sendFailure(message(source, key, args));
        return 0;
    }
}
