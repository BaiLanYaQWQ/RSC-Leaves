package org.leavesmc.leaves.carpet;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.persistence.PersistentDataType;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.nio.file.Files;
import java.util.UUID;

/** Org utility commands on the owning server tick. */
public final class CarpetOrgUtility {
    private CarpetOrgUtility() {
    }

    private static final NamespacedKey ORIGIN = new NamespacedKey("leaves", "carpet_org_spectator_origin");
    private static final ScopedValue<Suicide> SUICIDE = ScopedValue.newInstance();
    private record Suicide(ServerPlayer player, DamageSource damage) {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("itemshadowing")
            .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandItemShadowing))
            .executes(context -> shadow(context.getSource())));
        dispatcher.register(Commands.literal("killMe")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandKillMe))
                .executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    return killSelf(context.getSource(), player);
                }));
        dispatcher.register(Commands.literal("ruleSearch")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandRuleSearch))
                .then(Commands.argument("rule", StringArgumentType.greedyString()).executes(context -> {
                    String input = StringArgumentType.getString(context, "rule");
                    String query = input.length() >= 2 && input.startsWith("\"") && input.endsWith("\"") ? input.substring(1, input.length() - 1) : input;
                    Component title = Component.literal(String.format(java.util.Locale.ROOT,
                                    "%s settings matching \"%s\" ", "Carpet", query))
                            .withStyle(net.minecraft.ChatFormatting.BOLD);
                    context.getSource().sendSuccess(() -> title, false);
                    if (query.isEmpty()) return 0;
                    var translations = CarpetTranslations.forSender(context.getSource().getBukkitSender());
                    int matches = 0;
                    for (String rule : CarpetRuleRegistry.names()) {
                        String name = translations.title(rule);
                        String description = translations.description(rule);
                        if (!name.contains(query) && !description.contains(query) && !rule.contains(query)) continue;
                        Object value = CarpetRuleRegistry.get(rule).value();
                        Component row = Component.literal(name + " [" + rule + "] = " + value).withStyle(style -> style
                                .withClickEvent(new net.minecraft.network.chat.ClickEvent.SuggestCommand("/carpet " + rule + " "))
                                .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal(description))));
                        if (!name.contains(query)) row = row.copy().withStyle(net.minecraft.ChatFormatting.ITALIC);
                        final Component displayed = row;
                        context.getSource().sendSuccess(() -> displayed, false);
                        matches++;
                    }
                    return matches;
                })));
        dispatcher.register(Commands.literal("spectator")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandSpectator))
                .executes(context -> toggleSpectator(context.getSource(), context.getSource().getPlayerOrException(), false))
                .then(Commands.argument("player", EntityArgument.player()).executes(context ->
                        toggleSpectator(context.getSource(), CarpetOrgCommands.player(context, "player"), true)))
                .then(Commands.literal("teleport")
                        .then(Commands.literal("dimension").then(Commands.argument("dimension", DimensionArgument.dimension())
                                .executes(context -> teleportDimension(context.getSource(), DimensionArgument.getDimension(context, "dimension"), null))
                                .then(Commands.argument("location", Vec3Argument.vec3()).executes(context ->
                                        teleportDimension(context.getSource(), DimensionArgument.getDimension(context, "dimension"), Vec3Argument.getVec3(context, "location"))))))
                        .then(Commands.literal("location").then(Commands.argument("location", Vec3Argument.vec3()).executes(context ->
                                teleportDimension(context.getSource(), null, Vec3Argument.getVec3(context, "location")))))
                        .then(Commands.literal("entity").then(Commands.argument("entity", EntityArgument.entity()).executes(context ->
                                teleportEntity(context.getSource(), EntityArgument.getEntity(context, "entity")))))));
    }

    private static int shadow(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        if (!CarpetOrgCommands.controls(source, player) || player.isRemoved() || player.isDeadOrDying()) return 0;
        var main = player.getMainHandItem();
        var off = player.getOffhandItem();
        if (main.isEmpty() == off.isEmpty()) {
            source.sendFailure(Component.literal("Exactly one hand must hold an item"));
            return 0;
        }
        // Leaves owns both hands on the same thread. The exact object must be shared, while
        // ordinary copies and vanilla stack codecs retain their normal detached semantics.
        var hand = main.isEmpty() ? net.minecraft.world.InteractionHand.MAIN_HAND : net.minecraft.world.InteractionHand.OFF_HAND;
        var shared = main.isEmpty() ? off : main;
        player.setItemInHand(hand, shared);
        if (player.getItemInHand(hand) != shared) {
            player.setItemInHand(hand, net.minecraft.world.item.ItemStack.EMPTY);
            source.sendFailure(Component.literal("Could not share both hands"));
            return 0;
        }
        CarpetOrgItemShadows.share(source.getServer(), shared);
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
        source.getServer().getPlayerList().broadcastSystemMessage(Component.empty().append(player.getDisplayName())
            .append(" created an item shadow of ").append(shared.getDisplayName()), false);
        com.mojang.logging.LogUtils.getLogger().info("{} shared {} at {} {}", player.getScoreboardName(),
            shared.getItemName().getString(), player.level().dimension().identifier(), player.blockPosition().toShortString());
        return 1;
    }

    private static int killSelf(CommandSourceStack source, ServerPlayer player) {
        if (!CarpetOrgCommands.controls(source, player)) return 0;
        var cause = new DamageSource(player.damageSources().genericKill().typeHolder());
        ScopedValue.where(SUICIDE, new Suicide(player, cause)).run(() -> player.hurtServer(player.level(), cause, Float.MAX_VALUE));
        return player.isDeadOrDying() || player.isRemoved() ? 1 : 0;
    }

    public static boolean suicide(Entity player, DamageSource damage) {
        return SUICIDE.isBound() && SUICIDE.get().player == player && SUICIDE.get().damage == damage;
    }

    private static int toggleSpectator(CommandSourceStack source, ServerPlayer target, boolean explicit) {
        if (!CarpetOrgCommands.controls(source, target)) {
            source.sendFailure(Component.literal("Select yourself or a Carpet player you control"));
            return 0;
        }
        var actor = target.getBukkitEntity();
        var data = actor.getPersistentDataContainer();
        boolean bot = target instanceof ServerBot;
        if (target.isSpectator()) {
            if (!bot && !restore(source, target)) return 0;
            if (!target.setGameMode(GameType.SURVIVAL)) return 0;
            data.remove(ORIGIN);
        } else {
            if (bot) {
                if (!actor.teleport(actor.getLocation().add(0, 0.2, 0), PlayerTeleportEvent.TeleportCause.COMMAND)) return 0;
            } else {
                var origin = new JsonObject();
                origin.addProperty("world", actor.getWorld().getUID().toString());
                origin.addProperty("x", target.getX());
                origin.addProperty("y", target.getY());
                origin.addProperty("z", target.getZ());
                origin.addProperty("yaw", target.getYRot());
                origin.addProperty("pitch", target.getXRot());
                data.set(ORIGIN, PersistentDataType.STRING, origin.toString());
            }
            if (!target.setGameMode(GameType.SPECTATOR)) {
                if (!bot) data.remove(ORIGIN);
                return 0;
            }
        }
        var mode = target.gameMode.getGameModeForPlayer();
        target.sendOverlayMessage(Component.translatable("commands.gamemode.success.self", mode.getLongDisplayName()));
        return mode == GameType.SURVIVAL ? 1 : 0;
    }

    private static boolean restore(CommandSourceStack source, ServerPlayer target) {
        var actor = target.getBukkitEntity();
        String saved = actor.getPersistentDataContainer().get(ORIGIN, PersistentDataType.STRING);
        var previous = source.getServer().getWorldPath(LevelResource.ROOT)
            .resolve("config/carpet-org-addition/spectator").resolve(target.getUUID() + ".json");
        boolean legacy = saved == null;
        try {
            if (legacy) {
                if (!Files.isRegularFile(previous)) return true;
                saved = Files.readString(previous);
            }
            JsonObject origin = JsonParser.parseString(saved).getAsJsonObject();
            int version = origin.has("data_version") ? origin.get("data_version").getAsInt() : 0;
            if (version != 0 && version != 1) throw new IllegalStateException("Unsupported spectator position version");
            var pos = version == 1 ? origin.getAsJsonObject("pos") : origin;
            var angles = version == 1 ? origin.getAsJsonObject("direction") : origin;
            var world = origin.has("world") ? Bukkit.getWorld(UUID.fromString(origin.get("world").getAsString()))
                : Bukkit.getWorld(NamespacedKey.fromString(origin.get("dimension").getAsString()));
            if (world == null) throw new IllegalStateException("The saved spectator world is unavailable");
            var location = new Location(world, pos.get("x").getAsDouble(), pos.get("y").getAsDouble(), pos.get("z").getAsDouble(),
                angles.get("yaw").getAsFloat(), angles.get("pitch").getAsFloat());
            if (!actor.teleport(location, PlayerTeleportEvent.TeleportCause.COMMAND)) return false;
            if (legacy && Files.readString(previous).equals(saved)) Files.delete(previous);
            return true;
        } catch (java.io.IOException | RuntimeException failure) {
            source.sendFailure(Component.literal("Cannot restore the spectator position: " + failure.getMessage()));
            return false;
        }
    }

    private static int teleportDimension(CommandSourceStack source, ServerLevel requested, Vec3 position) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        var level = requested == null ? player.level() : requested;
        double scale = player.level().dimension() == Level.OVERWORLD && level.dimension() == Level.NETHER ? 0.125
            : player.level().dimension() == Level.NETHER && level.dimension() == Level.OVERWORLD ? 8 : 1;
        Vec3 target = position == null ? new Vec3(player.getX() * scale, player.getY(), player.getZ() * scale) : position;
        return teleport(source, player, new Location(level.getWorld(), target.x, target.y, target.z, player.getYRot(), player.getXRot()));
    }

    private static int teleportEntity(CommandSourceStack source, Entity target) throws CommandSyntaxException {
        return teleport(source, source.getPlayerOrException(), target.getBukkitEntity().getLocation());
    }

    private static int teleport(CommandSourceStack source, ServerPlayer player, Location target) {
        if (!CarpetOrgCommands.controls(source, player) || !player.isCreative() && !player.isSpectator()) {
            source.sendFailure(Component.literal("Spectator or creative mode is required"));
            return 0;
        }
        if (!player.getBukkitEntity().teleport(target, PlayerTeleportEvent.TeleportCause.COMMAND)) return 0;
        source.sendSuccess(() -> Component.translatable("commands.teleport.success.location.single", player.getDisplayName(),
            target.getX(), target.getY(), target.getZ()), false);
        return 1;
    }
}
