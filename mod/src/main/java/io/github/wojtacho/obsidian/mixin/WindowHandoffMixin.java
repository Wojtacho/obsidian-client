package io.github.wojtacho.obsidian.mixin;

import com.mojang.blaze3d.platform.Window;
import com.mojang.renderpearl.api.device.GpuBackend;
import com.mojang.renderpearl.backend.opengl.GlBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import io.github.wojtacho.obsidian.startup.EarlyWindow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Minecraft takes over the early window instead of opening a second one. */
@Mixin(Window.class)
public abstract class WindowHandoffMixin {
	@Redirect(method = "createWindow", at = @At(value = "INVOKE",
			target = "Lcom/mojang/renderpearl/api/device/GpuBackend;createWindow(Ljava/lang/String;IIJ)J"))
	private long obsidian$useEarlyWindow(GpuBackend backend, String title, int width, int height, long flags) {
		String kind = backend instanceof VulkanBackend ? "VULKAN" : backend instanceof GlBackend ? "OPENGL" : "OTHER";
		long early = EarlyWindow.takeOver(kind, title, width, height, flags);
		return early != 0 ? early : backend.createWindow(title, width, height, flags);
	}
}
