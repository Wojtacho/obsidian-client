package io.github.wojtacho.obsidian.mixin;

import com.mojang.renderpearl.api.device.GpuBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.PreferredGraphicsApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only Vulkan is tried: without it Minecraft says so and closes instead of quietly using OpenGL. */
@Mixin(PreferredGraphicsApi.class)
public abstract class VulkanBackendsMixin {
	@Inject(method = "getBackendsToTry", at = @At("HEAD"), cancellable = true)
	private void obsidian$onlyVulkan(CallbackInfoReturnable<GpuBackend[]> cir) {
		if (ObsidianConfig.get().alwaysVulkan) {
			cir.setReturnValue(new GpuBackend[] {new VulkanBackend()});
		}
	}
}
