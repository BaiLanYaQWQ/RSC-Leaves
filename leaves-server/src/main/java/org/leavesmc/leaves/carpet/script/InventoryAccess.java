// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.npc.InventoryCarrier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import org.leavesmc.leaves.carpet.script.exception.ThrowStatement;
import org.leavesmc.leaves.carpet.script.exception.Throwables;
import org.leavesmc.leaves.carpet.script.value.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.IntFunction;

import static org.leavesmc.leaves.carpet.script.LeavesScriptHost.level;

/** Main-thread reads only. Never retain a container, an entity or a live stack in an app. */
public final class InventoryAccess {
    private static final List<EquipmentSlot> EQUIPMENT = List.of(EquipmentSlot.MAINHAND, EquipmentSlot.FEET,
        EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD, EquipmentSlot.OFFHAND);

    private InventoryAccess() {}

    static void apply(Expression expression) {
        expression.addContextFunction("stack_limit", 1, (c, t, args) -> NumericValue.of(item(args.getFirst()).getMaxStackSize()));
        expression.addContextFunction("crafting_remaining_item", 1, (c, t, args) -> {
            var remainder = item(args.getFirst()).getItem().getCraftingRemainder();
            return remainder == null ? Value.NULL : snapshot(remainder.create());
        });
        expression.addContextFunction("item_list", -1, (c, t, args) -> {
            var items = level().registryAccess().lookupOrThrow(Registries.ITEM);
            if (args.isEmpty()) return ListValue.wrap(items.listElements().map(h -> name(h.key().identifier())));
            if (args.size() != 1) throw new InternalExpressionException("'item_list' takes at most one tag");
            var group = items.get(tag(args.getFirst()));
            return group.isEmpty() ? Value.NULL : ListValue.wrap(group.get().stream().map(h -> name(items.getKey(h.value()))));
        });
        expression.addContextFunction("item_tags", -1, (c, t, args) -> {
            var items = level().registryAccess().lookupOrThrow(Registries.ITEM);
            if (args.isEmpty()) return ListValue.wrap(items.getTags().map(group -> name(group.key().location())));
            var holder = item(args.getFirst()).typeHolder();
            if (args.size() == 1) return ListValue.wrap(holder.tags().map(key -> name(key.location())));
            if (args.size() != 2) throw new InternalExpressionException("'item_tags' takes an optional item and tag");
            var key = tag(args.get(1));
            return items.get(key).isEmpty() ? Value.NULL : BooleanValue.of(holder.is(key));
        });
        inventory(expression, "inventory_size", 0, (slots, args) -> NumericValue.of(slots.size));
        inventory(expression, "inventory_has_items", 0, (slots, args) -> {
            for (int i = 0; i < slots.size; i++) {
                if (!slots.read(i).isEmpty()) return Value.TRUE;
            }
            return Value.FALSE;
        });
        inventory(expression, "inventory_get", 1, (slots, args) -> {
            if (!args.isEmpty()) {
                int slot = slots.index(args.getFirst());
                return slot == slots.size ? Value.NULL : snapshot(slots.read(slot));
            }
            List<Value> result = new ArrayList<>();
            for (int i = 0; i < slots.size; i++) result.add(snapshot(slots.read(i)));
            return ListValue.wrap(result);
        });
        inventory(expression, "inventory_find", 2, (slots, args) -> {
            Item match = args.isEmpty() || args.getFirst().isNull() ? null : item(args.getFirst()).getItem();
            int start = args.size() < 2 ? 0 : slots.index(args.get(1));
            for (int i = start; i < slots.size; i++) {
                ItemStack stack = slots.read(i);
                if (match == null ? stack.isEmpty() : stack.is(match)) return NumericValue.of(i);
            }
            return Value.NULL;
        });
    }

    private static Value name(Identifier id) {
        ExecutionBudget.step();
        return StringValue.of(id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? id.getPath() : id.toString());
    }

    private static TagKey<Item> tag(Value value) {
        Identifier id = Identifier.tryParse(value.getString());
        if (id == null) throw new InternalExpressionException("Invalid item tag");
        return TagKey.create(Registries.ITEM, id);
    }

    private static ItemStack item(Value value) {
        StringReader reader = new StringReader(value.getString());
        try {
            var result = new ItemParser(level().registryAccess()).parse(reader);
            if (!reader.canRead()) return new ItemInput(result.item(), result.components()).createItemStack(1);
        } catch (CommandSyntaxException ignored) {
        }
        throw new ThrowStatement(reader.getString(), Throwables.UNKNOWN_ITEM);
    }

    public static Value held(Entity entity, List<Value> args) {
        if (args.size() > 2) throw new InternalExpressionException("'holds' takes at most one equipment slot");
        String name = args.size() == 1 ? "mainhand" : args.get(1).getString();
        for (var slot : EQUIPMENT) {
            if (slot.getName().equals(name)) {
                return entity instanceof LivingEntity living ? snapshot(living.getItemBySlot(slot)) : Value.NULL;
            }
        }
        throw new InternalExpressionException("Unknown inventory slot: " + name);
    }

