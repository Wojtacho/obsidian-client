package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.startup.BlockCachePrecompute;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Minecraft's start-up loop that registers every block state and builds its shape cache. */
@Mixin(Blocks.class)
public abstract class BlocksMixin {
	@Inject(method = "lambda$static$429", at = @At("HEAD"))
	private static void obsidian$begin(CallbackInfo ci) {
		BlockCachePrecompute.beginRegistration();
	}

	@Inject(method = "lambda$static$429", at = @At("TAIL"))
	private static void obsidian$end(CallbackInfo ci) {
		BlockCachePrecompute.endRegistration();
	}
}
