package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.zoom.Zoom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While zooming, the wheel zooms and the mouse turns slower. */
@Mixin(MouseHandler.class)
public abstract class ZoomMouseMixin {
	@Shadow @Final private Minecraft minecraft;

	@Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
	private void obsidian$zoom(long handle, double dx, double dy, CallbackInfo ci) {
		if (handle != 0 && handle == minecraft.getWindow().handle() && Zoom.scroll(dy)) {
			ci.cancel();
		}
	}

	@ModifyArg(method = "turnPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"), index = 0)
	private double obsidian$x(double x) {
		return x / Zoom.magnification();
	}

	@ModifyArg(method = "turnPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"), index = 1)
	private double obsidian$y(double y) {
		return y / Zoom.magnification();
	}
}
