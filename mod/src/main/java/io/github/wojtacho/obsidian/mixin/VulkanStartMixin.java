package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.PreferredGraphicsApi;
import net.minecraft.client.main.GameConfig;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * As if started with --graphicsBackend VULKAN. This also skips Minecraft's reset of the setting to Default
 * (then OpenGL) after a start that didn't end cleanly.
 */
@Mixin(Minecraft.class)
public abstract class VulkanStartMixin {
	@Redirect(method = "<init>", at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
			target = "Lnet/minecraft/client/main/GameConfig$GameData;forcedGraphicsApi:Lnet/minecraft/client/PreferredGraphicsApi;"))
	private PreferredGraphicsApi obsidian$vulkan(GameConfig.GameData game) {
		return ObsidianConfig.get().alwaysVulkan ? PreferredGraphicsApi.VULKAN : game.forcedGraphicsApi;
	}
}
