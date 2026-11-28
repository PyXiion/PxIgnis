package ru.pyxiion.pxdev.client.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 1.21.11 keeps the wheel handler private; the bridge feeds it the same event as a real wheel. */
@Mixin(MouseHandler.class)
public interface MouseHandlerInvoker {
    @Invoker("onScroll")
    void pxdev$onScroll(long window, double xOffset, double yOffset);
}
