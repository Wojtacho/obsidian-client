package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.gui.components.LogoRenderer;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The first main menu fades its logo and buttons in over a second; show it at once. */
@Mixin(TitleScreen.class)
public abstract class TitleScreenFadeMixin {
	@ModifyVariable(method = "<init>(ZLnet/minecraft/client/gui/components/LogoRenderer;)V", at = @At("HEAD"),
			argsOnly = true, ordinal = 0)
	private static boolean obsidian$noFade(boolean fading) {
		return fading && !ObsidianConfig.get().skipLoadingFade;
	}
}
