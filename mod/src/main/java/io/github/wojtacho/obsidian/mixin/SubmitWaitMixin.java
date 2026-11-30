package io.github.wojtacho.obsidian.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import io.github.wojtacho.obsidian.fps.FrameCost;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Submitting waits for the graphics card to finish an earlier frame; with VSync that is mostly the screen. */
@Mixin(VulkanCommandEncoder.class)
public abstract class SubmitWaitMixin {
	private static final String AWAIT = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;awaitSubmitCompletion(JJ)Z";

	@Inject(method = "submit", at = @At(value = "INVOKE", target = AWAIT))
	private void obsidian$begins(CallbackInfo ci) {
		FrameCost.waitBegins();
	}

	@Inject(method = "submit", at = @At(value = "INVOKE", target = AWAIT, shift = At.Shift.AFTER))
	private void obsidian$ends(CallbackInfo ci) {
		FrameCost.waitEnds();
	}
}
