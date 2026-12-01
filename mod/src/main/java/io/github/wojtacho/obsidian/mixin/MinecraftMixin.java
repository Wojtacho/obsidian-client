package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** "Minecraft* 26.3 - Singleplayer" becomes "Obsidian Client 26.3 - Singleplayer". */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Inject(method = "createTitle", at = @At("RETURN"), cancellable = true)
	private void obsidian$title(CallbackInfoReturnable<String> cir) {
		if (ObsidianConfig.get().brandWindowTitle) {
			cir.setReturnValue(cir.getReturnValue().replaceFirst("^Minecraft\\*? ", "Obsidian Client "));
		}
	}

	private boolean obsidian$menuReported;

	/** Keeps the services discovery Minecraft made at start; switching accounts makes the new account's services from it. */
	@ModifyArg(method = "<init>", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/Services;create(Lcom/mojang/authlib/services/MinecraftServicesDiscoveryService;Ljava/io/File;)Lnet/minecraft/server/Services;"),
			index = 0)
	private com.mojang.authlib.services.MinecraftServicesDiscoveryService obsidian$keepDiscovery(
			com.mojang.authlib.services.MinecraftServicesDiscoveryService discovery) {
		io.github.wojtacho.obsidian.account.SessionSwitcher.discovery = discovery;
		return discovery;
	}

	/** The agent's copy of ClassCache lives in the system class loader (this mod jar has its own, unused, copy). */
	private static String obsidian$classCacheStats() {
		try {
			return (String) ClassLoader.getSystemClassLoader().loadClass("io.github.wojtacho.obsidian.early.ClassCache")
					.getMethod("stats").invoke(null);
		} catch (ReflectiveOperationException | LinkageError e) {
			return "not installed";
		}
	}

	/** Prints "[obsidian] menu ready" once the main menu is usable: the end point for start-up timings. */
	@Inject(method = "tick", at = @At("TAIL"))
	private void obsidian$reportMenuReady(CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		if (!obsidian$menuReported && mc.gui.overlay() == null
				&& mc.gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen) {
			obsidian$menuReported = true;
			io.github.wojtacho.obsidian.account.AppBridge.menuReady();
			io.github.wojtacho.obsidian.ObsidianCore.LOG.info("[obsidian] menu ready (class cache: {})", obsidian$classCacheStats());
		}
	}
}
