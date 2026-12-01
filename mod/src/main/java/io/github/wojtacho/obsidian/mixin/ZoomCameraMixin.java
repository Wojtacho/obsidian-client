package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.zoom.Zoom;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Zoom. The hand has a field of view of its own and stays as it is. */
@Mixin(Camera.class)
public abstract class ZoomCameraMixin {
	@Shadow private boolean isPanoramicMode;

	@Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
	private void obsidian$zoom(float partialTicks, CallbackInfoReturnable<Float> cir) {
		if (!isPanoramicMode) {
			float fov = cir.getReturnValueF(), zoomed = Zoom.fov(fov);
			if (zoomed != fov) {
				cir.setReturnValue(zoomed);
			}
		}
	}
}
