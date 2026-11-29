package io.github.wojtacho.obsidian.mixin;

import com.mojang.renderpearl.backend.opengl.GlBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import io.github.wojtacho.obsidian.startup.EarlyWindow;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDLVulkan;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The early window already loaded the graphics library (the same file Minecraft asks for). SDL refuses
 * a second load by path, so Minecraft's call becomes "use the loaded one" (path = null), which SDL
 * counts like a normal load, keeping its reference count balanced.
 */
@Mixin({GlBackend.class, VulkanBackend.class})
public abstract class BackendLibraryMixin {
	@Redirect(method = "loadLibrary", at = @At(value = "INVOKE",
			target = "Lorg/lwjgl/sdl/SDLVideo;SDL_GL_LoadLibrary(Ljava/lang/CharSequence;)Z"), require = 0)
	private boolean obsidian$reuseGl(CharSequence path) {
		return SDLVideo.SDL_GL_LoadLibrary(EarlyWindow.glLibraryLoaded() ? null : path);
	}

	@Redirect(method = "loadLibrary", at = @At(value = "INVOKE",
			target = "Lorg/lwjgl/sdl/SDLVulkan;SDL_Vulkan_LoadLibrary(Ljava/lang/CharSequence;)Z"), require = 0)
	private boolean obsidian$reuseVulkan(CharSequence path) {
		return SDLVulkan.SDL_Vulkan_LoadLibrary(EarlyWindow.vulkanLibraryLoaded() ? null : path);
	}
}
