// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceArgument;
import net.minecraft.commands.arguments.blocks.BlockPredicateArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.item.ItemPredicateArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.allay.Allay;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;

public final class CarpetOrgFinder {
    private CarpetOrgFinder() {
    }

    static final int DEFAULT_HORIZONTAL_RADIUS = 128;
    private static final SuggestionProvider<CommandSourceStack> RADII = (context, builder) -> SharedSuggestionProvider.suggest(new String[]{"64", "128", "256", "512"}, builder);

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext access) {
        var root = Commands.literal("finder").requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandFinder));
        var blocks = Commands.argument("blockState", BlockPredicateArgument.blockPredicate(access)).executes(context -> world(context, Kind.BLOCK, DEFAULT_HORIZONTAL_RADIUS, false));
        blocks.then(Commands.argument("radius", IntegerArgumentType.integer(0, 512)).suggests(RADII).executes(context -> world(context, Kind.BLOCK, IntegerArgumentType.getInteger(context, "radius"), false)));
        blocks.then(Commands.literal("from").then(Commands.argument("from", BlockPosArgument.blockPos()).then(Commands.literal("to").then(Commands.argument("to", BlockPosArgument.blockPos()).executes(context -> world(context, Kind.BLOCK, 0, true))))));
        root.then(Commands.literal("block").requires(source -> CarpetOrgPermissions.allowed(source, "finder.block")).then(blocks));
        var items = Commands.argument("itemStack", ItemPredicateArgument.itemPredicate(access)).executes(context -> world(context, Kind.ITEM, DEFAULT_HORIZONTAL_RADIUS, false));
        items.then(Commands.argument("radius", IntegerArgumentType.integer(0, 512)).suggests(RADII).executes(context -> world(context, Kind.ITEM, IntegerArgumentType.getInteger(context, "radius"), false)));
        var itemFrom = Commands.literal("from");
        itemFrom.then(Commands.argument("from", BlockPosArgument.blockPos())
                .then(Commands.literal("to").then(Commands.argument("to", BlockPosArgument.blockPos())
                        .executes(context -> world(context, Kind.ITEM, 0, true)))));
        itemFrom.then(Commands.literal("offline_player").requires(CarpetOrgFinderOffline::allowed).executes(context -> CarpetOrgFinderOffline.start(context, itemPredicate(context), false)));
        items.then(itemFrom);
        root.then(Commands.literal("item").requires(source -> CarpetOrgPermissions.allowed(source, "finder.item")).then(items));
        var trade = Commands.argument("itemStack", ItemPredicateArgument.itemPredicate(access)).executes(context -> world(context, Kind.TRADE, DEFAULT_HORIZONTAL_RADIUS, false));
        trade.then(Commands.argument("radius", IntegerArgumentType.integer(0, 512)).suggests(RADII).executes(context -> world(context, Kind.TRADE, IntegerArgumentType.getInteger(context, "radius"), false)));
        var books = Commands.argument("enchantment", ResourceArgument.resource(access, Registries.ENCHANTMENT)).executes(context -> world(context, Kind.BOOK, DEFAULT_HORIZONTAL_RADIUS, false));
        books.then(Commands.argument("radius", IntegerArgumentType.integer(0, 512)).suggests(RADII).executes(context -> world(context, Kind.BOOK, IntegerArgumentType.getInteger(context, "radius"), false)));
        root.then(Commands.literal("trade").requires(source -> CarpetOrgPermissions.allowed(source, "finder.trade")).then(Commands.literal("item").then(trade)).then(Commands.literal("enchanted_book").then(books)));

        root.then(Commands.literal("worldEater").requires(source -> hidden() && CarpetOrgPermissions.allowed(source, "finder.worldEater"))
            .then(Commands.argument("from", BlockPosArgument.blockPos()).then(Commands.argument("to", BlockPosArgument.blockPos())
                .executes(context -> world(context, Kind.WORLD_EATER, 0, true)))));
        root.then(Commands.literal("xp").requires(source -> hidden() && CarpetOrgFinderOffline.allowed(source))
            .then(Commands.literal("from").then(Commands.literal("offline_player")
                .executes(context -> CarpetOrgFinderOffline.start(context, null, true)))));
        root.then(Commands.literal("stop").executes(context -> {
            ServerPlayer player = context.getSource().getPlayerOrException();
            if (TASKS.remove(player) == null) return 0;
            player.sendSystemMessage(Component.literal("Finder stopped"));
            return 1;
        }));
        dispatcher.register(root);
    }

    private static final class Hidden {
        static final boolean ENABLED = read();
        private static boolean read() {
            var file = java.nio.file.Path.of("config", "carpetorgaddition", "carpet-org-addition.json");
            if (!java.nio.file.Files.isRegularFile(file)) return false;
            try (var reader = java.nio.file.Files.newBufferedReader(file)) {
                var json = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
                return json.has("enableHiddenFunction") && json.get("enableHiddenFunction").getAsBoolean();
            } catch (java.io.IOException | RuntimeException failure) {
                com.mojang.logging.LogUtils.getLogger().warn("Cannot read Carpet Org settings", failure);
                return false;
            }
        }
    }

    public static boolean hidden() { return Hidden.ENABLED; }

    private static String argument(CommandContext<CommandSourceStack> context, String name) {
        return context.getNodes().stream().filter(node -> node.getNode() instanceof com.mojang.brigadier.tree.ArgumentCommandNode<?, ?>
            && node.getNode().getName().equals(name)).map(node -> node.getRange().get(context.getInput())).findFirst().orElse("");
    }

    static java.util.function.Predicate<net.minecraft.world.item.ItemStack> itemPredicate(CommandContext<CommandSourceStack> context) {
        var nativePredicate = ItemPredicateArgument.getItemPredicate(context, "itemStack");
        String input = argument(context, "itemStack");
        return input.equals("*") || input.equals("*[]") ? stack -> !stack.isEmpty() && nativePredicate.test(stack) : nativePredicate;
    }

    private enum Kind { BLOCK, WORLD_EATER, ITEM, TRADE, BOOK }

    interface Query {
        int slice(ServerPlayer player, long deadline);
    }

    private static final int LIMIT = 30_000;
    private static final Map<ServerPlayer, Query> TASKS = new java.util.WeakHashMap<>();

    static int start(CommandSourceStack source, Query query) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!CarpetOrgCommands.controls(source, player) || TASKS.putIfAbsent(player, query) != null) {
            source.sendFailure(Component.literal("Finish or stop the previous finder query first"));
            return 0;
        }
        return 1;
    }

    private static int world(CommandContext<CommandSourceStack> context, Kind kind, int radius, boolean area) throws CommandSyntaxException {
        var source = context.getSource();
        var player = source.getPlayerOrException();
        try {
            var level = player.level();
            CarpetOrgFinderBounds bounds;
            if (area) {
                BlockPos from = BlockPosArgument.getBlockPos(context, "from");
                BlockPos to = BlockPosArgument.getBlockPos(context, "to");
                bounds = kind == Kind.ITEM ? CarpetOrgFinderBounds.ofEntities(level, from, to) : CarpetOrgFinderBounds.of(level, from, to);
            } else bounds = CarpetOrgFinderBounds.radius(level, player.blockPosition(), radius);
            var block = kind == Kind.BLOCK ? BlockPredicateArgument.getBlockPredicate(context, "blockState") : null;
            var item = kind == Kind.ITEM || kind == Kind.TRADE ? itemPredicate(context) : null;
            Holder<Enchantment> enchantment = kind == Kind.BOOK ? ResourceArgument.getEnchantment(context, "enchantment") : null;
            String expression = argument(context, kind == Kind.BLOCK ? "blockState" : kind == Kind.BOOK ? "enchantment" : "itemStack");
            return start(source, new Search(player, bounds, kind, block, item, enchantment == null ? Set.of() : Set.of(enchantment), expression, null));
        } catch (IllegalArgumentException failure) {
            source.sendFailure(Component.literal(failure.getMessage()));
            return 0;
        }
    }

    static void searchByName(ServerPlayer player, CarpetOrgFinderByName.Request request) throws CommandSyntaxException {
        if (player.hasDisconnected() || player.isRemoved()) return;
        var source = player.createCommandSourceStack();
        String permission = switch (request.type()) {
            case "trade_item", "trade_enchanted_book" -> "finder.trade";
            case "offline_player_item" -> "finder.item.from.offline_player";
            default -> "finder." + request.type();
        };
        if (!CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandFinder)
                || !CarpetOrgPermissions.allowed(source, permission)
                || "offline_player_item".equals(request.type()) && !CarpetOrgFinderOffline.allowed(source)) {
            source.sendFailure(CarpetOrgTranslations.forSource(source).message(
                    "carpet-org-addition.operation.insufficient_permissions", "Insufficient permissions!"));
            return;
        }
        var bounds = CarpetOrgFinderBounds.radius(player.level(), player.blockPosition(), request.range());
        if ("trade_enchanted_book".equals(request.type())) {
            var registry = player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            Set<Holder<Enchantment>> targets = new java.util.LinkedHashSet<>();
            for (var id : request.ids()) registry.get(id).ifPresent(targets::add);
            if (!targets.isEmpty()) start(source, new Search(player, bounds, Kind.BOOK, null, null, targets, request.name(), null));
        } else if ("block".equals(request.type())) {
            var targets = request.ids().stream().map(net.minecraft.core.registries.BuiltInRegistries.BLOCK::getOptional)
                .flatMap(java.util.Optional::stream).collect(java.util.stream.Collectors.toUnmodifiableSet());
            if (!targets.isEmpty()) start(source, new Search(player, bounds, Kind.BLOCK, block -> targets.contains(block.getState().getBlock()),
                null, Set.of(), request.name(), state -> !state.isAir() && targets.contains(state.getBlock())));
        } else {
            var targets = request.ids().stream().map(net.minecraft.core.registries.BuiltInRegistries.ITEM::getOptional)
                .flatMap(java.util.Optional::stream).collect(java.util.stream.Collectors.toUnmodifiableSet());
            if (targets.isEmpty()) return;
            java.util.function.Predicate<ItemStack> filter = stack -> !stack.isEmpty() && targets.contains(stack.getItem());
            if ("offline_player_item".equals(request.type())) {
                CarpetOrgFinderOffline.start(source, filter, false);
            } else {
                var kind = "trade_item".equals(request.type()) ? Kind.TRADE : Kind.ITEM;
                start(source, new Search(player, bounds, kind, null, filter, Set.of(), request.name(), null));
            }
        }
    }

    public static boolean running(ServerPlayer player) {
        return TASKS.containsKey(player);
    }

    /** Advances only the player's own query. A pending result is -1, completed results return their count. */
    public static int tick(ServerPlayer player) {
        var query = TASKS.get(player);
        if (query == null) return 0;
        if (player.hasDisconnected() || player.isRemoved() || !CarpetCommandPermissions.canUse(player.createCommandSourceStack(), GeneralCompatConfig.commandFinder)) {
            TASKS.remove(player);
            return 0;
        }
        try {
            int result = query.slice(player, System.nanoTime() + 1_500_000L);
            if (result >= 0) TASKS.remove(player);
            return result;
        } catch (RuntimeException failure) {
            TASKS.remove(player);
            player.sendSystemMessage(Component.literal("Finder stopped: " + failure.getMessage()));
            return 0;
        }
    }

    static Component position(BlockPos position) {
        String text = position.getX() + " " + position.getY() + " " + position.getZ();
        return Component.literal("[" + text + "]").withStyle(style -> style.withColor(ChatFormatting.GREEN).withClickEvent(new ClickEvent.CopyToClipboard(text)));
    }

    static boolean worldEater(ServerLevel world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (state.is(Blocks.BEDROCK) || state.isAir() || state.getBlock() instanceof LiquidBlock || state.getPistonPushReaction() == PushReaction.POPPED)
            return false;
        if (state.getBlock().getExplosionResistance() > 17) return true;
        boolean wet = !state.getFluidState().isEmpty();
        if (wet && (state.getBlock() instanceof BaseEntityBlock || state.getPistonPushReaction() == PushReaction.IMMOVEABLE))
            return true;
        if (!wet) return false;
        for (int offset = 1; offset <= 8; offset++) {
            PushReaction reaction = world.getBlockState(pos.below(offset)).getPistonPushReaction();
            if (reaction == PushReaction.IMMOVEABLE) return true;
            if (reaction == PushReaction.POPPED) return false;
        }
        return true;
    }

    record BookTrade(Holder<Enchantment> enchantment, int level) {
        Component displayName() {
            Component name = Enchantment.getFullname(enchantment, level);
            return enchantment.unwrapKey().map(key -> (Component) name.copy().withStyle(style ->
                    style.withHoverEvent(new HoverEvent.ShowText(Component.literal(key.identifier().toString()))))).orElse(name);
        }
    }

    static boolean collectBookTrade(ItemStack result, int slot, Set<Holder<Enchantment>> wanted, Map<BookTrade, List<Integer>> groups) {
        if (!result.is(Items.ENCHANTED_BOOK)) return false;
        ItemEnchantments stored = result.get(DataComponents.STORED_ENCHANTMENTS);
        if (stored == null) return false;
        boolean matched = false;
        for (var entry : stored.entrySet()) {
            if (!wanted.contains(entry.getKey())) continue;
            groups.computeIfAbsent(new BookTrade(entry.getKey(), entry.getIntValue()), ignored -> new ArrayList<>()).add(slot);
            matched = true;
        }
        return matched;
    }


    private record Row(BlockPos pos, long count, Component text) {}

    private static final class Search implements Query {
        private final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> levelKey;
        private final BlockPos origin;
        private final CarpetOrgFinderBounds bounds;
        private final Kind kind;
        private final java.util.function.Predicate<BlockInWorld> block;
        private final java.util.function.Predicate<BlockState> palette;
        private final java.util.function.Predicate<ItemStack> item;
        private final Set<Holder<Enchantment>> enchantments;
        private final String expression;
        private final Map<BlockPos, Block> blocks = new java.util.LinkedHashMap<>();
        private final List<Row> rows = new java.util.ArrayList<>();
        private int cx, cz, section;
        private long total;
        private int lastProgress = -1;

        Search(ServerPlayer player, CarpetOrgFinderBounds bounds, Kind kind, java.util.function.Predicate<BlockInWorld> block,
               java.util.function.Predicate<ItemStack> item, Set<Holder<Enchantment>> enchantments, String expression, java.util.function.Predicate<BlockState> states) {
            this.origin = player.blockPosition().immutable();
            this.levelKey = player.level().dimension();
            this.bounds = bounds;
            this.kind = kind;
            this.block = block;
            this.item = item;
            this.enchantments = enchantments;
            this.expression = expression;
            this.cx = bounds.minX() >> 4;
            this.cz = bounds.minZ() >> 4;
            this.section = bounds.minY() >> 4;
            String raw = expression.split("[\\[{]", 2)[0];
            var id = net.minecraft.resources.Identifier.tryParse(raw);
            var requested = kind == Kind.BLOCK && id != null ? net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(id).orElse(null) : null;
            palette = states != null ? states : state -> !state.isAir() && (requested == null || state.is(requested));
        }

        @Override
        public int slice(ServerPlayer player, long deadline) {
            ServerLevel level = player.level().getServer().getLevel(levelKey);
            if (level == null) throw new IllegalStateException("Search level unloaded");
            while (!bounds.empty() && cz <= (bounds.maxZ() >> 4)) {
                var chunk = level.getChunkIfLoaded(cx, cz);
                if (chunk == null) advance();
                else if (kind == Kind.BLOCK || kind == Kind.WORLD_EATER) {
                    scanSection(level, chunk);
                    if (++section > (bounds.maxY() >> 4)) advance();
                } else {
                    scanEntities(level, chunk);
                    advance();
                }
                if (System.nanoTime() >= deadline) {
                    int width = (bounds.maxX() >> 4) - (bounds.minX() >> 4) + 1;
                    int completed = (cz - (bounds.minZ() >> 4)) * width + cx - (bounds.minX() >> 4);
                    int percent = 100 * completed / (width * ((bounds.maxZ() >> 4) - (bounds.minZ() >> 4) + 1));
                    if (percent != lastProgress) player.sendOverlayMessage(Component.literal("Finder " + percent + "%"));
                    lastProgress = percent;
                    return -1;
                }
            }
            if (!blocks.isEmpty()) {
                for (var group : CarpetOrgFinderStatistics.groups(blocks, origin)) {
                    rows.add(new Row(group.center(), group.positions().size(), Component.empty().append(position(group.center()))
                        .append(" ").append(group.block().getName()).append(" ×" + group.positions().size())));
                }
            }
            rows.sort(java.util.Comparator.comparingDouble(row -> row.pos.distSqr(origin)));
            player.sendSystemMessage(Component.literal("Finder " + expression + " ×" + total));
            CarpetOrgPages.print(player.createCommandSourceStack(), rows.stream().map(Row::text).toList());
            return (int) Math.min(Integer.MAX_VALUE, total);
        }

        private void advance() {
            section = bounds.minY() >> 4;
            if (++cx > (bounds.maxX() >> 4)) {
                cx = bounds.minX() >> 4;
                cz++;
            }
        }

        private void scanSection(ServerLevel level, net.minecraft.world.level.chunk.LevelChunk chunk) {
            var data = chunk.getSection(level.getSectionIndex(section << 4));
            if (data.hasOnlyAir() || !data.maybeHas(palette)) return;
            var mutable = new BlockPos.MutableBlockPos();
            int maxX = Math.min(bounds.maxX(), cx * 16 + 15), maxZ = Math.min(bounds.maxZ(), cz * 16 + 15);
            int maxY = Math.min(bounds.maxY(), section * 16 + 15);
            for (int x = Math.max(bounds.minX(), cx * 16); x <= maxX; x++) {
                for (int z = Math.max(bounds.minZ(), cz * 16); z <= maxZ; z++) {
                    for (int y = Math.max(bounds.minY(), section * 16); y <= maxY; y++) {
                        var state = data.getBlockState(x & 15, y & 15, z & 15);
                        if (!palette.test(state)) continue;
                        mutable.set(x, y, z);
                        if (kind == Kind.WORLD_EATER ? worldEater(level, mutable) : block.test(new BlockInWorld(level, mutable, false))) {
                            blocks.put(mutable.immutable(), state.getBlock());
                            if (++total > LIMIT) throw new IllegalArgumentException("More than " + LIMIT + " blocks match");
                        }
                    }
                }
            }
        }

        private void scanEntities(ServerLevel level, net.minecraft.world.level.chunk.LevelChunk chunk) {
            if (kind == Kind.ITEM) {
                for (var blockEntity : List.copyOf(chunk.getBlockEntities().values())) {
                    BlockPos pos = blockEntity.getBlockPos();
                    if (!bounds.contains(pos) || blockEntity.isRemoved()) continue;
                    if (blockEntity instanceof net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity loot && loot.getLootTable() != null) continue;
                    Container inventory = switch (blockEntity) {
                        case Container contents -> contents;
                        case BrushableBlockEntity brushable when brushable.lootTable == null -> new SimpleContainer(brushable.getItem());
                        case LecternBlockEntity lectern -> new SimpleContainer(lectern.getBook());
                        case CampfireBlockEntity campfire -> new SimpleContainer(campfire.getItems().toArray(ItemStack[]::new));
                        default -> null;
                    };
                    if (inventory != null) count(inventory, pos, blockEntity instanceof BaseContainerBlockEntity named
                        ? named.getName() : blockEntity.getBlockState().getBlock().getName());
                }
            }
            var area = bounds.box().intersect(new net.minecraft.world.phys.AABB(cx * 16D, bounds.minY(), cz * 16D,
                cx * 16D + 16, bounds.maxY() + 1D, cz * 16D + 16));
            for (var entity : level.getEntitiesOfClass(Entity.class, area)) {
                BlockPos pos = entity.blockPosition();
                if (entity.isRemoved() || (pos.getX() >> 4) != cx || (pos.getZ() >> 4) != cz || !bounds.contains(pos)) continue;
                if (kind == Kind.ITEM) {
                    Container inventory = switch (entity) {
                        case ItemEntity drop -> new SimpleContainer(drop.getItem());
                        case org.leavesmc.leaves.bot.ServerBot bot when bot.isCarpetBot() -> bot.getInventory();
                        case net.minecraft.world.entity.vehicle.ContainerEntity container -> container;
                        case ItemFrame frame -> new SimpleContainer(frame.getItem());
                        case Villager villager when GeneralCompatConfig.openVillagerInventory -> villager.getInventory();
                        case AbstractChestedHorse horse when horse.hasChest() -> horse.inventory;
                        case Allay allay -> new SimpleContainer(allay.getMainHandItem());
                        default -> null;
                    };
                    if (inventory != null) count(inventory, pos, entity.getName());
                } else if (entity instanceof AbstractVillager trader) {
                    var offers = trader.getOffers();
                    if (kind == Kind.BOOK) {
                        var groups = new java.util.LinkedHashMap<BookTrade, List<Integer>>();
                        for (int i = 0; i < offers.size(); i++) collectBookTrade(offers.get(i).getResult(), i + 1, enchantments, groups);
                        groups.forEach((book, slots) -> trade(trader, book.displayName(), slots));
                    } else {
                        var slots = new java.util.ArrayList<Integer>();
                        for (int i = 0; i < offers.size(); i++) if (item.test(offers.get(i).getResult())) slots.add(i + 1);
                        if (!slots.isEmpty()) trade(trader, Component.literal(expression), slots);
                    }
                }
            }
        }

        private void count(Container inventory, BlockPos pos, Component title) {
            var stats = CarpetOrgFinderStatistics.count(inventory, item);
            if (stats.total() == 0) return;
            add(new Row(pos.immutable(), stats.total(), Component.empty().append(position(pos)).append(" ").append(title)
                .append(" ×" + stats.total() + (stats.nested().isEmpty() ? "" : " (nested)"))));
        }

        private void trade(AbstractVillager trader, Component title, List<Integer> slots) {
            add(new Row(trader.blockPosition().immutable(), slots.size(), Component.empty().append(position(trader.blockPosition()))
                .append(" ").append(trader.getName()).append(" ").append(title).append(" " + slots)));
        }

        private void add(Row row) {
            if (rows.size() >= LIMIT) throw new IllegalStateException("Too many finder results");
            rows.add(row);
            total = Math.addExact(total, row.count);
        }
    }
}
