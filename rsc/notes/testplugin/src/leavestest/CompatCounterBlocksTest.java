package leavestest;

import io.papermc.paper.event.entity.EntityConstructEvent;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.PowerParticleOption;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrialSpawnerBlock;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.leavesmc.leaves.carpet.CarpetSpawnerDrops;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterBlocksTest implements Listener {
    private final CompatCounterTest test;
    private final ServerLevel level;
    private final PhaseOneTest rules;
    private final BlockPos pos;
    private int spreads, builds, spawns, experience;
    private boolean cancelSpread, cancelBuild, cancelSpawn, cancelBreak, noDrops;
    private final List<Shulker> entities = new ArrayList<>();
    private final List<ItemStack> drops = new ArrayList<>();

    CompatCounterBlocksTest(CompatCounterTest test) {
        this.test = test;
        this.level = test.level;
        this.rules = test.rules;
        this.pos = test.pos;
    }

    @EventHandler public void onConstruct(EntityConstructEvent event) {
        if (event.getEntity().getType() != org.bukkit.entity.EntityType.SHULKER) return;
        builds++;
        if (cancelBuild) event.setCancelled(true);
    }

    @EventHandler public void onSpawn(CreatureSpawnEvent event) {
        if (((CraftEntity) event.getEntity()).getHandle() instanceof Shulker shulker) {
            entities.add(shulker);
            spawns++;
            if (cancelSpawn) event.setCancelled(true);
        }
    }

    @EventHandler public void onSpread(BlockSpreadEvent event) {
        if (!event.getSource().getType().equals(org.bukkit.Material.DRAGON_EGG)) return;
        spreads++;
        if (cancelSpread) event.setCancelled(true);
    }

    @EventHandler public void onBreak(BlockBreakEvent event) {
        experience = event.getExpToDrop();
        if (cancelBreak) event.setCancelled(true);
        if (noDrops) event.setDropItems(false);
    }

    @EventHandler public void onDrop(BlockDropItemEvent event) {
        event.getItems().forEach(item -> drops.add(CraftItemStack.asNMSCopy(item.getItemStack())));
        event.setCancelled(true);
    }

    void run(ServerPlayer player) throws Exception {
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            egg();
            shulker();
            spawner(player);
        } finally {
            HandlerList.unregisterAll(this);
            for (var entity : entities) if (!entity.isRemoved()) entity.discard();
            for (var at : List.of(pos.above(), pos, pos.below())) {
                level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
            }
        }
        Bukkit.getLogger().info("[COUNTER] PASS live dragon egg tick lists, construct/spawn/spread vetoes, silk touches, saved and tampered spawner data");
    }

    private void egg() throws Exception {
        var section = level.getChunk(pos).getSection(level.getSectionIndex(pos.getY()));
        var egg = Blocks.DRAGON_EGG.defaultBlockState();
        rules.set("renewableDragonEgg", false);
        int before = section.moonrise$getTickingBlockList().size();
        level.setBlock(pos, egg, FLAGS);
        check(!egg.isRandomlyTicking() && section.moonrise$getTickingBlockList().size() == before, "disabled egg ticking");
        rules.set("renewableDragonEgg", true);
        check(egg.isRandomlyTicking() && section.isRandomlyTickingBlocks()
            && section.moonrise$getTickingBlockList().size() == before + 1
            && section.copy().moonrise$getTickingBlockList().size() == before + 1, "egg count and section copy");

        int seed = 0;
        BlockPos target = null;
        for (; seed < 100000; seed++) {
            var random = RandomSource.create(seed);
            if (random.nextInt(64) != 0) continue;
            random.nextInt(1);
            var candidate = pos.offset(random.nextInt(16) - random.nextInt(16), random.nextInt(8) - random.nextInt(8),
                random.nextInt(16) - random.nextInt(16));
            if (candidate.getX() > 0 && candidate.getX() < 15 && candidate.getZ() > 0 && candidate.getZ() < 15
                && candidate.getY() >= 240 && candidate.getY() < 256 && level.isEmptyBlock(candidate)) {
                target = candidate;
                break;
            }
        }
        check(target != null, "deterministic egg target");
        var cloud = new AreaEffectCloud(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        cloud.setCustomParticle(PowerParticleOption.create(ParticleTypes.DRAGON_BREATH, 0));
        cloud.setRadius(3F);
        try {
            check(level.addFreshEntity(cloud), "dragon breath cloud");
            cancelSpread = true;
            egg.randomTick(level, pos, RandomSource.create(seed));
            check(spreads == 1 && level.isEmptyBlock(target) && cloud.getRadius() == 3F, "cancelled egg spread");
            cancelSpread = false;
            egg.randomTick(level, pos, RandomSource.create(seed));
            check(spreads == 2 && level.getBlockState(target).is(Blocks.DRAGON_EGG)
                && Math.abs(cloud.getRadius() - 0.6F) < 0.001F, "successful egg spread");
            rules.set("renewableDragonEgg", false);
            check(section.moonrise$getTickingBlockList().size() == before, "disabled live egg list");
        } finally {
            if (!cloud.isRemoved()) cloud.discard();
            level.setBlock(target, Blocks.AIR.defaultBlockState(), FLAGS);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }

    private void shulker() throws Exception {
        var head = pos.above();
        var pumpkin = Blocks.CARVED_PUMPKIN.defaultBlockState();
        level.setBlock(pos, Blocks.SHULKER_BOX.defaultBlockState(), FLAGS);
        var box = (ShulkerBoxBlockEntity) level.getBlockEntity(pos);
        rules.set("shulkerGolem", false);
        level.setBlock(head, pumpkin, FLAGS);
        check(builds == 0 && level.getBlockEntity(pos) == box, "disabled shulker");
        level.setBlock(head, Blocks.AIR.defaultBlockState(), FLAGS);
        rules.set("shulkerGolem", true);
        box.setItem(0, new ItemStack(Items.DIAMOND));
        level.setBlock(head, pumpkin, FLAGS);
        check(builds == 0 && box.getItem(0).is(Items.DIAMOND) && level.getBlockEntity(pos) == box, "preserve contents");
        level.setBlock(head, Blocks.AIR.defaultBlockState(), FLAGS);
        box.clearContent();
        cancelBuild = true;
        level.setBlock(head, pumpkin, FLAGS);
        check(builds == 1 && spawns == 0 && level.getBlockEntity(pos) == box, "constructed shulker veto");
        level.setBlock(head, Blocks.AIR.defaultBlockState(), FLAGS);
        cancelBuild = false;
        cancelSpawn = true;
        level.setBlock(head, pumpkin, FLAGS);
        check(builds == 2 && spawns == 1 && level.getBlockEntity(pos) == box, "shulker spawn veto");
        level.setBlock(head, Blocks.AIR.defaultBlockState(), FLAGS);
        cancelSpawn = false;
        level.setBlock(head, pumpkin, FLAGS);
        check(builds == 3 && spawns == 2 && !entities.getLast().isRemoved()
            && level.isEmptyBlock(pos) && level.isEmptyBlock(head), "shulker golem created");
        entities.getLast().discard();
        rules.set("shulkerGolem", false);
    }

    private void spawner(ServerPlayer player) throws Exception {
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 2.5, 180, 32);
        var tool = new ItemStack(Items.DIAMOND_PICKAXE);
        tool.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        var state = Blocks.SPAWNER.defaultBlockState();
        level.setBlock(pos, state, FLAGS);
        rules.set("canMineSpawner", false);
        check(Blocks.SPAWNER.getExpDrop(state, level, pos, tool, true) > 0, "vanilla spawner XP");
        rules.set("canMineSpawner", true);
        check(Blocks.SPAWNER.getExpDrop(state, level, pos, tool, true) == 0
            && Blocks.SPAWNER.getExpDrop(state, level, pos, ItemStack.EMPTY, true) > 0, "silk touch XP gate");
        cancelBreak = true;
        player.gameMode.destroyBlock(pos);
        check(!level.isEmptyBlock(pos) && drops.isEmpty(), "cancelled spawner harvest");
        cancelBreak = false;
        noDrops = true;
        player.gameMode.destroyBlock(pos);
        check(level.isEmptyBlock(pos) && drops.isEmpty(), "suppressed spawner drops");
        noDrops = false;
        level.setBlock(pos, state, FLAGS);
        var old = (SpawnerBlockEntity) level.getBlockEntity(pos);
        old.setEntityId(EntityTypes.ZOMBIE, level.getRandom());
        old.getSpawner().spawnDelay = 137;
        player.gameMode.destroyBlock(pos);
        check(level.isEmptyBlock(pos) && drops.size() == 1 && drops.getFirst().is(Items.SPAWNER) && experience == 0, "harvest spawner");
        var signed = drops.removeFirst();
        level.setBlock(pos, state, FLAGS);
        var target = (SpawnerBlockEntity) level.getBlockEntity(pos);
        check(CarpetSpawnerDrops.verified(test.server.getDataStorage(), signed, target), "authentic spawner");
        var changed = signed.copy();
        var data = changed.get(DataComponents.BLOCK_ENTITY_DATA);
        var tag = data.copyTagWithoutId();
        tag.putInt("Delay", 1);
        changed.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(data.type(), tag));
        check(!BlockItem.updateCustomBlockEntityTag(level, player, pos, changed), "tampered spawner");
        rules.set("canMineSpawner", false);
        check(!BlockItem.updateCustomBlockEntityTag(level, player, pos, signed), "disabled NBT gate");
        rules.set("canMineSpawner", true);
        check(BlockItem.updateCustomBlockEntityTag(level, player, pos, signed) && target.getSpawner().spawnDelay == 137,
            "restore mined spawner");
        test.server.getDataStorage().saveAndJoin();
        var folder = test.server.getWorldPath(LevelResource.ROOT).resolve(LevelResource.DATA.id());
        var other = Files.createTempDirectory("carpet-spawner-test");
        try (var reopened = new SavedDataStorage(folder, test.server.getFixerUpper(), test.server.registryAccess());
             var foreign = new SavedDataStorage(other, test.server.getFixerUpper(), test.server.registryAccess())) {
            check(CarpetSpawnerDrops.verified(reopened, signed, target) && !CarpetSpawnerDrops.verified(foreign, signed, target),
                "reopened and foreign saves");
        } finally {
            Files.delete(other);
        }
        level.setBlock(pos, Blocks.TRIAL_SPAWNER.defaultBlockState().setValue(TrialSpawnerBlock.OMINOUS, true), FLAGS);
        player.gameMode.destroyBlock(pos);
        check(drops.size() == 1 && drops.getFirst().is(Items.TRIAL_SPAWNER)
            && Boolean.TRUE.equals(drops.getFirst().getOrDefault(DataComponents.BLOCK_STATE,
                BlockItemStateProperties.EMPTY).get(TrialSpawnerBlock.OMINOUS)), "ominous trial spawner");
        rules.set("canMineSpawner", false);
    }
}
