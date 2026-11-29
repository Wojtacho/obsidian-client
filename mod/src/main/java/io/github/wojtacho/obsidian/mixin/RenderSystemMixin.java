package io.github.wojtacho.obsidian.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import io.github.wojtacho.obsidian.startup.EarlyWindow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RenderSystem.class)
public abstract class RenderSystemMixin {
	/** Minecraft's first SDL call: the early window's event thread must be finished by now. */
	@Inject(method = "initBackendSystem", at = @At("HEAD"))
	private static void obsidian$stopEarlyEvents(CallbackInfoReturnable<?> cir) {
		EarlyWindow.stopEventThread();
	}
}
