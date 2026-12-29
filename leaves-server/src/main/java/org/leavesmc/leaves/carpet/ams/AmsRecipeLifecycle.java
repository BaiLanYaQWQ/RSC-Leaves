// SPDX-License-Identifier: LGPL-3.0-or-later
// Adapted from Lophine 26.3 and Carpet AMS Addition 750310179368b2569dd6121a2769b2fb1bbc7343.
package org.leavesmc.leaves.carpet.ams;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.enchantment.Enchantments;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisPossession;

/** One owner per recipe manager. Never reload world data packs or remove recipes registered by plugins. */
public final class AmsRecipeLifecycle {
    private static final int BONE = 1;
    private static final int DISPENSER = 2;
    private static final int APPLE = 4;
    private static final int ELYTRA = 8;
    private static final int BUTTON = 16;
    private static final int PUMPKIN = 32;
    private static final int LEATHER = 64;

    private record Registered(int option, RecipeHolder<?> holder) {}

    private final List<Registered> registered = new ArrayList<>();
    private int applied;

    public AmsRecipeLifecycle(RecipeMap recipes) {
        applied = settings();
        enable(recipes, applied);
    }

    private static int settings() {
        return (GeneralCompatConfig.betterCraftableBoneBlock ? BONE : 0)
            | (GeneralCompatConfig.betterCraftableDispenser ? DISPENSER : 0)
            | (GeneralCompatConfig.craftableEnchantedGoldenApples ? APPLE : 0)
            | (GeneralCompatConfig.craftableElytra ? ELYTRA : 0)
            | (GeneralCompatConfig.betterCraftablePolishedBlackStoneButton ? BUTTON : 0)
            | (GeneralCompatConfig.craftableCarvedPumpkin ? PUMPKIN : 0)
            | (GeneralCompatConfig.rottenFleshBurnedIntoLeather ? LEATHER : 0);
    }

    public static void tick(MinecraftServer server) {
        var manager = server.getRecipeManager();
        var rules = manager.carpetRecipes;
        int desired = settings();
        if (desired != rules.applied) rules.refresh(server, manager, desired);
    }

    public static void loggedIn(ServerPlayer player) {
        RecipeManager manager = player.level().getServer().getRecipeManager();
        var rules = manager.carpetRecipes;
        if (!rules.registered.isEmpty()) rules.grant(player, manager.recipes, rules.applied);
    }

    private void refresh(MinecraftServer server, RecipeManager manager, int desired) {
        // BotList owns synthetic players separately. Snapshot both before any discovery event.
        var bots = server.getBotList().bots.stream().filter(bot -> bot.isCarpetBot() && !bot.isRemoved()).toList();
        var players = new ArrayList<>(server.getPlayerList().getPlayers());
        players.addAll(bots);
        int added = desired & ~applied;
        var recipes = manager.recipes;
        var removed = new ArrayList<RecipeHolder<?>>();
        for (var it = registered.iterator(); it.hasNext();) {
            Registered item = it.next();
            RecipeHolder<?> holder = item.holder;
            if (recipes.byKey(holder.id()) != holder) {
                it.remove(); // a plugin replaced or removed this recipe
            } else if ((desired & item.option) == 0) {
                removed.add(holder);
                it.remove();
            }
        }
        // Display IDs still refer to the old generation at this point.
        if (!removed.isEmpty()) {
            for (var player : players) player.resetRecipes(removed);
            for (var holder : removed) recipes.removeRecipe(holder.id());
        }
        enable(recipes, added);
        applied = desired;
        manager.carpetRefreshRecipeData();
        server.getPlayerList().reloadRecipes();
        // PossessionSync handles attach and return. An attached client also needs the new
        // display IDs for every previously unlocked recipe when the generation changes.
        for (var bot : bots) {
            if (!bot.isRemoved() && TisPossession.controlled(bot)) {
                bot.connection.send(new ClientboundUpdateRecipesPacket(
                    manager.getSynchronizedItemProperties(), manager.getSynchronizedStonecutterRecipes()));
                bot.getRecipeBook().sendInitialRecipeBook(bot);
            }
        }
        if (added != 0) {
            for (var player : players) {
                if (!player.isRemoved() && player.connection != null && player.connection.isAcceptingMessages()) grant(player, recipes, added);
            }
        }
    }

    private void grant(ServerPlayer player, RecipeMap recipes, int mask) {
        var grants = new ArrayList<RecipeHolder<?>>();
        for (Registered item : registered) {
            RecipeHolder<?> holder = item.holder;
            if ((item.option & mask) != 0 && recipes.byKey(holder.id()) == holder
                && !player.getRecipeBook().contains(holder.id())) grants.add(holder);
        }
        if (!grants.isEmpty()) player.awardRecipes(grants); // keeps PlayerRecipeDiscoverEvent
    }

