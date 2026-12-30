package leavestest;

import io.papermc.paper.event.player.PlayerPurchaseEvent;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.inventory.CraftMerchantCustom;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.VillagerAcquireTradeEvent;

final class PhaseFourTradeTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final Villager villager = new Villager(EntityTypes.VILLAGER, level);
    private ServerPlayer player;
    private int acquisitions, purchases;
    private boolean cancelOffers, cancelPurchase, freezeUses;

    PhaseFourTradeTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void acquire(VillagerAcquireTradeEvent event) {
        if (event.getEntity() != villager.getBukkitEntity()) return;
        acquisitions++;
        if (cancelOffers) event.setCancelled(true);
    }

    @EventHandler public void purchase(PlayerPurchaseEvent event) {
        if (event.getPlayer() != player.getBukkitEntity()) return;
        purchases++;
        event.setRewardExp(false);
        if (freezeUses) event.setIncreaseTradeUses(false);
        if (cancelPurchase) event.setCancelled(true);
    }

    void run() throws Exception {
        var pos = new BlockPos(7, 206, 7);
        check(level.isFlat() && Bukkit.getOnlinePlayers().isEmpty() && level.getChunkIfLoaded(pos) != null
            && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above()), "trade fixture");
        player = PhaseTwoPlayer.create(level, "PhaseTrade", pos);
        try {
            villager.snapTo(Vec3.atBottomCenterOf(pos));
            check(level.addFreshEntity(villager) && villager.valid, "spawn villager");
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            rules.set("quickVillagerLevelUp", false);
            rules.set("easyRefreshTrades", false);
            stock();
            pluginMerchant();
            refresh();
            levels();
            customOffers();
        } finally {
            HandlerList.unregisterAll(this);
            player.closeContainer();
            if (!villager.isRemoved()) villager.discard();
            PhaseTwoPlayer.remove(player);
        }
        Bukkit.getLogger().info("[PHASE4] PASS merchant stock, Paper trade events, novice refresh, career levels and custom offers");
    }

    private MerchantOffer customOffer() {
        var recipe = recipe();
        var offers = new MerchantOffers();
        offers.add(recipe);
        villager.setOffers(offers);
        return recipe;
    }

    private MerchantOffer recipe() {
        var offer = new MerchantOffer(new ItemCost(Items.EMERALD), new ItemStack(Items.APPLE), 4, 0, 0.0F);
        offer.uses = 3;
        return offer;
    }

    private MerchantMenu open() {
        villager.mobInteract(player, InteractionHand.MAIN_HAND);
        check(player.containerMenu instanceof MerchantMenu menu && menu.trader == villager
            && villager.getTradingPlayer() == player, "expected merchant screen");
        return (MerchantMenu) player.containerMenu;
    }

    private void purchase(MerchantMenu menu) {
        int before = purchases;
        menu.getSlot(0).set(new ItemStack(Items.EMERALD));
        check(menu.getSlot(2).getItem().is(Items.APPLE), "missing trade result");
        menu.clicked(2, 0, ContainerInput.PICKUP, player);
        check(purchases == before + 1 && menu.getSlot(0).hasItem() == cancelPurchase
            && menu.getCarried().is(Items.APPLE) != cancelPurchase, "Paper purchase event " + before);
        menu.setCarried(ItemStack.EMPTY);
        menu.getSlot(0).set(ItemStack.EMPTY);
    }

    private void stock() throws Exception {
        for (boolean ams : List.of(false, true)) {
            for (boolean org : List.of(false, true)) {
                rules.set("infiniteTrades", ams);
                rules.set("villagerInfiniteTrade", org);
                var offer = customOffer();
                var menu = open();
                check(offer.getUses() == (org ? 0 : 3), "reopen stock " + ams + "/" + org);
                offer.uses = 3;
                purchase(menu);
                check(offer.getUses() == (org ? 3 : ams ? 0 : 4) && offer.isOutOfStock() == (!ams && !org),
                    "purchase stock " + ams + "/" + org);
                player.closeContainer();
                open();
                check(offer.getUses() == (org || ams ? 0 : 4), "stock after reopen");
                player.closeContainer();
            }
        }
        rules.set("villagerInfiniteTrade", false);
        var offer = customOffer();
        var menu = open();
        cancelPurchase = true;
        purchase(menu);
        cancelPurchase = false;
        check(offer.getUses() == 3, "cancelled trade cleared uses");
        freezeUses = true;
        purchase(menu);
        freezeUses = false;
        check(offer.getUses() == 3, "Paper increase veto");
        villager.setVoidTrade();
        purchase(menu);
        check(offer.getUses() == 3 && offer.isOutOfStock(), "Leaves void uses");
        player.closeContainer();
        rules.set("infiniteTrades", false);
    }

    private void pluginMerchant() throws Exception {
        var merchant = new CraftMerchantCustom().getMerchant();
        var offer = recipe();
        merchant.getOffers().add(offer);
        rules.set("villagerInfiniteTrade", true);
        merchant.setTradingPlayer(player);
        merchant.openTradingScreen(player, merchant.getScoreboardDisplayName(), 1);
        check(offer.getUses() == 0, "custom merchant open");
        var menu = (MerchantMenu) player.containerMenu;
        offer.uses = 3;
        purchase(menu);
        check(offer.getUses() == 3, "custom merchant frozen uses");
        rules.set("villagerInfiniteTrade", false);
        rules.set("infiniteTrades", true);
        freezeUses = true;
        purchase(menu);
        freezeUses = false;
        check(offer.getUses() == 3, "custom purchase veto");
        purchase(menu);
        check(offer.getUses() == 0, "custom merchant cleared uses");
        player.closeContainer();
        rules.set("infiniteTrades", false);
    }

    private void refresh() throws Exception {
        villager.setVillagerData(villager.getVillagerData().withProfession(level.registryAccess(), VillagerProfession.FARMER));
        rules.set("easyRefreshTrades", true);
        acquisitions = 0;
        open();
        var first = villager.getOffers();
        check(!first.isEmpty() && acquisitions == first.size(), "initial offers rolled more than once");
        player.closeContainer();
        rules.set("easyRefreshTrades", false);
        open();
        check(villager.getOffers() == first && villager.getVillagerData().level() == 1, "vanilla reopen");
        player.closeContainer();
        rules.set("easyRefreshTrades", true);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD_BLOCK));
        open();
        check(villager.getOffers() == first, "emerald block exemption");
        player.closeContainer();
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        villager.setVillagerXp(1);
        open();
        check(villager.getOffers() == first, "experienced novice refreshed");
        player.closeContainer();
        villager.setVillagerXp(0);
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.EMERALD_BLOCK));
        acquisitions = 0;
        open();
        var refreshed = villager.getOffers();
        check(!refreshed.isEmpty() && acquisitions == refreshed.size() && refreshed.stream().noneMatch(first::contains),
            "replace novice offers once with offhand emerald block");
        player.closeContainer();
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        int count = refreshed.size();
        check(villager.updateTrades(level, 1) && villager.getOffers().size() == count + 1, "Paper additive trade update");
        acquisitions = 0;
        cancelOffers = true;
        villager.mobInteract(player, InteractionHand.MAIN_HAND);
        cancelOffers = false;
        check(acquisitions > 0 && villager.getOffers().isEmpty() && !villager.isTrading()
            && player.containerMenu == player.inventoryMenu, "cancelled replacement offers");
        villager.resetOffers();
    }

    private void levels() throws Exception {
        rules.set("quickVillagerLevelUp", true);
        for (int expected : List.of(2, 3, 4, 5, 5)) {
            var previous = List.copyOf(villager.getOffers());
            int before = villager.getVillagerData().level();
            open();
            check(villager.getVillagerData().level() == expected && villager.getVillagerXp() == 0
                && villager.getOffers().containsAll(previous)
                && (villager.getOffers().size() > previous.size()) == (before < 5), "combined career " + expected);
            player.closeContainer();
        }
        rules.set("quickVillagerLevelUp", false);
        villager.setVillagerData(villager.getVillagerData().withLevel(2));
        var recipe = customOffer();
        open();
        check(villager.getOffers().contains(recipe) && villager.getVillagerData().level() == 2, "refresh above novice");
        player.closeContainer();
    }

    private void customOffers() throws Exception {
        rules.set("quickVillagerLevelUp", true);
        for (var profession : List.of(VillagerProfession.NONE, VillagerProfession.NITWIT)) {
            villager.setVillagerData(villager.getVillagerData().withProfession(level.registryAccess(), profession).withLevel(1));
            villager.mobInteract(player, InteractionHand.MAIN_HAND);
            check(villager.getOffers().isEmpty() && !villager.isTrading() && player.containerMenu == player.inventoryMenu,
                "empty merchant " + profession);
            var recipe = customOffer();
            open();
            check(villager.getOffers().getFirst() == recipe && villager.getVillagerData().level() == 1,
                "custom plugin offers " + profession);
            player.closeContainer();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
