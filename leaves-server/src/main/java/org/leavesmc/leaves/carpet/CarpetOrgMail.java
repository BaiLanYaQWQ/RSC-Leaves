package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

import static org.leavesmc.leaves.carpet.CarpetOrgMailStore.*;

/** The authoritative parcel inventory is the world document, never a client-supplied item. */
public final class CarpetOrgMail {
    private static final Map<ServerPlayer, Boolean> NOTICED = new WeakHashMap<>();
    private static final java.util.Set<java.util.UUID> BUSY = new java.util.HashSet<>();

    private CarpetOrgMail() {
    }

    public enum Operation { COLLECT, RECALL, INTERCEPT }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = Commands.literal("mail").requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandMail));
        for (String mode : List.of("send", "multiple")) {
            root.then(Commands.literal(mode).then(Commands.argument("player", GameProfileArgument.gameProfile()).executes(context -> {
                var source = context.getSource();
                var actor = source.getPlayerOrException();
                var profiles = GameProfileArgument.getGameProfiles(context, "player");
                if (profiles.size() != 1) return fail(source, "Only one recipient is allowed");
                var target = profiles.iterator().next();
                return run(source, actor, () -> {
                    if (mode.equals("multiple")) return multiple(actor, target);
                    return send(actor, target) > 0 ? 1 : 0;
                });
            })));
        }
        for (var op : Operation.values()) {
            var node = Commands.literal(op.name().toLowerCase(Locale.ROOT));
            if (op == Operation.INTERCEPT) node.requires(source -> CarpetOrgPermissions.allowed(source, "mail.intercept"));
            node.then(Commands.argument("id", IntegerArgumentType.integer(1)).suggests((context, builder) -> {
                var actor = context.getSource().getPlayer();
                if (actor == null) return builder.buildFuture();
                try {
                    var docs = new CarpetOrgMailStore(context.getSource().getServer()).all();
                    return SharedSuggestionProvider.suggest(docs.entrySet().stream().filter(entry -> allowed(actor, entry.getValue(), op))
                        .map(entry -> entry.getKey().toString()), builder);
                } catch (IOException | RuntimeException failure) {
                    return builder.buildFuture();
                }
            }).executes(context -> {
                var actor = context.getSource().getPlayerOrException();
                int id = IntegerArgumentType.getInteger(context, "id");
                return run(context.getSource(), actor, () -> take(actor, id, op) ? op == Operation.INTERCEPT ? id : 1 : 0);
            }));
            root.then(node);
        }
        root.then(Commands.literal("list").executes(ctx -> {
            var player = ctx.getSource().getPlayerOrException();
            return run(ctx.getSource(), player, () -> list(ctx.getSource(), player));
        }));
        dispatcher.register(root);
    }

    @FunctionalInterface
    private interface Task {
        int run() throws IOException;
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private static int run(CommandSourceStack source, ServerPlayer actor, Task task) {
        if (!CarpetOrgCommands.controls(source, actor) || actor instanceof ServerBot || actor.isDeadOrDying() || actor.isRemoved())
            return fail(source, "Mail requires your own connected player");
        if (!BUSY.add(actor.getUUID())) return fail(source, "Mail transaction in progress");
        try {
            return task.run();
        } catch (IOException | RuntimeException failure) {
            source.sendFailure(Component.literal("Mail: " + failure.getMessage()));
            return 0;
        } finally {
            BUSY.remove(actor.getUUID());
        }
    }

    private static void validate(ServerPlayer sender, NameAndId target) {
        if (sender instanceof ServerBot || sender.getUUID().equals(target.id()) || target.name().equalsIgnoreCase(sender.getScoreboardName())
            || sender.level().getServer().getBotList().getBotByName(target.name()) != null)
            throw new IllegalArgumentException("Choose a different, real recipient");
    }

    public static int send(ServerPlayer sender, NameAndId target) throws IOException {
        validate(sender, target);
        ItemStack hand = sender.getMainHandItem().isEmpty() ? sender.getOffhandItem() : sender.getMainHandItem();
        if (hand.isEmpty()) throw new IllegalArgumentException("Hold the item to send");
        int count = hand.getCount();
        return send(sender, target, List.of(hand.copy()), () -> hand.setCount(0), () -> hand.setCount(count));
    }

    private static int send(ServerPlayer sender, NameAndId target, List<ItemStack> stacks, Runnable debit, Runnable rollback) throws IOException {
        var server = sender.level().getServer();
        var store = new CarpetOrgMailStore(server);
        int id = store.reserve();
        var parcel = document(sender.getScoreboardName(), target.name(), target.id(), stacks,
            sender.registryAccess().createSerializationContext(NbtOps.INSTANCE));
        parcel.putString("sender_uuid", sender.getStringUUID());
        store.transfer(sender, id, parcel, debit, rollback);
        try {
            sender.sendSystemMessage(button("Sent parcel " + id + " to " + target.name(), "/mail recall " + id));
            var recipient = server.getPlayerList().getPlayer(target.id());
            if (recipient != null) recipient.sendSystemMessage(button("Parcel " + id + " from " + sender.getScoreboardName(), "/mail collect " + id));
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot announce committed parcel {}", id, failure);
        }
        return id;
    }

    public static int multiple(ServerPlayer sender, NameAndId target) {
        validate(sender, target);
        return sender.openMenu(new SimpleMenuProvider((id, inventory, ignored) -> new Draft(id, sender, target),
            Component.literal("Mail → " + target.name()))).isPresent() ? 1 : 0;
    }

    private static final class Draft extends ChestMenu {
        private final ServerPlayer actor;
        private final NameAndId recipient;
        private boolean closed;

        private Draft(int id, ServerPlayer sender, NameAndId target) {
            super(MenuType.GENERIC_9x3, id, sender.getInventory(), new SimpleContainer(27), 3);
            actor = sender;
            recipient = target;
        }

        @Override
        public void removed(Player viewer) {
            super.removed(viewer);
            if (closed || actor != viewer) return;
            closed = true;
            var contents = getContainer();
            var stacks = new ArrayList<ItemStack>();
            var seen = new IdentityHashMap<ItemStack, Boolean>();
            for (int i = 0; i < contents.getContainerSize(); i++) {
                var stack = contents.getItem(i);
                if (!stack.isEmpty() && seen.put(stack, true) == null) stacks.add(stack.copy());
            }
            if (stacks.isEmpty()) return;
            boolean locked = BUSY.add(actor.getUUID());
            try {
                if (!locked || !actor.isAlive() || actor.isRemoved() || !CarpetCommandPermissions.canUse(actor.createCommandSourceStack(), GeneralCompatConfig.commandMail)) {
                    throw new IOException("The draft could not be sent");
                }
                validate(actor, recipient);
                send(actor, recipient, stacks, contents::clearContent, () -> {});
            } catch (IOException | RuntimeException failure) {
                contents.clearContent();
                for (var item : stacks) actor.getInventory().placeItemBackInInventory(item, net.minecraft.util.Prediction.SERVER_ONLY);
                actor.sendSystemMessage(Component.literal("Draft returned: " + failure.getMessage()));
            } finally {
                if (locked) BUSY.remove(actor.getUUID());
            }
        }
    }

    private static boolean matches(ServerPlayer actor, CompoundTag doc, String key, String uuidKey) {
        var identity = doc.getStringOr(uuidKey, "");
        return identity.isEmpty() ? doc.getStringOr(key, "").equals(actor.getScoreboardName()) : identity.equals(actor.getStringUUID());
    }

    private static boolean allowed(ServerPlayer actor, CompoundTag doc, Operation op) {
        return switch (op) {
            case COLLECT -> !doc.getBooleanOr("recall", false) && matches(actor, doc, "recipient", "uuid");
            case RECALL -> matches(actor, doc, "sender", "sender_uuid");
            case INTERCEPT -> CarpetOrgPermissions.allowed(actor.createCommandSourceStack(), "mail.intercept");
        };
    }

    public static boolean take(ServerPlayer actor, int id, Operation op) throws IOException {
        if (actor instanceof ServerBot) return false;
        var server = actor.level().getServer();
        var store = new CarpetOrgMailStore(server);
        var before = store.get(id);
        if (!active(before) || !allowed(actor, before, op)) {
            actor.sendSystemMessage(Component.literal("Parcel is unavailable"));
            return false;
        }
        var ops = actor.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var remaining = items(server, before, ops);
        int count = remaining.stream().mapToInt(ItemStack::getCount).sum();
        var inventory = actor.getInventory();
        var slots = inventory.getNonEquipmentItems();
        // Resolve a complete merge plan before touching live slots. Creative mode must not void overflow.
        var planned = new ArrayList<ItemStack>();
        var aliases = new IdentityHashMap<ItemStack, ItemStack>();
        var original = new ArrayList<>(slots);
        var counts = new IdentityHashMap<ItemStack, Integer>();
        for (var slot : slots) {
            counts.put(slot, slot.getCount());
            planned.add(slot.isEmpty() ? ItemStack.EMPTY : aliases.computeIfAbsent(slot, ItemStack::copy));
        }
        for (var stack : remaining) {
            for (int i = 0; i < planned.size() && !stack.isEmpty(); i++) {
                var next = planned.get(i);
                if (!next.isEmpty() && ItemStack.isSameItemSameComponents(next, stack)) {
                    int moved = Math.min(stack.getCount(), Math.min(next.getMaxStackSize(), inventory.getMaxStackSize()) - next.getCount());
                    if (moved > 0) {
                        stack.shrink(moved);
                        next.grow(moved);
                    }
                }
            }
            for (int i = 0; i < planned.size() && !stack.isEmpty(); i++) {
                if (planned.get(i).isEmpty()) planned.set(i, stack.split(Math.min(stack.getMaxStackSize(), inventory.getMaxStackSize())));
            }
        }
        int left = remaining.stream().mapToInt(ItemStack::getCount).sum();
        var after = withItems(before, remaining, ops);
        if (op == Operation.RECALL) after.putBoolean("recall", true);
        if (left < count || op == Operation.RECALL) {
            store.transfer(actor, id, after, () -> {
                for (int i = 0; i < slots.size(); i++) {
                    ItemStack previous = original.get(i);
                    if (previous.isEmpty()) slots.set(i, planned.get(i));
                    else previous.setCount(planned.get(i).getCount());
                }
            }, () -> {
                for (int i = 0; i < slots.size(); i++) {
                    var previous = original.get(i);
                    if (previous != ItemStack.EMPTY) previous.setCount(counts.get(previous));
                    slots.set(i, previous);
                }
            });
        }
        actor.sendSystemMessage(Component.literal("Parcel " + id + " received " + (count - left) + ", remaining " + left));
        if (op == Operation.INTERCEPT) {
            for (var name : List.of("sender", "recipient")) {
                var participant = server.getPlayerList().getPlayerByName(before.getStringOr(name, ""));
                if (participant != null) participant.sendSystemMessage(Component.literal("Parcel " + id + " was intercepted by an operator"));
            }
        }
        return true;
    }

    private static Component button(String label, String command) {
        return Component.literal(label).withStyle(style -> style.withClickEvent(new ClickEvent.RunCommand(CarpetOrgCommandSettings.rewriteCommand(command))));
    }

    private static int list(CommandSourceStack source, ServerPlayer actor) throws IOException {
        var server = source.getServer();
        var store = new CarpetOrgMailStore(server);
        List<Component> rows = new ArrayList<>();
        for (var entry : store.all().entrySet()) {
            int id = entry.getKey();
            var parcel = entry.getValue();
            String operation = allowed(actor, parcel, Operation.RECALL) ? "recall"
                : allowed(actor, parcel, Operation.COLLECT) ? "collect" : allowed(actor, parcel, Operation.INTERCEPT) ? "intercept" : null;
            var label = Component.literal("#" + id + " " + parcel.getStringOr("sender", "") + " → " + parcel.getStringOr("recipient", ""));
            var hover = Component.empty();
            for (var stack : items(server, parcel, actor.registryAccess().createSerializationContext(NbtOps.INSTANCE))) {
                if (!hover.getSiblings().isEmpty()) hover.append("\n");
                hover.append(stack.getHoverName()).append(" ×" + stack.getCount());
            }
            label.withStyle(style -> style.withHoverEvent(new HoverEvent.ShowText(hover)));
            if (operation != null) label.append(" ").append(button("[" + operation + "]", "/mail " + operation + " " + id));
            rows.add(label);
        }
        if (rows.isEmpty()) source.sendSuccess(() -> Component.literal("No active parcels"), false);
        else CarpetOrgPages.print(source, rows);
        return rows.size();
    }

    static void observe(ServerPlayer player) {
        if (player instanceof ServerBot || player.isRemoved() || player.tickCount < 2 || NOTICED.containsKey(player)
            || "false".equals(GeneralCompatConfig.commandMail)) return;
        NOTICED.put(player, true);
        try {
            var store = new CarpetOrgMailStore(player.level().getServer());
            long count = store.all().values().stream().filter(parcel -> allowed(player, parcel, Operation.COLLECT)).count();
            if (count > 0) player.sendSystemMessage(button("You have " + count + " pending parcels", "/mail list"));
        } catch (IOException | RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot check Carpet mail", failure);
        }
    }
}
