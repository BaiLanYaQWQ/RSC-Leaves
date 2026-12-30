package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.bot.*;
import org.leavesmc.leaves.bot.agent.actions.ServerMoveAction;
import org.leavesmc.leaves.event.bot.BotActionScheduleEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.util.List;

/** Isolated flat test world only. Run with -Dcarpet.phase1.test=true -Dcarpet.phase2.test=true. */
final class PhaseTwoTest implements Listener {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final ServerLevel level = server.overworld();
    private boolean veto;
    private org.bukkit.entity.Entity elder;
    private int conversions, forms, grows;

    PhaseTwoTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void action(BotActionScheduleEvent event) { if (veto) event.setCancelled(true); }
    @EventHandler public void form(BlockFormEvent event) {
        if (event.getNewState().getType() == Material.BLACKSTONE) { forms++; if (veto) event.setCancelled(true); }
    }
    @EventHandler public void grow(BlockGrowEvent event) {
        if (event.getNewState().getType() == Material.DEAD_BUSH) { grows++; if (veto) event.setCancelled(true); }
    }
    @EventHandler public void spawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.LIGHTNING && event.getEntity() instanceof org.bukkit.entity.ElderGuardian) {
            conversions++;
            if (veto) event.setCancelled(true); else elder = event.getEntity();
        }
    }
    void run() throws Exception {
        boolean deep = LeavesConfig.modify.renewableDeepslate, sponge = LeavesConfig.modify.renewableSponges;
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            if (Boolean.getBoolean("carpet.test.idle")) {
                var idle = BotList.INSTANCE.getBotByName("IdleBot");
                check(idle != null && idle.isCarpetBot() && idle.isResident(), "resident without actions");
                check(idle.getBotActions().isEmpty() && !idle.isShiftKeyDown() && !idle.isSprinting(), "actions must stay off");
                check(menu(idle).getItem(5).is(Items.STRUCTURE_VOID), "idle attack button");
                Bukkit.getLogger().info("[PHASE2] PASS resident without actions, sneak or active buttons when reload is off");
            }
            bots();
            Bukkit.getLogger().info("[PHASE2] PASS player commands, timing, inventory, veto, mining, rod, shulkers, jump, mount, XP");
            lava();
            lightning();
            saplings();
            Bukkit.getLogger().info("[PHASE2] PASS blackstone, deepslate, guardians, lightning drops, desert shrubs, Bukkit cancellation");
        } finally {
            HandlerList.unregisterAll(this);
            LeavesConfig.modify.renewableDeepslate = deep;
            LeavesConfig.modify.renewableSponges = sponge;
            if (elder != null) elder.remove();
        }
    }
    private int command(String raw) throws Exception {
        return server.getCommands().getDispatcher().execute("player " + raw, server.createCommandSourceStack());
    }
    private void act(String action) throws Exception { check(command("P2Bot " + action) == 1, action); }
    private static void tick(ServerBot bot, int count) throws Exception {
        var method = ServerBot.class.getDeclaredMethod("runAction");
        method.setAccessible(true);
        for (int i = 0; i < count; i++) method.invoke(bot);
    }
    private static BotInventoryContainer menu(ServerBot bot) throws Exception {
        var field = ServerBot.class.getDeclaredField("container");
        field.setAccessible(true);
        return (BotInventoryContainer) field.get(bot);
    }
    static void checkResume(ServerBot bot) throws Exception {
        check(bot.isShiftKeyDown() && bot.getBotActions().stream().anyMatch(a -> a instanceof ServerMoveAction move && move.getDirection().name.equals("left")), "resume left + sneak");
        check(menu(bot).getItem(5).is(Items.BARRIER), "resume attack button");
        Bukkit.getLogger().info("[PHASE2] PASS resumed move left, sneak and attack button");
    }
    private void bots() throws Exception {
        var list = BotList.INSTANCE;
        var leaves = BotCreateState.builder("P2Leaf",level.getWorld().getSpawnLocation()).build().createNow();
        ServerBot bot = null;
        try {
            check(command("P2Leaf kill") == 0 && !leaves.isRemoved(), "Leaves isolation");
            act("spawn at 4 -60 4 facing 90 0");
            bot = list.getBotByName("P2Bot");
            check(bot.isCarpetBot() && bot.getYRot() == 90 && bot.blockPosition().equals(new BlockPos(4,-60,4)), "spawn location");
            var gui = menu(bot);
            act("look east"); act("turn right"); act("turn 30 40");
            check(bot.getYRot() == 30 && bot.getXRot() == 40, "rotation");
            act("look at 4 -60 8"); check(Math.abs(bot.getYRot()) < 1, "look at");
            act("move forward"); act("move left"); tick(bot,1);
            check(bot.zza > 0 && bot.xxa > 0, "two axes");
            act("move right"); act("sprint"); tick(bot,1);
            check(bot.zza > 0 && bot.xxa < 0 && bot.isSprinting(), "replace axis");
            act("sneak"); check(bot.isShiftKeyDown() && !bot.isSprinting(), "sneak");
            act("move"); tick(bot,1); check(!bot.isShiftKeyDown() && bot.zza == 0 && bot.xxa == 0, "stop axes");
            var viewer = PhaseTwoPlayer.create(level, "P2Viewer", bot.blockPosition());
            var mode = bot.gameMode();
            boolean open = bot.canOpenInventory();
            try {
                rules.set("openFakePlayerInventory", true);
                bot.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                check(gui.stillValid(viewer) && !gui.stillValid(bot), "only a real nearby viewer can use action buttons");
                act("hotbar 4"); check(gui.convertSlot(6) == 3 && gui.getItem(12).is(Items.BARRIER), "selected slot");
                gui.handleButtonClick(viewer,"hotbar:1",false);
                check(gui.convertSlot(6) == 0, "gui slot");
                bot.getInventory().setItem(0,new ItemStack(Items.STONE,5));
                bot.getInventory().setItem(40,new ItemStack(Items.DIRT,7));
                act("swapHands after 2"); tick(bot,2); check(bot.getMainHandItem().is(Items.STONE), "after delay");
                tick(bot,1); check(bot.getMainHandItem().is(Items.DIRT), "after action");
                act("swapHands interval 3"); tick(bot,2); check(bot.getMainHandItem().is(Items.DIRT), "interval delay");
                tick(bot,1); check(bot.getMainHandItem().is(Items.STONE), "interval first");
                tick(bot,3); check(bot.getMainHandItem().is(Items.DIRT), "interval repeat");
                act("stop"); act("drop offhand"); tick(bot,1);
                check(bot.getOffhandItem().getCount() == 4 && bot.getMainHandItem().getCount() == 7, "single drop");
                act("dropStack 0"); tick(bot,1);
                check(bot.getOffhandItem().getCount() == 4 && bot.getMainHandItem().isEmpty(), "slot stack");
                bot.getInventory().clearContent();
                act("look up"); act("attack once"); tick(bot,2); check(bot.getBotActions().isEmpty(), "miss must finish");
                act("attack interval 12"); check(gui.getItem(5).is(Items.BARRIER), "attack button");
                veto = true; check(command("P2Bot mine continuous") == 0 && gui.getItem(5).is(Items.BARRIER), "veto replacement"); veto = false;
                gui.handleButtonClick(viewer,"left_click",false);
                check(gui.getItem(5).is(Items.STRUCTURE_VOID) && gui.getItem(8).is(Items.BARRIER), "gui exclusivity");
                gui.handleButtonClick(viewer,"left_click",false);
                check(gui.getItem(8).is(Items.STRUCTURE_VOID), "gui stop continuous");
                act("mine continuous"); gui.handleButtonClick(viewer,"left_click",false);
                check(gui.getItem(8).is(Items.STRUCTURE_VOID), "gui stop mine");
                act("attack continuous"); check(gui.getItem(8).is(Items.BARRIER) && gui.getItem(5).is(Items.STRUCTURE_VOID), "continuous button");
                act("use continuous"); check(gui.getItem(0).is(Items.BARRIER), "use button");
                gui.handleButtonClick(viewer,"use",true); tick(bot,1);
                check(bot.getBotActions().isEmpty() && gui.getItem(0).is(Items.STRUCTURE_VOID), "shift stop");
            } finally {
                PhaseTwoPlayer.remove(viewer);
                bot.setGameMode(mode);
                rules.set("openFakePlayerInventory", open);
            }
            var target = bot.blockPosition().above(3);
            check(level.getBlockState(target).isAir(), "attack fixture occupied");
            try {
                put(target,Blocks.SLIME_BLOCK);
                act("attack once"); tick(bot,2);
                check(level.getBlockState(target).isAir(), "attack falls back to mining");
            } finally { put(target,Blocks.AIR); }
            supplies(bot);
            bot.setOnGround(true); act("jump"); tick(bot,2);
            check(bot.getDeltaMovement().y > 0, "jump");
            var cart = new net.minecraft.world.entity.vehicle.minecart.Minecart(EntityTypes.MINECART,level);
            cart.setPos(4.5,-60,6.5);
            try {
                check(level.addFreshEntity(cart), "minecart fixture");
                act("mount"); tick(bot,2); check(bot.getVehicle() == cart, "mount");
                act("dismount"); check(!bot.isPassenger(), "dismount");
            } finally { cart.discard(); }
            bot.getInventory().clearContent();
            var orb = new ExperienceOrb(level,4,-60,4,3); orb.count = 3; bot.takeXpDelay = 2;
            int xp = bot.totalExperience;
            rules.set("xpNoCooldown",false); orb.playerTouch(bot); check(orb.count == 3, "normal cooldown");
            rules.set("xpNoCooldown",true); orb.playerTouch(bot);
            check(orb.isRemoved() && orb.count == 0 && bot.totalExperience == xp+9 && bot.takeXpDelay == 0, "instant merged orb");
        } finally {
            for (var subject : new ServerBot[]{leaves,bot}) if (subject != null) {
                if (subject.fishing != null) subject.fishing.discard();
                subject.getInventory().clearContent();
                list.removeBot(subject,BotRemoveEvent.RemoveReason.INTERNAL,null,false,false);
            }
        }
    }
    private void supplies(ServerBot bot) throws Exception {
        var inv = bot.getInventory();
        var hand = InteractionHand.MAIN_HAND;
        String boxes = "fakePlayerAutoReplenishmentFormShulkerBox";
        rules.set("fakePlayerAutoReplenishment",false); rules.set(boxes,false);
        var named = new ItemStack(Items.STONE,32); named.set(DataComponents.CUSTOM_NAME, Component.literal("named"));
        var box = new ItemStack(Items.SHULKER_BOX,2);
        box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(named,new ItemStack(Items.STONE,64))));
        inv.setItem(9,box); inv.setItem(0,new ItemStack(Items.STONE,5));
        bot.updateItemInHand(hand); check(bot.getMainHandItem().getCount() == 5, "boxes off");
        rules.set(boxes,true); inv.setItem(10,new ItemStack(Items.STONE,3)); bot.updateItemInHand(hand);
        check(bot.getMainHandItem().getCount() == 8 && inv.getItem(10).isEmpty(), "loose first");
        for (int i = 1; i < 36; i++) if (i != 9) inv.setItem(i,new ItemStack(Items.DIRT,64));
        bot.updateItemInHand(hand); check(bot.getMainHandItem().getCount() == 8 && box.getCount() == 2, "full inventory preserves stacked boxes");
        inv.setItem(1,ItemStack.EMPTY); bot.updateItemInHand(hand);
        var contents = inv.getItem(1).get(DataComponents.CONTAINER).itemCopies().toList();
        check(box.getCount() == 1 && bot.getMainHandItem().getCount() == 64 && contents.get(0).getCount() == 32 && contents.get(1).getCount() == 8, "stacked boxes conserved");
        inv.clearContent(); rules.set("fakePlayerAutoReplaceTool",true);
        var old = new ItemStack(Items.IRON_PICKAXE); old.setDamageValue(old.getMaxDamage()-2);
        box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.IRON_PICKAXE))));
        inv.setItem(0,old); inv.setItem(9,box); bot.updateItemInHand(hand);
        check(bot.getMainHandItem().getDamageValue() == 0 && box.get(DataComponents.CONTAINER).itemCopies().findFirst().orElseThrow().getDamageValue() == old.getDamageValue(), "old tool returned");
        inv.clearContent(); inv.setItem(0,new ItemStack(Items.FISHING_ROD));
        rules.set("fakePlayerAutoFish",false); tick(bot,1); check(bot.fishing == null, "fishing off");
        rules.set("fakePlayerAutoFish",true); tick(bot,1); check(bot.fishing != null, "cast");
        bot.fishing.nibble = 3; tick(bot,5); check(bot.fishing == null, "reel");
        tick(bot,5); check(bot.fishing != null, "recast"); bot.fishing.discard(); rules.set("fakePlayerAutoFish",false);
    }
    private void put(BlockPos pos, Block block) { level.setBlock(pos,block.defaultBlockState(),Block.UPDATE_CLIENTS); }
    private void lava() throws Exception {
        var p = new BlockPos(8,-10,8);
        var area = List.of(p,p.east(),p.above(),p.below(),p.west());
        for (var q : area) check(level.getBlockState(q).isAir(), "lava fixture occupied");
        try {
            rules.set("renewableBlackstone",false); put(p.east(),Blocks.BLUE_ICE); put(p,Blocks.LAVA);
            check(level.getBlockState(p).is(Blocks.LAVA), "blackstone off");
            put(p,Blocks.AIR); rules.set("renewableBlackstone",true); put(p,Blocks.LAVA);
            check(level.getBlockState(p).is(Blocks.BLACKSTONE), "blue ice side");
            put(p,Blocks.AIR); put(p.east(),Blocks.AIR); put(p.above(),Blocks.BLUE_ICE); veto = true; put(p,Blocks.LAVA); veto = false;
            check(forms == 2 && level.getBlockState(p).is(Blocks.LAVA), "veto form");
            put(p,Blocks.AIR); put(p,Blocks.LAVA); check(level.getBlockState(p).is(Blocks.BLACKSTONE), "blue ice top");
            put(p,Blocks.AIR); put(p.above(),Blocks.AIR); put(p.below(),Blocks.BLUE_ICE); put(p,Blocks.LAVA);
            check(level.getBlockState(p).is(Blocks.LAVA), "blue ice bottom");
            put(p,Blocks.AIR); put(p.below(),Blocks.SOUL_SOIL); put(p.east(),Blocks.BLUE_ICE); put(p,Blocks.LAVA);
            check(level.getBlockState(p).is(Blocks.BASALT), "basalt first");
            put(p,Blocks.AIR); put(p.below(),Blocks.AIR); put(p.west(),Blocks.WATER);
            for (boolean deep : List.of(false,true)) {
                LeavesConfig.modify.renewableDeepslate = deep;
                level.setBlock(p,Blocks.LAVA.defaultBlockState().setValue(LiquidBlock.LEVEL,1),Block.UPDATE_CLIENTS);
                check(level.getBlockState(p).is(deep ? Blocks.COBBLED_DEEPSLATE : Blocks.COBBLESTONE), "water first, deepslate " + deep);
                put(p,Blocks.AIR);
            }
        } finally { for (var q : area) put(q,Blocks.AIR); }
    }
    private void lightning() throws Exception {
        var bolt = new LightningBolt(EntityTypes.LIGHTNING_BOLT,level);
        for (boolean enabled : List.of(false,true)) {
            rules.set("lightningKillsDropsFix",enabled);
            for (int age : new int[]{8,9}) {
                var item = new ItemEntity(level,8,20,8,new ItemStack(Items.STONE)); item.age = age;
                item.thunderHit(level,bolt);
                check(item.isRemoved() == (!enabled || age > 8), "lightning age " + age + " enabled " + enabled);
            }
        }
        for (int i = 0; i < 3; i++) {
            LeavesConfig.modify.renewableSponges = i > 0; veto = i == 1;
            var guardian = new Guardian(EntityTypes.GUARDIAN,level); guardian.setPos(8,20,8);
            guardian.thunderHit(level,bolt);
            check(guardian.isRemoved() == (i == 2) && conversions == i, "guardian conversion " + i);
        }
        check(elder != null, "LIGHTNING spawn reason");
    }
    private void saplings() throws Exception {
        var p = new BlockPos(8,190,8); var water = p.east(4);
        var world = level.getWorld();
        var biomes = new java.util.LinkedHashMap<BlockPos, Holder<Biome>>();
        var desert = level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.DESERT);
        var area = List.of(p,p.below(),p.above(),water);
        for (var q : area) check(level.getBlockState(q).isAir(), "sapling fixture occupied");
        try {
            // BiomeManager selects one of eight nearby quart cells using the world seed.
            var corner = new BlockPos(QuartPos.fromBlock(p.getX() - 2), QuartPos.fromBlock(p.getY() - 2), QuartPos.fromBlock(p.getZ() - 2));
            for (var cell : BlockPos.betweenClosed(corner, corner.offset(1, 1, 1))) {
                var pos = cell.multiply(4);
                biomes.put(pos, level.getNoiseBiome(cell.getX(), cell.getY(), cell.getZ()));
                world.setBiome(pos.getX(), pos.getY(), pos.getZ(), desert);
            }
            check(level.getBiome(p).is(Biomes.DESERT), "desert fixture biome");
            put(p.below(),Blocks.DIRT); put(p.above(),Blocks.STONE);
            var stage = Blocks.OAK_SAPLING.defaultBlockState().setValue(SaplingBlock.STAGE,1);
            for (int i = 0; i < 4; i++) {
                rules.set("desertShrubs",i > 0); veto = i == 2;
                put(water,i == 1 ? Blocks.WATER : Blocks.AIR); level.setBlock(p,stage,Block.UPDATE_CLIENTS);
                ((SaplingBlock)Blocks.OAK_SAPLING).advanceTree(level,p,stage,level.getRandom());
                check(level.getBlockState(p).is(i == 3 ? Blocks.DEAD_BUSH : Blocks.OAK_SAPLING), "desert case " + i);
            }
            check(grows == 2, "growth events");
        } finally {
            for (var q : area) put(q, Blocks.AIR);
            biomes.forEach((pos, biome) -> world.setBiome(pos.getX(), pos.getY(), pos.getZ(), biome));
        }
    }
    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
}
