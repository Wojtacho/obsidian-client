package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.startup.BlockCachePrecompute;
import net.minecraft.server.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Bootstrap.class)
public abstract class BootstrapMixin {
	/** Blocks and Items are fully set up here: safe to build the deferred block caches in parallel. */
	@Inject(method = "bootStrap", at = @At("TAIL"))
	private static void obsidian$buildBlockCaches(CallbackInfo ci) {
		BlockCachePrecompute.buildDeferred();
	}
}
