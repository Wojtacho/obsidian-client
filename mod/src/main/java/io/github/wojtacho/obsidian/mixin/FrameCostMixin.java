package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.fps.FrameCost;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Measures frames for the FPS counter: where a frame starts, and where it only waits. */
@Mixin(Minecraft.class)
public abstract class FrameCostMixin {
	private static final String ACQUIRE = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V";
	private static final String PRESENT = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V";
	private static final String LIMIT = "Lnet/minecraft/client/FramerateLimiter;limitDisplayFPS(I)V";
	private static final String NANOS = "Lnet/minecraft/util/Util;getNanos()J";

	@Inject(method = "renderFrame", at = @At("HEAD"))
	private void obsidian$frame(boolean advance, CallbackInfo ci) {
		FrameCost.frame();
	}

	@Inject(method = "renderFrame", at = {@At(value = "INVOKE", target = ACQUIRE), @At(value = "INVOKE", target = PRESENT),
			@At(value = "INVOKE", target = LIMIT)})
	private void obsidian$waitBegins(boolean advance, CallbackInfo ci) {
		FrameCost.waitBegins();
	}

	@Inject(method = "renderFrame", at = {@At(value = "INVOKE", target = ACQUIRE, shift = At.Shift.AFTER),
			@At(value = "INVOKE", target = PRESENT, shift = At.Shift.AFTER), @At(value = "INVOKE", target = LIMIT, shift = At.Shift.AFTER)})
	private void obsidian$waitEnds(boolean advance, CallbackInfo ci) {
		FrameCost.waitEnds();
	}

	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = NANOS, ordinal = 0))
	private void obsidian$gpuBegins(boolean advance, CallbackInfo ci) {
		FrameCost.gpuBegins();
	}

	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = NANOS, ordinal = 1))
	private void obsidian$gpuEnds(boolean advance, CallbackInfo ci) {
		FrameCost.gpuEnds();
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void obsidian$tickBegins(CallbackInfo ci) {
		FrameCost.tickBegins();
	}

	@Inject(method = "tick", at = @At("RETURN"))
	private void obsidian$tickEnds(CallbackInfo ci) {
		FrameCost.tickEnds();
	}
}
