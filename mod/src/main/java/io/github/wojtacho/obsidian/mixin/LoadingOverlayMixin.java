package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * When resources finish loading, the loading screen keeps the logo up for one more second and then
 * fades out over another second before the menu becomes usable. Everything is ready at that point,
 * so the overlay is removed right away instead.
 */
@Mixin(LoadingOverlay.class)
public abstract class LoadingOverlayMixin {
	@Shadow @Final private Minecraft minecraft;
	@Shadow private long fadeOutStart;

	@Inject(method = "tick", at = @At("TAIL"))
	private void obsidian$finishNow(CallbackInfo ci) {
		// tick() sets fadeOutStart once loading is done and the menu screen has been initialised.
		if (fadeOutStart != -1L && ObsidianConfig.get().skipLoadingFade
				&& minecraft.gui.overlay() == (Object) this) {
			minecraft.gui.setOverlay(null);
		}
	}
}
