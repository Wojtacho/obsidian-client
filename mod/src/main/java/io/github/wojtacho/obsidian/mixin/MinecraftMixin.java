package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** "Minecraft* 26.3 - Singleplayer" becomes "Obsidian Client 26.3 - Singleplayer". */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Inject(method = "createTitle", at = @At("RETURN"), cancellable = true)
	private void obsidian$title(CallbackInfoReturnable<String> cir) {
		if (ObsidianConfig.get().brandWindowTitle) {
			cir.setReturnValue(cir.getReturnValue().replaceFirst("^Minecraft\\*? ", "Obsidian Client "));
		}
	}

	private boolean obsidian$menuReported;

	/** Prints "[obsidian] menu ready" once the main menu is usable: the end point for start-up timings. */
	@Inject(method = "tick", at = @At("TAIL"))
	private void obsidian$reportMenuReady(CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		if (!obsidian$menuReported && mc.gui.overlay() == null
				&& mc.gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen) {
			obsidian$menuReported = true;
			io.github.wojtacho.obsidian.ObsidianCore.LOG.info("[obsidian] menu ready");
		}
	}
}
