package autokit;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** While a preset is chosen, shift-click sends an item to its spot in that preset. */
public final class Sorter {
    static String active; // preset name, or null when off

    /** True if the shift-click was handled here, false to let the game do its normal thing. */
    public static boolean shiftClick(AbstractContainerMenu menu, Slot source) {
        Minecraft mc = Minecraft.getInstance();
        if (active == null || mc.player == null || source == null || !source.hasItem()
                || !menu.getCarried().isEmpty() || !source.mayPickup(mc.player)) return false;

        var kit = Presets.get(mc, active);
        ItemStack item = source.getItem();
        boolean fromInventory = source.container instanceof Inventory;

        if (fromInventory) {
            ItemStack own = kit.get(source.getContainerSlot());
            if (own != null && KitRunner.matches(item, own)) return false; // already in its spot
        }

        for (var e : kit.entrySet()) {
            if (!KitRunner.matches(item, e.getValue())) continue;
            for (Slot target : menu.slots) {
                if (target == source || !(target.container instanceof Inventory)
                        || target.getContainerSlot() != e.getKey() || !target.mayPlace(item)) continue;
                ItemStack there = target.getItem();
                if (KitRunner.matches(there, e.getValue())) {
                    // right item already: only top up a stack that is short
                    if (there.getCount() >= e.getValue().getCount() || there.getCount() >= there.getMaxStackSize()
                            || !ItemStack.isSameItemSameComponents(there, item)) continue;
                } else if (!there.isEmpty()) {
                    // swapping: only inside your own inventory
                    if (!fromInventory || !target.mayPickup(mc.player) || !source.mayPlace(there)) continue;
                }
                click(mc, menu, source);
                click(mc, menu, target);
                if (!menu.getCarried().isEmpty()) click(mc, menu, source); // put the rest back
                return true;
            }
        }
        return false;
    }

    private static void click(Minecraft mc, AbstractContainerMenu menu, Slot slot) {
        mc.gameMode.handleInventoryMouseClick(menu.containerId, slot.index, 0, ClickType.PICKUP, mc.player);
    }
}
