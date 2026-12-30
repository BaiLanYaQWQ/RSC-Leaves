package org.leavesmc.leaves.carpet;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Org v1 canonical shadow receipts. Older revisions cannot overwrite newer custody. */
final class CarpetOrgShadowStore {
    private final Path file;
    private final UUID id;

    CarpetOrgShadowStore(Path root, UUID id) {
        this.id = id;
        this.file = root.resolve("carpet-org-item-shadow-receipts").resolve(id + ".nbt");
    }

    private long revision(CompoundTag state) throws IOException {
        if (!id.toString().equals(state.getStringOr("id", "")) || state.getLongOr("revision", -1) < 0)
            throw new IOException("Malformed item shadow identity " + id);
        return state.getLongOr("revision", -1);
    }

    CompoundTag latest(CompoundTag first, CompoundTag second) throws IOException {
        long a = revision(first);
        if (second == null) return first;
        long b = revision(second);
        if (a == b) for (String key : List.of("item", "count", "patch")) {
            if (!Objects.equals(first.get(key), second.get(key))) throw new IOException("Conflicting shadow revision " + id + "/" + a);
        }
        return a >= b ? first : second;
    }

    CompoundTag read() throws IOException {
        if (Files.isSymbolicLink(file) || Files.isSymbolicLink(file.getParent())) throw new IOException("Invalid shadow receipt path " + file);
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid shadow receipt " + file);
        var record = NbtIo.readCompressed(file, NbtAccounter.create(64L << 20));
        if (record.getIntOr("format", -1) != 1 || !id.toString().equals(record.getStringOr("group", "")))
            throw new IOException("Wrong item shadow receipt " + file);
        var state = record.getCompoundOrEmpty("state");
        revision(state);
        // Do not treat a still-pending foreign transfer as a second source of spendable items.
        for (var value : state.getListOrEmpty("completed")) {
            UUID token = UUID.fromString(value.asString().orElseThrow());
            var ledger = file.getParent().getParent().resolve("carpet-org-inventory-escrow").resolve(token + ".nbt");
            if (Files.isSymbolicLink(ledger.getParent()) || !Files.notExists(ledger, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Unresolved shadow transaction " + token);
        }
        return state;
    }

    void write(CompoundTag state) throws IOException {
        var previous = read();
        if (latest(state, previous) != state || previous != null && previous.equals(state)) return;
        var record = new CompoundTag();
        record.putInt("format", 1);
        record.putString("group", id.toString());
        record.put("state", state);
        Files.createDirectories(file.getParent());
        var staging = Files.createTempFile(file.getParent(), "shadow-", ".tmp");
        try {
            NbtIo.writeCompressed(record, staging);
            try (var channel = FileChannel.open(staging, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            try {
                Files.move(staging, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException fallback) {
                Files.move(staging, file, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!state.equals(read())) throw new IOException("Cannot verify shadow receipt " + id);
        } finally {
            Files.deleteIfExists(staging);
        }
    }
}
