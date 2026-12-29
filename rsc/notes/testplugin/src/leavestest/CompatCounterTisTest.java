package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.configuration.GlobalConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultServerData;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.leavesmc.leaves.LeavesConfig;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterTisTest implements Listener {
    private final ServerLevel level;
    private final PhaseOneTest rules;
    private final BlockPos pos;
    private boolean veto, replace;

    CompatCounterTisTest(CompatCounterTest test) {
        level = test.level;
        rules = test.rules;
        pos = test.pos;
    }

    @EventHandler public void veto(BlockRedstoneEvent event) {
        if (veto) event.setNewCurrent(event.getOldCurrent());
    }

    @EventHandler public void piston(BlockPistonExtendEvent event) {
        if (replace) put(pos.east(), Blocks.GLASS);
    }

    void run(ServerPlayer player) throws Exception {
        var modify = LeavesConfig.modify;
        var unsafe = GlobalConfiguration.get().unsupportedSettings;
        boolean oldVault = modify.disableVaultBlacklist;
        boolean oldTriangle = modify.flattenTriangularDistribution;
        boolean oldDuping = unsafe.allowPistonDuplication;
        for (var at : positions()) check(level.isEmptyBlock(at), "TIS occupied " + at);
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 3.5, 180, 32);
            parsing();
            vault(player);
            distributions();
            commands();
            pistons();
            fluids(player);
            explosions(player);
        } finally {
            HandlerList.unregisterAll(this);
            unsafe.allowPistonDuplication = oldDuping;
            modify.flattenTriangularDistribution = oldTriangle;
            modify.disableVaultBlacklist = oldVault;
            clear();
            for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2))) item.discard();
        }
        Bukkit.getLogger().info("[COUNTER] PASS block parser, vault history, random distributions, instant command veto, safe pistons, cauldrons, fluids, structures and explosion tools");
    }

    private List<BlockPos> positions() { return List.of(pos.east(2), pos.east(), pos.above(), pos, pos.below()); }
    private void put(BlockPos at, Block block) { level.setBlock(at, block.defaultBlockState(), FLAGS); }
    private void clear() { for (var p : positions()) put(p, Blocks.AIR); }

    private void parsing() throws Exception {
        var blocks = level.registryAccess().lookupOrThrow(Registries.BLOCK);
        String unknown = "oak_log[missing=value,axis=z]";
        String invalid = "oak_log[axis=invalid]";
        for (boolean soft : List.of(false, true)) {
            rules.set("failSoftBlockStateParsing", soft);
            for (String text : List.of(unknown, invalid, "oak_log[axis=x,axis=z]", "oak_log[axis]")) {
                boolean shouldParse = soft && (text.equals(unknown) || text.equals(invalid));
                try {
                    var result = BlockStateParser.parseForBlock(blocks, text, false);
                    check(shouldParse && result.blockState().getValue(BlockStateProperties.AXIS) ==
                        (text.equals(unknown) ? Direction.Axis.Z : Direction.Axis.Y), "parser " + text);
                } catch (CommandSyntaxException syntax) {
                    check(!shouldParse, "soft parser rejected " + text);
                }
            }
        }
        rules.set("failSoftBlockStateParsing", false);
    }

    private void vault(ServerPlayer player) throws Exception {
        var vault = new VaultServerData();
        var known = VaultServerData.class.getDeclaredMethod("hasRewardedPlayer", Player.class);
        known.setAccessible(true);
        LeavesConfig.modify.disableVaultBlacklist = false;
        rules.set("vaultBlacklistDisabled", false);
        check(vault.addToRewardedPlayers(player.getUUID()) && (boolean) known.invoke(vault, player), "vault baseline");
        rules.set("vaultBlacklistDisabled", true);
        check(!(boolean) known.invoke(vault, player) && !vault.addToRewardedPlayers(UUID.randomUUID()), "TIS vault");
        rules.set("vaultBlacklistDisabled", false);
        check((boolean) known.invoke(vault, player), "saved vault history");
        LeavesConfig.modify.disableVaultBlacklist = true;
        check(!(boolean) known.invoke(vault, player), "Leaves vault");
    }

    private void distributions() throws Exception {
        var choose = TreeGrower.class.getDeclaredMethod("getConfiguredFeature", RandomSource.class, boolean.class);
        choose.setAccessible(true);
        for (boolean fancy : List.of(false, true)) {
            rules.set("oakBalloonPercent", fancy ? 100 : 0);
            check(choose.invoke(TreeGrower.OAK, RandomSource.create(123), false) == (fancy ? TreeFeatures.FANCY_OAK : TreeFeatures.OAK)
                && choose.invoke(TreeGrower.OAK, RandomSource.create(123), true) == (fancy ? TreeFeatures.FANCY_OAK_BEES_005 : TreeFeatures.OAK_BEES_005), "oak endpoints");
        }
        rules.set("oakBalloonPercent", -1);
        for (int mode = 0; mode <= 2; mode++) {
            LeavesConfig.modify.flattenTriangularDistribution = mode == 2;
            rules.set("flattenTriangularDistribution", mode == 1);
            RandomSource a = RandomSource.create(417), b = RandomSource.create(417);
            float f1 = b.nextFloat(), f2 = b.nextFloat();
            double d1 = b.nextDouble(), d2 = b.nextDouble();
            check(a.triangle(0F, 1F) == (mode == 0 ? f1 - f2 : -1 + 2 * f2)
                && a.triangle(0D, 1D) == (mode == 0 ? d1 - d2 : -1 + 2 * d2)
                && a.nextInt() == b.nextInt(), "triangle draw count and values " + mode);
        }
    }

    private void commands() throws Exception {
        rules.set("instantCommandBlock", true);
        put(pos.below(), Blocks.REDSTONE_ORE);
        put(pos, Blocks.COMMAND_BLOCK);
        var command = ((CommandBlockEntity) level.getBlockEntity(pos)).getCommandBlock();
        command.setCommand("Searge");
        veto = true;
        level.setBlock(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        check(command.getSuccessCount() == 0, "redstone veto");
        veto = false;
        for (int i = 0; i < 2; i++) {
            command.setSuccessCount(0);
            level.setBlock(pos.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
            check(command.getSuccessCount() == 1, "immediate impulse " + i);
        }
        rules.set("instantCommandBlock", false);
        clear();
    }

    private void pistons() throws Exception {
        var move = PistonBaseBlock.class.getDeclaredMethod("moveBlocks", Level.class, BlockPos.class, Direction.class, boolean.class);
        move.setAccessible(true);
        GlobalConfiguration.get().unsupportedSettings.allowPistonDuplication = true;
        for (boolean enabled : List.of(false, true)) {
            rules.set("moveableReinforcedDeepslate", enabled);
            check(PistonBaseBlock.isPushable(Blocks.REINFORCED_DEEPSLATE.defaultBlockState(), level, pos, Direction.EAST,
                false, Direction.EAST) == enabled, "reinforced deepslate");
            check(!PistonBaseBlock.isPushable(Blocks.BEDROCK.defaultBlockState(), level, pos, Direction.EAST, false, Direction.EAST),
                "protected bedrock");
            rules.set("tntDupingFix", enabled);
            level.setBlock(pos, Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST), FLAGS);
            put(pos.east(), Blocks.STONE);
            replace = true;
            check((boolean) move.invoke(Blocks.PISTON, level, pos, Direction.EAST, true), "piston extension");
            replace = false;
            var moved = (PistonMovingBlockEntity) level.getBlockEntity(pos.east(2));
            check(moved.getMovedState().is(enabled ? Blocks.GLASS : Blocks.STONE), "piston stale snapshot " + enabled);
            clear();
        }
        rules.set("moveableReinforcedDeepslate", false);
        rules.set("tntDupingFix", false);
    }

    private void fluids(ServerPlayer player) throws Exception {
        for (boolean enabled : List.of(false, true)) {
            rules.set("cauldronBlockItemInteractFix", enabled);
            level.setBlock(pos, Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, 3), FLAGS);
            var item = new ItemStack(Items.STONE);
            player.setItemInHand(InteractionHand.MAIN_HAND, item);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false);
            check(item.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction()
                && level.getBlockState(pos.above()).is(Blocks.STONE), "native cauldron placement");
            clear();
        }
        var spread = FlowingFluid.class.getDeclaredMethod("spreadTo", LevelAccessor.class, BlockPos.class,
            BlockState.class, Direction.class, FluidState.class);
        spread.setAccessible(true);
        for (boolean enabled : List.of(true, false)) {
            rules.set("fluidDestructionDisabled", enabled);
            put(pos.below(), Blocks.STONE);
            put(pos, Blocks.REDSTONE_WIRE);
            spread.invoke(Fluids.WATER, level, pos, level.getBlockState(pos), Direction.WEST, Fluids.WATER.getSource(false));
            check(level.getBlockState(pos).is(enabled ? Blocks.REDSTONE_WIRE : Blocks.WATER), "fluid protection");
            clear();
        }
        var place = StructureBlockEntity.class.getDeclaredMethod("placeStructure", ServerLevel.class, StructureTemplate.class);
        place.setAccessible(true);
        var template = new StructureTemplate();
        put(pos.east(), Blocks.OAK_SLAB);
        template.fillFromWorld(level, pos.east(), new Vec3i(1, 1, 1), false, List.of());
        put(pos.below(), Blocks.STRUCTURE_BLOCK);
        var structure = (StructureBlockEntity) level.getBlockEntity(pos.below());
        structure.setStructurePos(new BlockPos(0, 1, 0));
        for (boolean enabled : List.of(false, true)) {
            rules.set("structureBlockDoNotPreserveFluid", enabled);
            put(pos, Blocks.WATER);
            place.invoke(structure, level, template);
            check(level.getBlockState(pos).is(Blocks.OAK_SLAB)
                && level.getBlockState(pos).getValue(BlockStateProperties.WATERLOGGED) != enabled, "structure liquid " + enabled);
        }
        rules.set("structureBlockDoNotPreserveFluid", false);
        clear();
    }

    private void explosions(ServerPlayer player) throws Exception {
        var tool = new ItemStack(Items.DIAMOND_PICKAXE);
        tool.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        var explosion = new ServerExplosion(level, player, null, null, Vec3.atCenterOf(pos), 1, false, Explosion.BlockInteraction.DESTROY);
        for (boolean enabled : List.of(false, true)) {
            rules.set("tooledTNT", enabled);
            put(pos, Blocks.GLASS);
            var drops = new ArrayList<ItemStack>();
            level.getBlockState(pos).onExplosionHit(level, pos, explosion, (stack, at) -> drops.add(stack));
            check(drops.stream().anyMatch(item -> item.is(Items.GLASS)) == enabled, "explosion silk touch " + enabled);
        }
        rules.set("tooledTNT", false);
    }
}
