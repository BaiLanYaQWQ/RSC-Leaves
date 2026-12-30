package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/** Read one immutable file snapshot at a time. All game objects stay on the main thread. */
final class CarpetOrgFinderOffline implements CarpetOrgFinder.Query {
    private static final Identifier TAKE_XP = Identifier.fromNamespaceAndPath("carpet-org-addition", "take_offline_experience");
    private static final Identifier OPEN = Identifier.fromNamespaceAndPath("carpet-org-addition", "open_inventory");
    private static final Identifier QUERY_NAME = Identifier.fromNamespaceAndPath("carpet-org-addition", "query_player_name");
    private final Path directory;
    private final Predicate<ItemStack> filter;
    private final boolean experience;
    private final List<Component> rows = new ArrayList<>();
    private CompletableFuture<List<UUID>> listing;
    private Iterator<UUID> files;
    private NameAndId target;
    private CompletableFuture<CompoundTag> pending;
    private BigInteger total = BigInteger.ZERO;

    private CarpetOrgFinderOffline(Path directory, Predicate<ItemStack> filter, boolean experience) {
        this.directory = directory;
        this.filter = filter;
        this.experience = experience;
    }

    static boolean allowed(CommandSourceStack source) {
        var player = source.getPlayer();
        String mode = GeneralCompatConfig.playerCommandOpenPlayerInventoryOption;
        return player != null && Commands.LEVEL_GAMEMASTERS.check(player.permissions())
            && ("all_player".equals(mode) || "non_whitelist".equals(mode))
            && CarpetCommandPermissions.canUse(source, GeneralCompatConfig.playerCommandOpenPlayerInventory)
            && CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandFinder)
            && CarpetOrgPermissions.allowed(source, "finder.item")
            && CarpetOrgPermissions.allowed(source, "finder.item.from.offline_player");
    }

    static int start(CommandContext<CommandSourceStack> context, Predicate<ItemStack> filter, boolean experience) throws CommandSyntaxException {
        return start(context.getSource(), filter, experience);
    }

    static int start(CommandSourceStack source, Predicate<ItemStack> filter, boolean experience) throws CommandSyntaxException {
        if (!allowed(source)) return 0;
        Path directory = source.getServer().getPlayerList().playerIo.getPlayerDir().toPath();
        return CarpetOrgFinder.start(source, new CarpetOrgFinderOffline(directory, filter, experience));
    }

    private static List<UUID> list(Path directory) {
        List<UUID> ids = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(directory, "*.dat")) {
            for (Path file : stream) {
                String name = file.getFileName().toString();
                if (name.length() != 40) continue;
                try {
                    UUID id = UUID.fromString(name.substring(0, 36));
                    if (name.equals(id + ".dat")) ids.add(id);
                } catch (IllegalArgumentException ignored) {
                    // Only accept canonical player save names.
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return ids;
    }

    private static CompoundTag read(Path file) {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return null;
        try {
            return NbtIo.readCompressed(file, NbtAccounter.create(64L << 20));
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    @Override
    public int slice(ServerPlayer player, long deadline) {
        if (!allowed(player.createCommandSourceStack())) return 0;
        if (listing == null) listing = CompletableFuture.supplyAsync(() -> list(directory), net.minecraft.util.Util.ioPool());
        if (!listing.isDone()) return -1;
        if (files == null) files = listing.join().iterator();
        if (pending != null) {
            if (!pending.isDone()) return -1;
            var data = pending.join();
            pending = null;
            if (data != null && CarpetFakeOfflineInventory.allowed(player, target)
                    && target.id().equals(data.read("UUID", UUIDUtil.CODEC).orElse(null))
                    && NbtUtils.getDataVersion(data) == ca.spottedleaf.dataconverter.minecraft.util.Version.getCurrentVersion()) {
                if (experience) {
                    var amount = CarpetOrgExperience.read(data.getIntOr("XpLevel", 0), data.getFloatOr("XpP", 0));
                    if (amount.signum() > 0) {
                        total = total.add(amount);
                        var line = Component.empty().append(name(target)).append(" XP ×" + amount);
                        if (CarpetOrgOfflineExperience.available(player)) line.append(button(TAKE_XP, target.id(), false, " [Take]"));
                        rows.add(line);
                    }
                } else {
                    try {
                        var effective = CarpetOrgOfflineShadows.effective(player.level().getServer(), data);
                        add(player, effective, false);
                        add(player, effective, true);
                    } catch (IOException | RuntimeException failure) {
                        com.mojang.logging.LogUtils.getLogger().warn("Skipped unresolved offline inventory {}", target.id(), failure);
                    }
                }
            }
        }
        if (rows.size() > 30_000) throw new IllegalStateException("Too many offline matches");
        while (files.hasNext()) {
            UUID id = files.next();
            target = player.level().getServer().services().nameToIdCache().get(id).orElseGet(() -> new NameAndId(id, id.toString()));
            if (CarpetFakeOfflineInventory.allowed(player, target)) {
                Path file = directory.resolve(id + ".dat");
                pending = CompletableFuture.supplyAsync(() -> read(file), net.minecraft.util.Util.ioPool());
                return -1;
            }
            if (System.nanoTime() >= deadline) return -1;
        }
        player.sendSystemMessage(Component.literal("Finder offline ×" + total));
        CarpetOrgPages.print(player.createCommandSourceStack(), rows);
        return total.min(BigInteger.valueOf(Integer.MAX_VALUE)).intValue();
    }

    private void add(ServerPlayer player, CompoundTag data, boolean ender) {
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var items = new ArrayList<ItemStack>();
        for (var tag : data.getListOrEmpty(ender ? "EnderItems" : "Inventory")) {
            ItemStackWithSlot.CODEC.parse(ops, tag).result().filter(item -> item.isValidInContainer(ender ? 54 : 36))
                .ifPresent(item -> items.add(item.stack()));
        }
        if (!ender) {
            var gear = data.getCompoundOrEmpty("equipment");
            for (String slot : List.of("head", "chest", "legs", "feet", "offhand")) {
                if (gear.contains(slot)) ItemStack.CODEC.parse(ops, gear.get(slot)).result().ifPresent(items::add);
            }
        }
        long count = CarpetOrgFinderStatistics.count(new SimpleContainer(items.toArray(ItemStack[]::new)), filter).total();
        if (count < 1) return;
        total = total.add(BigInteger.valueOf(count));
        rows.add(Component.empty().append(name(target)).append(ender ? " Ender chest ×" : " Inventory ×")
            .append(Long.toString(count)).append(button(OPEN, target.id(), ender, " [O]")));
    }

    private static Component name(NameAndId target) {
        var name = Component.literal(target.name());
        if (target.name().equals(target.id().toString())) name.append(button(QUERY_NAME, target.id(), false, " [?]"));
        return name;
    }

    private static Component button(Identifier id, UUID uuid, boolean ender, String label) {
        var data = new CompoundTag();
        data.putString("uuid", uuid.toString());
        data.putBoolean("ender", ender);
        data.putString("inventory_type", ender ? "ender_chest" : "inventory");
        data.putInt("data_version", 1);
        data.putInt("minecraft_data_version", net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version());
        data.putString("action_source", "CHAT");
        return Component.literal(label).withStyle(style -> style.withClickEvent(new ClickEvent.Custom(id, Optional.of(data))));
    }

    static boolean customClick(ServerPlayer player, Identifier id, Optional<Tag> payload) {
        if (!OPEN.equals(id) && !QUERY_NAME.equals(id) && !TAKE_XP.equals(id)) return false;
        var source = player.createCommandSourceStack();
        if (!org.leavesmc.leaves.LeavesConfig.protocol.leavesCarpetSupport
                || !(payload.orElse(null) instanceof CompoundTag data) || !allowed(source)
                || !CarpetOrgPages.acceptVersion(player, data)) return true;
        UUID uuid;
        try {
            uuid = UUID.fromString(data.getStringOr("uuid", ""));
        } catch (IllegalArgumentException invalid) {
            return true;
        }
        var known = source.getServer().services().nameToIdCache().get(uuid);
        if (TAKE_XP.equals(id)) {
            if (!CarpetOrgOfflineExperience.take(player, known.orElseGet(() -> new NameAndId(uuid, uuid.toString())))) {
                player.sendSystemMessage(Component.literal("Offline experience unavailable"));
            }
        } else if (QUERY_NAME.equals(id)) {
            player.sendSystemMessage(Component.literal(known.map(NameAndId::name).orElse(uuid.toString())));
        } else if (CarpetCommandPermissions.canUse(source, FakePlayerCompatConfig.commandPlayer)) {
            boolean ender = data.getBooleanOr("ender", data.getStringOr("inventory_type", "").equals("ender_chest"));
            CarpetFakeOfflineInventory.open(player, uuid.toString(), ender);
        }
        return true;
    }
}