    public static Value snapshot(ItemStack stack) {
        if (stack.isEmpty()) return Value.NULL;
        var ops = level().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var tag = ItemStack.CODEC.encodeStart(ops, stack)
            .getOrThrow(error -> new InternalExpressionException("Cannot encode item: " + error));
        ExecutionBudget.size(tag.sizeInBytes());
        return ListValue.of(name(stack.typeHolder().unwrapKey().orElseThrow().identifier()),
            NumericValue.of(stack.getCount()), new NbtValue(tag));
    }

    private record Slots(int size, IntFunction<ItemStack> getter) {
        ItemStack read(int index) {
            ExecutionBudget.step();
            return getter.apply(index);
        }

        int index(Value value) {
            var number = NumericValue.asNumber(value);
            long slot = number.getLong();
            if (slot < 0) slot += size;
            return Double.isFinite(number.getDouble()) && slot >= 0 && slot < size ? (int) slot : size;
        }
    }

    private static void inventory(Expression expression, String name, int extra, BiFunction<Slots, List<Value>, Value> read) {
        expression.addContextFunction(name, -1, (c, t, args) -> {
            if (args.isEmpty()) throw new InternalExpressionException("Missing inventory");
            Value first = args.getFirst();
            int offset = 1;
            Slots slots;
            if (first.isNull()) return Value.NULL;
            if (first instanceof EntityValue entity) {
                slots = entitySlots(entity.resolve());
            } else if (first instanceof StringValue) {
                String key = first.getString();
                if (key.equals("equipment") || key.equals("enderchest")) {
                    if (args.size() < 2) throw new InternalExpressionException("Missing inventory owner");
                    offset = 2;
                    Entity owner = args.get(1) instanceof EntityValue entity ? entity.resolve() : player(args.get(1).getString());
                    slots = key.equals("equipment") ? equipment(owner) : enderChest(owner);
                } else if (key.startsWith("enderchest_")) {
                    slots = enderChest(player(key.substring("enderchest_".length())));
                } else {
                    slots = entitySlots(player(key));
                }
            } else {
                var target = WorldAccess.target(args, false, 0, extra);
                offset = target.next();
                slots = blockSlots(target.position());
            }
            if (args.size() > offset + extra) throw new InternalExpressionException("Too many arguments for " + name);
            return slots == null ? Value.NULL : read.apply(slots, args.subList(offset, args.size()));
        });
    }

    private static @Nullable Player player(String name) {
        return level().getServer().getPlayerList().getPlayerByName(name);
    }

    private static @Nullable Slots enderChest(@Nullable Entity entity) {
        return entity instanceof Player player ? container(player.getEnderChestInventory()) : null;
    }

    private static @Nullable Slots equipment(@Nullable Entity entity) {
        return entity instanceof LivingEntity living ?
            new Slots(EQUIPMENT.size(), slot -> living.getItemBySlot(EQUIPMENT.get(slot))) : null;
    }

    private static @Nullable Slots entitySlots(@Nullable Entity entity) {
        if (entity instanceof Player player) return container(player.getInventory());
        if (entity instanceof Container inventory) return container(inventory);
        if (entity instanceof InventoryCarrier carrier) return container(carrier.getInventory());
        if (entity instanceof AbstractHorse horse) return container(horse.inventory);
        return equipment(entity);
    }

    // Even getItem() can unpack loot. Check each half before creating a compound container.
    private static boolean pendingLoot(Container inventory) {
        return inventory instanceof RandomizableContainer loot && loot.getLootTable() != null
            || inventory instanceof ContainerEntity vehicle && vehicle.getContainerLootTable() != null;
    }

    private static @Nullable Slots container(Container inventory) {
        return pendingLoot(inventory) ? null : new Slots(inventory.getContainerSize(), inventory::getItem);
    }

    private static @Nullable Slots blockSlots(BlockPos pos) {
        var chunk = WorldAccess.requireLoaded(pos);
        if (!(chunk.getBlockEntities().get(pos) instanceof Container self)) return null;
        var state = chunk.getBlockState(pos);
        if (!(state.getBlock() instanceof ChestBlock) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
            return container(self);
        }
        BlockPos otherPos = ChestBlock.getConnectedBlockPos(pos, state);
        var otherChunk = WorldAccess.requireLoaded(otherPos);
        var other = otherChunk.getBlockState(otherPos);
        ChestType type = state.getValue(ChestBlock.TYPE);
        if (!other.is(state.getBlock()) || other.getValue(ChestBlock.TYPE) != type.getOpposite()
            || other.getValue(ChestBlock.FACING) != state.getValue(ChestBlock.FACING)
            || !(otherChunk.getBlockEntities().get(otherPos) instanceof Container partner)
            || pendingLoot(self) || pendingLoot(partner)) return null;
        return container(type == ChestType.RIGHT ? new CompoundContainer(self, partner) : new CompoundContainer(partner, self));
    }
}
