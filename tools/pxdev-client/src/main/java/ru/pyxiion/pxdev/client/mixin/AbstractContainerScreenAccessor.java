package ru.pyxiion.pxdev.client.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Container screens keep their origin protected; slot bounds are derived from it for observations. */
@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {
    @Accessor("leftPos")
    int pxdev$leftPos();

    @Accessor("topPos")
    int pxdev$topPos();
}
