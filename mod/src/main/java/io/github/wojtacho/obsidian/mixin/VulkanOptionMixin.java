package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.PreferredGraphicsApi;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The graphics setting always says Vulkan, in the menu and in options.txt, and offers nothing else. */
@Mixin(Options.class)
public abstract class VulkanOptionMixin {
	@Shadow private PreferredGraphicsApi preferredGraphicsBackendFromStartup;
	@Shadow @Final private OptionInstance<PreferredGraphicsApi> preferredGraphicsBackend;

	@Redirect(method = "<init>", require = 0, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/PreferredGraphicsApi;values()[Lnet/minecraft/client/PreferredGraphicsApi;"))
	private PreferredGraphicsApi[] obsidian$choices() {
		return ObsidianConfig.get().alwaysVulkan ? new PreferredGraphicsApi[] {PreferredGraphicsApi.VULKAN} : PreferredGraphicsApi.values();
	}

	@Inject(method = "load", at = @At("RETURN"))
	private void obsidian$loaded(CallbackInfo ci) {
		if (ObsidianConfig.get().alwaysVulkan) {
			preferredGraphicsBackend.set(PreferredGraphicsApi.VULKAN);
			preferredGraphicsBackendFromStartup = PreferredGraphicsApi.VULKAN;
		}
	}

	@Inject(method = "save", at = @At("HEAD"))
	private void obsidian$saved(CallbackInfo ci) {
		if (ObsidianConfig.get().alwaysVulkan) {
			preferredGraphicsBackend.set(PreferredGraphicsApi.VULKAN);
		}
	}
}
