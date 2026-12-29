package leavestest;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeCache;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.Level;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerRecipeDiscoverEvent;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.ams.AmsRecipeLifecycle;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import static leavestest.CompatCounterTest.check;

final class CompatCounterRecipesTest implements Listener {
    private static final List<String> OPTIONS = List.of("betterCraftableBoneBlock", "betterCraftableDispenser",
        "craftableEnchantedGoldenApples", "craftableElytra", "betterCraftablePolishedBlackStoneButton",
        "craftableCarvedPumpkin", "rottenFleshBurnedIntoLeather");
    private final CompatCounterTest test;
    private final ServerLevel level;
    private final RecipeManager manager;
    private int discoveries;

    CompatCounterRecipesTest(CompatCounterTest test) {
        this.test = test;
        level = test.level;
        manager = test.server.getRecipeManager();
    }

    @EventHandler public void discover(PlayerRecipeDiscoverEvent event) {
        if (!event.getRecipe().getNamespace().equals("carpetamsaddition")) return;
        discoveries++;
        if (event.getRecipe().getKey().equals("elytra")) event.setCancelled(true);
    }

    private static ResourceKey<Recipe<?>> key(String path) {
        return ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("carpetamsaddition", path));
    }

    private void all(boolean value) throws Exception {
        for (var name : OPTIONS) test.rules.set(name, value);
        AmsRecipeLifecycle.tick(test.server);
    }

    private static CraftingInput input(int width, Item... ingredients) {
        var stacks = new ArrayList<ItemStack>();
        for (var item : ingredients) stacks.add(item == null ? ItemStack.EMPTY : new ItemStack(item));
        return CraftingInput.of(width, ingredients.length / width, stacks);
    }

    private RecipeHolder<CraftingRecipe> craft(String name, Item output, CraftingInput input) {
        var match = manager.getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow(
            () -> new AssertionError("Carpet recipe missing " + name));
        check(match.id().equals(key(name)) && match.value().assemble(input).is(output), "wrong recipe " + name);
        return match;
    }

    void run(ServerPlayer player) throws Exception {
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            all(false);
            var bones = input(3, Items.BONE, Items.BONE, Items.BONE, Items.BONE, Items.BONE, Items.BONE, Items.BONE, Items.BONE, Items.BONE);
            var cache = new RecipeCache(4);
            check(cache.get(level, bones).isEmpty(), "crafter miss before enabling");
            all(true);
            var bone = craft("bone_block", Items.BONE_BLOCK, bones);
            check(bone.value().assemble(bones).getCount() == 3 && cache.get(level, bones).orElseThrow() == bone,
                "cached miss survived registration");
            craft("dispenser1", Items.DISPENSER, input(3, null, Items.STICK, Items.STRING,
                Items.STICK, Items.DROPPER, Items.STRING, null, Items.STICK, Items.STRING));
            craft("dispenser2", Items.DISPENSER, input(2, Items.DROPPER, Items.BOW));
            craft("enchanted_golden_apple", Items.ENCHANTED_GOLDEN_APPLE, input(3, Items.GOLD_BLOCK, Items.GOLD_BLOCK,
                Items.GOLD_BLOCK, Items.GOLD_BLOCK, Items.APPLE, Items.GOLD_BLOCK, Items.GOLD_BLOCK, Items.GOLD_BLOCK, Items.GOLD_BLOCK));
            craft("elytra", Items.ELYTRA, input(3, Items.PHANTOM_MEMBRANE, Items.STICK, Items.PHANTOM_MEMBRANE,
                Items.PHANTOM_MEMBRANE, Items.SADDLE, Items.PHANTOM_MEMBRANE, Items.PHANTOM_MEMBRANE, Items.STRING, Items.PHANTOM_MEMBRANE));
            craft("polished_blackstone_button", Items.POLISHED_BLACKSTONE_BUTTON, input(1, Items.DEEPSLATE));
            var pumpkin = input(2, Items.PUMPKIN, Items.SHEARS);
            var recipe = craft("carved_pumpkin", Items.CARVED_PUMPKIN, pumpkin).value();
            check(recipe.getRemainingItems(pumpkin).get(1).getDamageValue() == 1 && pumpkin.getItem(1).getDamageValue() == 0,
                "shears remainder mutated input");
            pumpkin.getItem(1).setDamageValue(pumpkin.getItem(1).getMaxDamage() - 1);
            check(recipe.getRemainingItems(pumpkin).get(1).isEmpty(), "broken shears still usable");
            var flesh = new SingleRecipeInput(new ItemStack(Items.ROTTEN_FLESH));
            var leather = manager.getRecipeFor(RecipeType.SMELTING, flesh, level).orElseThrow();
            check(leather.id() == key("leather") && leather.value().assemble(flesh).is(Items.LEATHER)
                && leather.value().cookingTime() == 50 && Math.abs(leather.value().experience() - 0.1F) < 0.001F, "leather smelting");

            AmsRecipeLifecycle.loggedIn(player);
            check(discoveries == 8 && player.getRecipeBook().contains(key("dispenser2"))
                && !player.getRecipeBook().contains(key("elytra")), "recipe book grants and veto " + discoveries);

            test.rules.set("betterCraftableBoneBlock", false);
            AmsRecipeLifecycle.tick(test.server);
            check(cache.get(level, bones).isEmpty() && manager.getRecipeFor(RecipeType.CRAFTING, bones, level, bone).isEmpty(),
                "stale recipe cache or hint");
            ordering(bones);
            all(false);
            check(manager.byKey(key("leather")).isEmpty() && manager.byKey(key("elytra")).isEmpty(), "stale recipe IDs");
            carpetRecipeBooks(player);
        } finally {
            HandlerList.unregisterAll(this);
            all(false);
        }
        Bukkit.getLogger().info("[COUNTER] PASS eight AMS recipes, ingredient and durability checks, discovery veto, hint and cache refresh, ordered runtime matches");
    }

    private void carpetRecipeBooks(ServerPlayer fixture) throws Exception {
        var bots = test.server.getBotList();
        var location = fixture.getBukkitEntity().getLocation();
        var state = BotCreateState.builder("CFRecipe", location.clone()).name("CFRecipe").build();
        check(!bots.hasSavedCarpetBot(state.fullName()), "recipe fixture must have no saved profile");
        int before = discoveries;
        ServerBot bot = null;
        ServerBot ordinary = null;
        try {
            bot = bots.createNewBot(state, true);
            ordinary = bots.createNewBot(BotCreateState.builder("LFRecipe", location.clone()).name("LFRecipe").build(), false);
            check(bot != null && ordinary != null && discoveries == before, "spawn with AMS disabled");
            all(true);
            var recipe = manager.byKey(key("bone_block")).orElseThrow();
            check(discoveries == before + 8 && bot.getRecipeBook().contains(recipe.id())
                && !bot.getRecipeBook().contains(key("elytra")), "live Carpet recipe discovery and plugin veto");
            check(ordinary.awardRecipes(List.of(recipe)) == 0 && !ordinary.getRecipeBook().contains(recipe.id())
                && discoveries == before + 8, "ordinary Leaves bot keeps its empty recipe book");
            check(bots.removeBot(bot, BotRemoveEvent.RemoveReason.INTERNAL, null, true, false), "save recipe book");
            bot = bots.createNewBot(state, true);
            check(bot != null && bot.getRecipeBook().contains(recipe.id()) && !bot.getRecipeBook().contains(key("elytra"))
                && discoveries == before + 9, "relogin retains grants and retries only the vetoed recipe");
            all(false);
            check(!bot.getRecipeBook().contains(recipe.id()) && !bot.getRecipeBook().contains(key("leather")), "live recipe removal");
            all(true);
            check(discoveries == before + 17 && bot.getRecipeBook().contains(recipe.id())
                && !bot.getRecipeBook().contains(key("elytra")), "Carpet regrant and second veto");
        } finally {
            for (var actor : new ServerBot[]{bot, ordinary}) {
                if (actor != null && bots.getBot(actor.getUUID()) == actor) {
                    check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false), "cleanup recipe bot");
                }
            }
        }
        Bukkit.getLogger().info("[COUNTER] PASS Carpet bot AMS grants, veto, relogin, removal and regrant; ordinary bot unchanged");
    }

    private void ordering(CraftingInput bones) throws Exception {
        List<Integer> matches = new ArrayList<>();
        class Probe extends ShapelessRecipe {
            private final int index;
            Probe(int index) {
                super(new Recipe.CommonInfo(true), new CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, ""),
                    new ItemStackTemplate(Items.BONE_BLOCK), List.of(Ingredient.of(Items.BONE)));
                this.index = index;
            }

            @Override public boolean matches(CraftingInput input, Level world) {
                matches.add(index);
                if (index == 1) manager.recipes.removeRecipe(key("test_two"));
                return true;
            }
        }
        var first = key("test_one");
        var second = key("test_two");
        var collision = key("bone_block");
        try {
            manager.recipes.addRecipe(new RecipeHolder<>(first, new Probe(1)));
            manager.recipes.addRecipe(new RecipeHolder<>(second, new Probe(2)));
            check(manager.getRecipeFor(RecipeType.CRAFTING, bones, level).orElseThrow().id() == second
                && matches.equals(List.of(1, 2)), "ordered snapshot during reentrant edit");
            check(manager.getRecipeFor(RecipeType.CRAFTING, bones, level).orElseThrow().id() == first, "next lookup stale");
            manager.recipes.addRecipe(new RecipeHolder<>(collision, new Probe(3)));
            var external = manager.recipes.byKey(collision);
            test.rules.set("betterCraftableBoneBlock", true);
            AmsRecipeLifecycle.tick(test.server);
            test.rules.set("betterCraftableBoneBlock", false);
            AmsRecipeLifecycle.tick(test.server);
            check(manager.recipes.byKey(collision) == external, "plugin recipe replaced by toggle");
        } finally {
            manager.recipes.removeRecipe(first);
            manager.recipes.removeRecipe(second);
            manager.recipes.removeRecipe(collision);
            manager.carpetRefreshRecipeData();
        }
    }
}
