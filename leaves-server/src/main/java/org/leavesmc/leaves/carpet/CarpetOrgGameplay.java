package org.leavesmc.leaves.carpet;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.Enchantment;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Gameplay predicates adapted from the Carpet Org additions in Lophine. */
public final class CarpetOrgGameplay {
    private CarpetOrgGameplay() {
    }

    public static final ScopedValue<Boolean> CHANNELING_TRIDENT = ScopedValue.newInstance();

    public static boolean channelingIgnoresWeather() {
        return CHANNELING_TRIDENT.orElse(false) && ("ignore_weather".equalsIgnoreCase(GeneralCompatConfig.channelingIgnoreConditions)
                || "ignore_weather_and_sky".equalsIgnoreCase(GeneralCompatConfig.channelingIgnoreConditions));
    }

    public static boolean channelingIgnoresSky() {
        return CHANNELING_TRIDENT.orElse(false) && "ignore_weather_and_sky".equalsIgnoreCase(GeneralCompatConfig.channelingIgnoreConditions);
    }

    public static float carpetBlockDestroySpeed(
            final Block block,
            final BlockGetter level,
            final BlockPos pos,
            final float original
    ) {
        if (GeneralCompatConfig.softDeepslate) {
            if (isSoftDeepslate(block)) {
                return Blocks.STONE.defaultDestroyTime();
            }
            if (isSoftCobbledDeepslate(block)) {
                return Blocks.COBBLESTONE.defaultDestroyTime();
            }
        }
        if (GeneralCompatConfig.softObsidian && (block == Blocks.OBSIDIAN || block == Blocks.CRYING_OBSIDIAN)) {
            return Blocks.END_STONE.defaultDestroyTime();
        }
        if (GeneralCompatConfig.softOres) {
            if (isSoftOre(block)) {
                return Blocks.STONE.defaultDestroyTime();
            }
            if (isSoftDeepslateOre(block)) {
                return Blocks.DEEPSLATE.defaultBlockState().getDestroySpeed(level, pos);
            }
            if (block == Blocks.NETHER_QUARTZ_ORE || block == Blocks.NETHER_GOLD_ORE) {
                return Blocks.NETHERRACK.defaultDestroyTime();
            }
        }
        if (GeneralCompatConfig.softNetherite && (block == Blocks.ANCIENT_DEBRIS || block == Blocks.NETHERITE_BLOCK)) {
            return original / 18.0F;
        }
        return original;
    }

    public static boolean isProtectionEnchantment(final ResourceKey<Enchantment> key) {
        return key == Enchantments.PROTECTION
                || key == Enchantments.BLAST_PROTECTION
                || key == Enchantments.FIRE_PROTECTION
                || key == Enchantments.PROJECTILE_PROTECTION;
    }

    public static boolean isDamageEnchantment(final ResourceKey<Enchantment> key) {
        return key == Enchantments.SHARPNESS
                || key == Enchantments.SMITE
                || key == Enchantments.BANE_OF_ARTHROPODS
                || key == Enchantments.IMPALING
                || key == Enchantments.DENSITY
                || key == Enchantments.BREACH;
    }

    private static boolean isSoftDeepslate(Block block) {
        return block == Blocks.DEEPSLATE
                || block == Blocks.CHISELED_DEEPSLATE
                || block == Blocks.POLISHED_DEEPSLATE
                || block == Blocks.POLISHED_DEEPSLATE_SLAB
                || block == Blocks.POLISHED_DEEPSLATE_STAIRS
                || block == Blocks.POLISHED_DEEPSLATE_WALL
                || block == Blocks.DEEPSLATE_BRICK_SLAB
                || block == Blocks.DEEPSLATE_BRICK_STAIRS
                || block == Blocks.DEEPSLATE_BRICK_WALL;
    }

    private static boolean isSoftCobbledDeepslate(Block block) {
        return block == Blocks.COBBLED_DEEPSLATE
                || block == Blocks.COBBLED_DEEPSLATE_SLAB
                || block == Blocks.COBBLED_DEEPSLATE_STAIRS
                || block == Blocks.COBBLED_DEEPSLATE_WALL
                || block == Blocks.DEEPSLATE_BRICKS
                || block == Blocks.DEEPSLATE_TILES
                || block == Blocks.DEEPSLATE_TILE_SLAB
                || block == Blocks.DEEPSLATE_TILE_STAIRS
                || block == Blocks.DEEPSLATE_TILE_WALL
                || block == Blocks.CRACKED_DEEPSLATE_BRICKS
                || block == Blocks.CRACKED_DEEPSLATE_TILES;
    }

    private static boolean isSoftOre(Block block) {
        return block == Blocks.COAL_ORE
                || block == Blocks.IRON_ORE
                || block == Blocks.COPPER_ORE
                || block == Blocks.LAPIS_ORE
                || block == Blocks.GOLD_ORE
                || block == Blocks.REDSTONE_ORE
                || block == Blocks.DIAMOND_ORE
                || block == Blocks.EMERALD_ORE;
    }

    private static boolean isSoftDeepslateOre(Block block) {
        return block == Blocks.DEEPSLATE_COAL_ORE
                || block == Blocks.DEEPSLATE_IRON_ORE
                || block == Blocks.DEEPSLATE_COPPER_ORE
                || block == Blocks.DEEPSLATE_LAPIS_ORE
                || block == Blocks.DEEPSLATE_GOLD_ORE
                || block == Blocks.DEEPSLATE_REDSTONE_ORE
                || block == Blocks.DEEPSLATE_DIAMOND_ORE
                || block == Blocks.DEEPSLATE_EMERALD_ORE;
    }

    public static boolean suppressDestroyBlockPosDiagnostic() {
        return GeneralCompatConfig.destroyBlockPosWarningDisabled || GeneralCompatConfig.suppressionMismatchInDestroyBlockPosWarn;
    }
}
