// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1; copyright (c) 2024 fcsailboat.
package org.leavesmc.leaves.carpet;

import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * Recipe-setting screens use real viewer items, return them natively, then send an immutable recipe to the fake owner.
 */
public final class CarpetFakeRecipeMenus {
    private CarpetFakeRecipeMenus() {
    }

    public static boolean interact(ServerPlayer viewer, Entity target, InteractionHand hand) {
        if (!(target instanceof ServerBot actor) || !actor.isCarpetBot() || viewer.isSpectator()) return false;
        String mode = GeneralCompatConfig.quickSettingFakePlayerCraft;
        if ("false".equals(mode) || "sneaking".equals(mode) && !viewer.isShiftKeyDown()) return false;
        var held = viewer.getItemInHand(hand);
        return (held.is(Items.CRAFTING_TABLE) || held.is(Items.STONECUTTER)) && open(viewer, actor, held.is(Items.STONECUTTER));
    }

    private static boolean allowed(ServerPlayer viewer, ServerBot target) {
        if (viewer.isRemoved() || viewer.hasDisconnected() || target == null || target.isRemoved() || target.isDeadOrDying()) return false;
        var source = viewer.createCommandSourceStack();
        return CarpetFakeActionCommands.permitted(source) && CarpetPlayerCommand.canManage(source, target);
    }

    static boolean open(ServerPlayer viewer, ServerBot target, boolean stone) {
        if (!allowed(viewer, target)) return false;
        var access = ContainerLevelAccess.create(viewer.level(), viewer.blockPosition().immutable());
        return viewer.openMenu(new SimpleMenuProvider((id, inventory, player) ->
            stone ? new StoneMenu(id, inventory, access, target) : new CraftMenu(id, inventory, access, target),
            Component.literal(stone ? "Fake player stonecutting recipe" : "Fake player craft recipe"))).isPresent();
    }

    static CarpetFakeActions.Filter item(Item item) {
        return item == Items.AIR ? CarpetFakeActions.EMPTY : new CarpetFakeActions.Filter(BuiltInRegistries.ITEM.getKey(item).toString(), stack -> !stack.isEmpty() && stack.is(item));
    }

    static CarpetFakeActions.Action craft(List<Item> recipe) {
        int[][] outside = {{0, 1, 2, 5, 8}, {0, 3, 6, 7, 8}, {2, 5, 6, 7, 8}, {0, 1, 2, 3, 6}};
        int[][] inside = {{3, 4, 6, 7}, {1, 2, 4, 5}, {0, 1, 3, 4}, {4, 5, 7, 8}};
        for (int quadrant = 0; quadrant < 4; quadrant++) {
            boolean fits = true;
            for (int index : outside[quadrant])
                if (recipe.get(index) != Items.AIR) {
                    fits = false;
                    break;
                }
            if (fits) {
                var filters = new ArrayList<CarpetFakeActions.Filter>();
                for (int index : inside[quadrant]) filters.add(item(recipe.get(index)));
                return CarpetFakeActions.Action.simple("craft_inventory", filters);
            }
        }
        return CarpetFakeActions.Action.simple("craft_table", recipe.stream().map(CarpetFakeRecipeMenus::item).toList());
    }

    private static void set(Player viewer, ServerBot target, CarpetFakeActions.Action action) {
        if (viewer instanceof ServerPlayer player && allowed(player, target)) target.carpetActions.set(action);
    }

    private static final class CraftMenu extends CraftingMenu {
        final ServerBot target;

        CraftMenu(int id, Inventory inventory, ContainerLevelAccess access, ServerBot target) {
            super(id, inventory, access);
            this.target = target;
        }

        @Override
        public void clicked(int slot, int button, ContainerInput input, Player player) {
            if (slot != 0 && stillValid(player)) super.clicked(slot, button, input, player);
        }

        @Override
        public boolean stillValid(Player player) {
            return player instanceof ServerPlayer viewer && allowed(viewer, target);
        }

        @Override
        public void removed(Player player) {
            List<Item> recipe = new ArrayList<>();
            boolean any = false;
            for (int index = 0; index < 9; index++) {
                var stack = getSlot(index + 1).getItem();
                recipe.add(stack.getItem());
                any |= !stack.isEmpty();
            }
            // Always return actual recipe-setting materials, including an empty recipe.
            super.removed(player);
            if (any) set(player, this.target, craft(recipe));
        }
    }

    private static final class StoneMenu extends StonecutterMenu {
        final ServerBot target;

        StoneMenu(int id, Inventory inventory, ContainerLevelAccess access, ServerBot target) {
            super(id, inventory, access);
            this.target = target;
        }

        @Override
        public void clicked(int slot, int button, ContainerInput input, Player player) {
            if (slot != 1 && stillValid(player)) super.clicked(slot, button, input, player);
        }

        @Override
        public boolean stillValid(Player player) {
            return player instanceof ServerPlayer viewer && allowed(viewer, target);
        }

        @Override
        public void removed(Player player) {
            var input = getSlot(0).getItem();
            Item item = input.getItem();
            int selected = this.getSelectedRecipeIndex();
            boolean any = !input.isEmpty();
            super.removed(player);
            if (any && selected >= 0)
                set(player, this.target, new CarpetFakeActions.Action("stonecutting", List.of(item(item)), selected, "", null, false, false, false, net.minecraft.world.phys.Vec3.ZERO, net.minecraft.world.phys.Vec3.ZERO));
        }
    }
}
