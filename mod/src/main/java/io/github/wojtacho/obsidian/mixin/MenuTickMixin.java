package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.menu.MenuDebug;
import io.github.wojtacho.obsidian.menu.PlayTime;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MenuTickMixin {
	@Inject(method = "tick", at = @At("TAIL"))
	private void obsidian$tick(CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		io.github.wojtacho.obsidian.light.Fullbright.tick(mc);
		io.github.wojtacho.obsidian.settings.SettingsScreen.tick(mc);
		PlayTime.tick(mc);
		MenuDebug.tick(mc);
	}
}
