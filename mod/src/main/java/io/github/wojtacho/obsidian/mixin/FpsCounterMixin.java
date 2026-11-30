package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.fps.FrameCost;
import io.github.wojtacho.obsidian.ui.Theme;
import io.github.wojtacho.obsidian.ui.Ui;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The FPS counter: what the computer could draw without VSync. F3 keeps showing what is really drawn. */
@Mixin(Hud.class)
public abstract class FpsCounterMixin {
	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void obsidian$fps(GuiGraphicsExtractor g, DeltaTracker delta, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (!ObsidianConfig.get().fpsCounter || ((Hud) (Object) this).isHidden() || mc.getDebugOverlay().showDebugScreen() || FrameCost.fps() == 0) {
			return;
		}
		String n = Integer.toString(FrameCost.fps());
		int nw = Ui.width(n, Ui.NORMAL, true), fw = Ui.width("FPS", Ui.SMALL, false);
		Ui.round(g, 4, 4, nw + fw + 15, 16, 4, 0x8C0F0D16);
		Ui.text(g, n, 10, 12, Ui.NORMAL, true, 0xFFFFFFFF);
		Ui.text(g, "FPS", 10 + nw + 3, 12, Ui.SMALL, false, Theme.ACCENT_TEXT);
	}
}
