package autokit.mixin;

import autokit.Sorter;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerScreen.class)
public abstract class SortMixin {
    @Shadow @Final protected AbstractContainerMenu menu;

    @Inject(method = "slotClicked", at = @At("HEAD"), cancellable = true)
    private void autokit$sort(Slot slot, int slotId, int button, ClickType type, CallbackInfo ci) {
        if (type == ClickType.QUICK_MOVE && Sorter.shiftClick(menu, slot)) ci.cancel();
    }
}
