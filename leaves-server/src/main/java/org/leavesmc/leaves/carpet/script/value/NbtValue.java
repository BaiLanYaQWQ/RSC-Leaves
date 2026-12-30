// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.value;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.NbtPathArgument;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import org.leavesmc.leaves.carpet.script.ExecutionBudget;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;

/** Detached read-only snapshot. Subpaths can share the snapshot but never expose its mutable tags. */
public final class NbtValue extends Value implements ContainerValueInterface {
    private final Tag tag;

    public NbtValue(Tag tag) { this.tag = tag; }

    @Override public String getTypeString() { return "nbt"; }
    @Override public boolean getBoolean() {
        if (tag instanceof CompoundTag compound) return !compound.isEmpty();
        if (tag instanceof CollectionTag collection) return !collection.isEmpty();
        if (tag instanceof NumericTag number) return number.doubleValue() != 0;
        if (tag instanceof StringTag string) return !string.value().isEmpty();
        return true;
    }
    @Override public String getString() {
        String text = tag.toString();
        ExecutionBudget.size(text.length());
        return text;
    }
    @Override public Value clone() { return new NbtValue(tag); }
    @Override public Tag toTag(boolean force, RegistryAccess regs) { return tag.copy(); }

    private static NbtPathArgument.NbtPath path(String text) {
        StringReader reader = new StringReader(text);
        try {
            var path = NbtPathArgument.nbtPath().parse(reader);
            if (!reader.canRead()) return path;
        } catch (CommandSyntaxException ignored) {
        }
        throw new InternalExpressionException("Invalid NBT path");
    }

    private static Value decode(Tag t) {
        ExecutionBudget.step();
        if (t instanceof NumericTag number) return NumericValue.of(number.box());
        if (t instanceof StringTag string) return StringValue.of(string.value());
        return new NbtValue(t);
    }

    @Override public Value get(Value where) {
        String key = where.getString();
        try {
            var tags = path(key).get(tag);
            if (tags.isEmpty()) return NULL;
            if (tags.size() == 1 && !key.endsWith("[]")) return decode(tags.getFirst());
            return ListValue.wrap(tags.stream().map(NbtValue::decode));
        } catch (CommandSyntaxException missing) {
            return NULL;
        }
    }

    @Override public boolean has(Value where) { return path(where.getString()).countMatching(tag) > 0; }
    @Override public boolean put(Value where, Value value) { return false; }
    @Override public boolean delete(Value where) { return false; }
}
