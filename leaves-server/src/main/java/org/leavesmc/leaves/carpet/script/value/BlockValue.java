// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.value;

import net.minecraft.core.GlobalPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** A script may keep a snapshot in a global. Never keep a world, chunk or block entity with it. */
public final class BlockValue extends Value {
    private final BlockState state;
    private final @Nullable GlobalPos location;

    public BlockValue(BlockState state, @Nullable GlobalPos location) {
        this.state = state;
        this.location = location;
    }

    public BlockState state() { return state; }
    public @Nullable GlobalPos location() { return location; }

    @Override
    public String getString() {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? id.getPath() : id.toString();
    }

    @Override public boolean getBoolean() { return !state.isAir(); }
    @Override public String getTypeString() { return "block"; }
    @Override public BlockValue clone() { return new BlockValue(state, location); }

    @Override
    public Tag toTag(boolean force, RegistryAccess regs) {
        if (!force) throw new IncompatibleTypeException(this);
        CompoundTag tag = new CompoundTag();
        tag.put("BlockState", NbtUtils.writeBlockState(state));
        return tag;
    }
}
