package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.scene.MenuScene;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The village instead of Minecraft's panorama, in the main menu and (blurred by Minecraft) behind the other menus. */
@Mixin(Screen.class)
public abstract class MenuPanoramaMixin {
	@Shadow public int width;
	@Shadow public int height;

	@Inject(method = "extractPanorama", at = @At("HEAD"), cancellable = true)
	private void obsidian$village(GuiGraphicsExtractor g, float a, CallbackInfo ci) {
		MenuScene.prepare();
		if (MenuScene.ready()) {
			MenuScene.draw(g, width, height);
			ci.cancel();
		}
	}
}