    private void register(RecipeMap recipes, int option, String name, Recipe<?> recipe) {
        var id = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("carpetamsaddition", name));
        if (recipes.byKey(id) != null) return;
        recipes.addRecipe(new RecipeHolder<>(id, recipe));
        // Paper replaces holders with runtime-added copies, so save the actual published instance.
        registered.add(new Registered(option, recipes.byKey(id)));
    }

    private void enable(RecipeMap recipes, int mask) {
        if ((mask & BONE) != 0) {
            register(recipes, BONE, "bone_block", shaped(Items.BONE_BLOCK, 3,
                Map.of('#', Ingredient.of(Items.BONE)), "###", "###", "###"));
        }
        if ((mask & DISPENSER) != 0) {
            register(recipes, DISPENSER, "dispenser1", shaped(Items.DISPENSER, 1,
                Map.of('S', Ingredient.of(Items.STICK), 'D', Ingredient.of(Items.DROPPER), 'X', Ingredient.of(Items.STRING)),
                " SX", "SDX", " SX"));
            register(recipes, DISPENSER, "dispenser2", shapeless(Items.DISPENSER, Items.BOW, Items.DROPPER));
        }
        if ((mask & APPLE) != 0) {
            register(recipes, APPLE, "enchanted_golden_apple", shaped(Items.ENCHANTED_GOLDEN_APPLE, 1,
                Map.of('#', Ingredient.of(Items.GOLD_BLOCK), 'A', Ingredient.of(Items.APPLE)), "###", "#A#", "###"));
        }
        if ((mask & ELYTRA) != 0) {
            register(recipes, ELYTRA, "elytra", shaped(Items.ELYTRA, 1,
                Map.of('P', Ingredient.of(Items.PHANTOM_MEMBRANE), 'S', Ingredient.of(Items.STICK),
                    '*', Ingredient.of(Items.SADDLE), 'L', Ingredient.of(Items.STRING)), "PSP", "P*P", "PLP"));
        }
        if ((mask & BUTTON) != 0) {
            register(recipes, BUTTON, "polished_blackstone_button", shapeless(Items.POLISHED_BLACKSTONE_BUTTON, Items.DEEPSLATE));
        }
        if ((mask & PUMPKIN) != 0) register(recipes, PUMPKIN, "carved_pumpkin", new PumpkinRecipe());
        if ((mask & LEATHER) != 0) {
            register(recipes, LEATHER, "leather", new SmeltingRecipe(new Recipe.CommonInfo(true),
                new AbstractCookingRecipe.CookingBookInfo(CookingBookCategory.MISC, ""), Ingredient.of(Items.ROTTEN_FLESH),
                new ItemStackTemplate(Items.LEATHER), 0.1F, 50));
        }
    }

    private static ShapedRecipe shaped(Item output, int count, Map<Character, Ingredient> keys, String... pattern) {
        return new ShapedRecipe(new Recipe.CommonInfo(true), new CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, ""),
            ShapedRecipePattern.of(keys, pattern), new ItemStackTemplate(output, count));
    }

    private static ShapelessRecipe shapeless(Item output, Item... ingredients) {
        List<Ingredient> input = new ArrayList<>();
        for (var ingredient : ingredients) input.add(Ingredient.of(ingredient));
        return new ShapelessRecipe(new Recipe.CommonInfo(true), new CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, ""),
            new ItemStackTemplate(output), input);
    }

    /** Apply the shears remainder to this recipe only, leaving other plugins' pumpkin recipes untouched. */
    private static final class PumpkinRecipe extends ShapelessRecipe {
        PumpkinRecipe() {
            super(new Recipe.CommonInfo(true), new CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, ""),
                new ItemStackTemplate(Items.CARVED_PUMPKIN), List.of(Ingredient.of(Items.SHEARS), Ingredient.of(Items.PUMPKIN)));
        }

        @Override
        public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
            var result = super.getRemainingItems(input);
            for (int slot = 0; slot < input.size(); ++slot) {
                var original = input.getItem(slot);
                if (!original.is(Items.SHEARS)) continue;
                var shears = original.copyWithCount(1);
                if (shears.isDamageableItem() && !GeneralCompatConfig.infiniteDurability) {
                    int unbreaking = 0;
                    for (var enchantment : shears.getEnchantments().entrySet()) {
                        if (enchantment.getKey().is(Enchantments.UNBREAKING)) unbreaking = enchantment.getIntValue();
                    }
                    if (unbreaking == 0 || ThreadLocalRandom.current().nextInt(unbreaking + 1) == 0) {
                        shears.setDamageValue(shears.getDamageValue() + 1);
                        if (shears.getDamageValue() >= shears.getMaxDamage()) shears = ItemStack.EMPTY;
                    }
                }
                result.set(slot, shears);
                break;
            }
            return result;
        }
    }
}
