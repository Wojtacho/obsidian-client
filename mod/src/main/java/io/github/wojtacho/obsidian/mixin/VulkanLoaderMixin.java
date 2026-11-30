package io.github.wojtacho.obsidian.mixin;

import com.mojang.blaze3d.platform.NativeLibrariesBootstrap;
import io.github.wojtacho.obsidian.startup.EarlyWindow;
import org.lwjgl.vulkan.VK;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The preLaunch early window already loaded Vulkan; loading it again fails, and Minecraft would think it is missing. */
@Mixin(NativeLibrariesBootstrap.class)
public abstract class VulkanLoaderMixin {
	@Redirect(method = "tryLoadingVulkan", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK;create()V"))
	private static void obsidian$once() {
		if (!EarlyWindow.vulkanCreated()) {
			VK.create();
		}
	}
}
