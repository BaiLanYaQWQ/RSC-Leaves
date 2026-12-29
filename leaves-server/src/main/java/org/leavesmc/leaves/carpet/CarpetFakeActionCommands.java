// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1; copyright (c) 2024 fcsailboat.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.commands.arguments.item.ItemPredicateArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class CarpetFakeActionCommands {
    private CarpetFakeActionCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext access) {
        var player = CarpetFakeCommands.online();
        if (CarpetOrgFinder.hidden()) {
            player.then(Commands.literal("plant").executes(context -> assign(context, CarpetFakeActions.Action.simple("plant", List.of()))));
            var go = Commands.literal("goto");
            go.then(Commands.literal("block").then(Commands.argument("target", BlockPosArgument.blockPos()).executes(context -> {
                var actor = target(context);
                return actor != null && actor.carpetActions.goTo(BlockPosArgument.getBlockPos(context, "target"), null) ? 1 : 0;
            })));
            go.then(Commands.literal("entity").then(Commands.argument("target", EntityArgument.entity()).executes(context -> {
                var actor = target(context);
                var entity = EntityArgument.getEntity(context, "target");
                return actor != null && actor.carpetActions.goTo(entity.blockPosition(), entity) ? 1 : 0;
            })));
            player.then(go);
            var bedrock = Commands.literal("bedrock");
            bedrock.then(Commands.literal("cuboid").then(Commands.argument("from", BlockPosArgument.blockPos())
                    .then(Commands.argument("to", BlockPosArgument.blockPos()).executes(context -> bedrock(context, false, false, false))
                            .then(options(false)))));
            bedrock.then(Commands.literal("cylinder").then(Commands.argument("center", BlockPosArgument.blockPos())
                    .then(Commands.argument("radius", IntegerArgumentType.integer(1, 1024))
                            .then(Commands.argument("height", IntegerArgumentType.integer(1, 1024)).executes(context -> bedrock(context, true, false, false))
                                    .then(options(true))))));
            player.then(bedrock);
        }
        player.then(Commands.literal("stop").executes(context -> assign(context, CarpetFakeActions.Action.simple("stop", List.of()))));
        player.then(Commands.literal("info").executes(context -> {
            var actor = target(context);
            if (actor == null) return 0;
            var info = actor.carpetActions.hiddenInfo();
            if (!info.isEmpty()) {
                for (var line : info) context.getSource().sendSuccess(() -> line, false);
                return 1;
            }
            context.getSource().sendSuccess(() -> Component.literal(actor.getScoreboardName() + " "
                + (actor.carpetActions.get().kind().equals("goto") ? "goto" : CarpetFakeActionCodec.write(actor.carpetActions.get()))), false);
            return 1;
        }));
        player.then(Commands.literal("fishing").executes(context -> assign(context, CarpetFakeActions.Action.simple("fishing", List.of()))));
        player.then(Commands.literal("empty").executes(context -> assign(context, CarpetFakeActions.Action.simple("empty", List.of(CarpetFakeActions.ANY))))
                .then(Commands.argument("filter", ItemPredicateArgument.itemPredicate(access)).executes(context -> assign(context, CarpetFakeActions.Action.simple("empty", List.of(filter(context, "filter")))))));
        player.then(Commands.literal("fill").executes(context -> fill(context, CarpetFakeActions.ANY, true, false))
                .then(Commands.argument("filter", ItemPredicateArgument.itemPredicate(access)).executes(context -> fill(context, filter(context, "filter"), true, false))
                        .then(Commands.argument("dropOther", BoolArgumentType.bool()).executes(context -> fill(context, filter(context, "filter"), BoolArgumentType.getBool(context, "dropOther"), false))
                                .then(Commands.argument("moreContainer", BoolArgumentType.bool()).executes(context -> fill(context, filter(context, "filter"), BoolArgumentType.getBool(context, "dropOther"), BoolArgumentType.getBool(context, "moreContainer")))))));
        var craft = Commands.literal("craft");
        for (String kind : List.of("one", "four", "nine"))
            craft.then(Commands.literal(kind).then(Commands.argument("item", ItemPredicateArgument.itemPredicate(access)).executes(context -> {
                var filters = new CarpetFakeActions.Filter[kind.equals("nine") ? 9 : 4];
                Arrays.fill(filters, kind.equals("one") ? CarpetFakeActions.EMPTY : filter(context, "item"));
                filters[0] = filter(context, "item");
                return assign(context, CarpetFakeActions.Action.simple(filters.length == 9 ? "craft_table" : "craft_inventory", List.of(filters)));
            })));
        craft.then(Commands.literal("inventory").then(recipeArguments(access, 4)));
        craft.then(Commands.literal("crafting_table").then(recipeArguments(access, 9)));
        craft.then(Commands.literal("gui").executes(context -> gui(context, false)));
        player.then(craft);
        player.then(Commands.literal("trade").then(Commands.argument("index", IntegerArgumentType.integer(1)).executes(context -> trade(context, false)).then(Commands.literal("void_trade").executes(context -> trade(context, true)))));
        player.then(Commands.literal("rename").then(Commands.argument("item", ItemPredicateArgument.itemPredicate(access)).then(Commands.argument("newName", StringArgumentType.string()).executes(context -> assign(context,
                new CarpetFakeActions.Action("rename", List.of(filter(context, "item")), 0, StringArgumentType.getString(context, "newName"), null, false, false, false, Vec3.ZERO, Vec3.ZERO))))));
        player.then(Commands.literal("enchanting").then(Commands.argument("itemStack", ItemPredicateArgument.itemPredicate(access)).then(Commands.argument("enchantment", ResourceArgument.resource(access, Registries.ENCHANTMENT)).executes(context -> assign(context,
                new CarpetFakeActions.Action("enchanting", List.of(filter(context, "itemStack")), 0, "", ResourceArgument.getEnchantment(context, "enchantment"), false, false, false, Vec3.ZERO, Vec3.ZERO))))));
        player.then(Commands.literal("stonecutting")
                .then(Commands.literal("gui").executes(context -> gui(context, true)))
                .then(Commands.literal("item").then(Commands.argument("item", ItemPredicateArgument.itemPredicate(access)).then(Commands.argument("button", IntegerArgumentType.integer(1)).executes(context -> assign(context,
                        new CarpetFakeActions.Action("stonecutting", List.of(filter(context, "item")), IntegerArgumentType.getInteger(context, "button") - 1, "", null, false, false, false, Vec3.ZERO, Vec3.ZERO)))))));
        player.then(sorting(access));
        var enchantment = Commands.argument("enchantment", ResourceArgument.resource(access, Registries.ENCHANTMENT));
        enchantment.executes(context -> librarian(context, -1, 64));
        enchantment.then(Commands.argument("level", IntegerArgumentType.integer(1)).then(Commands.argument("price", IntegerArgumentType.integer(1, 64)).executes(context -> librarian(context, IntegerArgumentType.getInteger(context, "level"), IntegerArgumentType.getInteger(context, "price")))));
        enchantment.then(Commands.literal("max").executes(context -> librarian(context, -1, 64)).then(Commands.argument("price", IntegerArgumentType.integer(1, 64)).executes(context -> librarian(context, -1, IntegerArgumentType.getInteger(context, "price")))));
        var any = Commands.literal("any");
        for (var price : CarpetFakeLibrarianSearch.PriceLevel.values()) {
            any.then(Commands.literal(price.id()).executes(context -> librarian(context, price, false))
                    .then(Commands.literal("exclude").then(Commands.argument("from", BlockPosArgument.blockPos())
                            .then(Commands.argument("to", BlockPosArgument.blockPos()).executes(context -> librarian(context, price, true))))));
        }
        player.then(Commands.literal("librarian").then(Commands.argument("jobSite", BlockPosArgument.blockPos())
                .then(enchantment).then(Commands.literal("specific").then(enchantment)).then(any)));
        dispatcher.register(Commands.literal("playerAction").requires(source -> permitted(source)).then(player));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, ItemPredicateArgument.Result> recipeArguments(CommandBuildContext access, int size) {
        RequiredArgumentBuilder<CommandSourceStack, ItemPredicateArgument.Result> child = null;
        for (int index = size; index > 0; index--) {
            var argument = Commands.argument("item" + index, ItemPredicateArgument.itemPredicate(access));
            if (child == null) argument.executes(context -> {
                var filters = new ArrayList<CarpetFakeActions.Filter>();
                for (int i = 1; i <= size; i++) filters.add(filter(context, "item" + i));
                return assign(context, CarpetFakeActions.Action.simple(size == 4 ? "craft_inventory" : "craft_table", filters));
            });
            else argument.then(child);
            child = argument;
        }
        return child;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> sorting(CommandBuildContext access) {
        return sorting(access, 16);
    }

    static LiteralArgumentBuilder<CommandSourceStack> sorting(CommandBuildContext access, int configuredMaximum) {
        var sorting = Commands.literal("sorting");
        RequiredArgumentBuilder<CommandSourceStack, ItemPredicateArgument.Result> child = null;
        // Upstream's configurable limit defaults to 16; each 'or' adds a native item predicate.
        for (int count = Math.clamp(configuredMaximum, 1, 256); count > 0; count--) {
            final int length = count;
            var node = Commands.argument("item" + count, ItemPredicateArgument.itemPredicate(access));
            node.then(Commands.literal("at").then(Commands.argument("this", Vec3Argument.vec3()).then(Commands.argument("other", Vec3Argument.vec3()).executes(context -> {
                var filters = new ArrayList<CarpetFakeActions.Filter>();
                for (int i = 1; i <= length; i++) filters.add(filter(context, "item" + i));
                return assign(context, new CarpetFakeActions.Action("sorting", filters, 0, "", null, false, false, false, Vec3Argument.getVec3(context, "this"), Vec3Argument.getVec3(context, "other")));
            }))));
            if (child != null) node.then(Commands.literal("or").then(child));
            child = node;
        }
        return sorting.then(child);
    }

    static CarpetFakeActions.Filter filter(CommandContext<CommandSourceStack> context, String name) {
        String text = context.getNodes().stream().filter(node -> node.getNode() instanceof com.mojang.brigadier.tree.ArgumentCommandNode<?, ?> && node.getNode().getName().equals(name)).map(node -> node.getRange().get(context.getInput())).findFirst().orElseThrow();
        return text.equals("minecraft:air") || text.equals("air") ? CarpetFakeActions.EMPTY : new CarpetFakeActions.Filter(text, ItemPredicateArgument.getItemPredicate(context, name));
    }

    private static int fill(CommandContext<CommandSourceStack> context, CarpetFakeActions.Filter filter, boolean dropOther, boolean more) throws CommandSyntaxException {
        return assign(context, new CarpetFakeActions.Action("fill", List.of(filter), 0, "", null, dropOther, more, false, Vec3.ZERO, Vec3.ZERO));
    }

    private static int trade(CommandContext<CommandSourceStack> context, boolean voidTrade) throws CommandSyntaxException {
        return assign(context, new CarpetFakeActions.Action("trade", List.of(), IntegerArgumentType.getInteger(context, "index") - 1, "", null, false, false, voidTrade, Vec3.ZERO, Vec3.ZERO));
    }

    private static int librarian(CommandContext<CommandSourceStack> context, int level, int price) throws CommandSyntaxException {
        var enchantment = ResourceArgument.getEnchantment(context, "enchantment");
        var spec = new CarpetFakeActions.Librarian(BlockPosArgument.getBlockPos(context, "jobSite"), level == -1 ? enchantment.value().getMaxLevel() : level, price);
        return assignLibrarian(context, spec, enchantment);
    }

    private static int librarian(CommandContext<CommandSourceStack> context, CarpetFakeLibrarianSearch.PriceLevel price, boolean missing) throws CommandSyntaxException {
        var from = missing ? BlockPosArgument.getBlockPos(context, "from") : null;
        var to = missing ? BlockPosArgument.getBlockPos(context, "to") : null;
        if (missing && (Math.abs((long) from.getX() - to.getX()) > 256 || Math.abs((long) from.getZ() - to.getZ()) > 256))
            throw new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(Component.literal("Librarian search area too large")).create();
        return assignLibrarian(context, new CarpetFakeActions.Librarian(BlockPosArgument.getBlockPos(context, "jobSite"),
                -1, -1, price, from, to, 0, 0), null);
    }

    private static int assignLibrarian(CommandContext<CommandSourceStack> context, CarpetFakeActions.Librarian spec,
                                       net.minecraft.core.Holder<net.minecraft.world.item.enchantment.Enchantment> enchantment) throws CommandSyntaxException {
        return assign(context, new CarpetFakeActions.Action("librarian", List.of(), 0, "", enchantment, false, false, false, Vec3.ZERO, Vec3.ZERO, spec));
    }

    static boolean permitted(CommandSourceStack source) {
        return !(source.getPlayer() instanceof ServerBot) && CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandPlayerAction);
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, Boolean> options(boolean cylinder) {
        return Commands.argument("ai", BoolArgumentType.bool()).requires(source -> CarpetOrgPermissions.allowed(source, "playerAction.player.bedrock.ai")).executes(context -> bedrock(context, cylinder, BoolArgumentType.getBool(context, "ai"), false))
                .then(Commands.argument("timedMaterialRecycling", BoolArgumentType.bool()).executes(context ->
                        bedrock(context, cylinder, BoolArgumentType.getBool(context, "ai"), BoolArgumentType.getBool(context, "timedMaterialRecycling"))));
    }

    private static int bedrock(CommandContext<CommandSourceStack> context, boolean cylinder, boolean ai, boolean recycle)
            throws CommandSyntaxException {
        var area = cylinder ? CarpetOrgHiddenBedrockSelection.cylinder(BlockPosArgument.getBlockPos(context, "center"),
                IntegerArgumentType.getInteger(context, "radius"), IntegerArgumentType.getInteger(context, "height"))
            : CarpetOrgHiddenBedrockSelection.cuboid(BlockPosArgument.getBlockPos(context, "from"), BlockPosArgument.getBlockPos(context, "to"));
        int result = assign(context, CarpetFakeActions.Action.bedrock(area, ai, recycle));
        var sender = context.getSource().getPlayer();
        if (result > 0 && sender != null) sender.sendOverlayMessage(CarpetOrgHiddenEngine.localized(
            "carpet-org-addition.command.playerAction.bedrock.share", "Please do not share the automated bedrock-breaking functionality with others"));
        return result;
    }

    private static int assign(CommandContext<CommandSourceStack> context, CarpetFakeActions.Action action) {
        var target = target(context);
        if (target == null) return 0;
        target.carpetActions.set(action);
        context.getSource().sendSuccess(() -> Component.literal(target.getScoreboardName() + " " + action.kind()), false);
        return 1;
    }

    private static ServerBot target(CommandContext<CommandSourceStack> context) {
        var source = context.getSource();
        var bot = source.getServer().getBotList().getBotByName(StringArgumentType.getString(context, "name"));
        return CarpetPlayerCommand.canManage(source, bot) && !bot.isRemoved() && !bot.isDeadOrDying() ? bot : null;
    }

    private static int gui(CommandContext<CommandSourceStack> context, boolean stone) throws CommandSyntaxException {
        var actor = target(context);
        return actor != null && CarpetFakeRecipeMenus.open(context.getSource().getPlayerOrException(), actor, stone) ? 1 : 0;
    }
}
