// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine's Carpet Org canMineSpawner with Paper drop and NBT permission checks.
package org.leavesmc.leaves.carpet;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTagVisitor;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Spawner;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.TrialSpawnerBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.level.storage.TagValueOutput;

public final class CarpetSpawnerDrops {
    private static final String SIGNATURE = "leaves:carpet_spawner";

    private CarpetSpawnerDrops() {
    }

    public static boolean hasSilkTouch(ItemStack stack) {
        for (var entry : stack.getEnchantments().entrySet()) {
            if (entry.getKey().is(Enchantments.SILK_TOUCH) && entry.getIntValue() > 0) return true;
        }
        return false;
    }

    public static void drop(ServerLevel level, BlockPos pos, BlockState state, BlockEntity blockEntity) {
        if (!(blockEntity instanceof Spawner)) return;
        ItemStack item = new ItemStack(state.getBlock().asItem());
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        blockEntity.saveCustomOnly(output);
        BlockItem.setBlockEntityData(item, blockEntity.getType(), output);
        item.applyComponents(blockEntity.collectComponents());
        if (state.getBlock() instanceof TrialSpawnerBlock) {
            item.set(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY.with(TrialSpawnerBlock.OMINOUS, state));
        }
        if (item.has(DataComponents.BLOCK_ENTITY_DATA)) {
            byte[] signature = level.getServer().getDataStorage().computeIfAbsent(SigningKey.TYPE).sign(item);
            CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> tag.putByteArray(SIGNATURE, signature));
        }
        Block.popResource(level, pos, item);
    }

    /** Only server-generated drops may restore a normally restricted block entity without OP permission. */
    public static boolean verified(SavedDataStorage storage, ItemStack item, BlockEntity target) {
        if (!(target instanceof Spawner) || !item.is(target.getBlockState().getBlock().asItem())) return false;
        var data = item.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null || data.type() != target.getType()) return false;
        var signature = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getByteArray(SIGNATURE);
        if (signature.isEmpty() || signature.get().length != 32) return false;
        SigningKey key = storage.get(SigningKey.TYPE);
        return key != null && MessageDigest.isEqual(signature.get(), key.sign(item));
    }

    // This key belongs to the save, so carrying mined items between its dimensions works after a restart.
    private static final class SigningKey extends SavedData {
        private static final String ALGORITHM = "HmacSHA256";
        private static final Codec<SigningKey> CODEC = Codec.BYTE_BUFFER.comapFlatMap(buffer -> {
            if (buffer.remaining() != 32) return DataResult.error(() -> "Invalid spawner key length");
            byte[] bytes = new byte[32];
            buffer.duplicate().get(bytes);
            return DataResult.success(new SigningKey(bytes));
        }, (SigningKey data) -> ByteBuffer.wrap(data.key.getEncoded())).fieldOf("key").codec();
        private static final SavedDataType<SigningKey> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("leaves", "carpet_spawner"), SigningKey::create, CODEC, DataFixTypes.NONE
        );

        private final SecretKeySpec key;

        private SigningKey(byte[] bytes) {
            this.key = new SecretKeySpec(bytes, ALGORITHM);
        }

        private static SigningKey create() {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            return new SigningKey(bytes);
        }

        private byte[] sign(ItemStack item) {
            // StringTagVisitor orders compound keys even if disk or network serialization changed their order.
            CompoundTag payload = new CompoundTag();
            payload.put("data", item.get(DataComponents.BLOCK_ENTITY_DATA).copyTagWithBlockEntityId());
            CompoundTag state = new CompoundTag();
            item.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY).properties().forEach(state::putString);
            payload.put("state", state);
            StringTagVisitor visitor = new StringTagVisitor();
            payload.accept(visitor);
            try {
                Mac mac = Mac.getInstance(ALGORITHM);
                mac.init(this.key);
                return mac.doFinal(visitor.build().getBytes(StandardCharsets.UTF_8));
            } catch (GeneralSecurityException exception) {
                throw new IllegalStateException("Unable to authenticate a mined spawner", exception);
            }
        }
    }
}
