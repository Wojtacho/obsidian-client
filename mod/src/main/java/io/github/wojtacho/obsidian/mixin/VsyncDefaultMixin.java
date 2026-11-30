package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Turns VSync on once (the FPS counter shows the FPS without it); switching it off later sticks. */
@Mixin(Options.class)
public abstract class VsyncDefaultMixin {
	@Shadow @Final private OptionInstance<Boolean> enableVsync;

	@Inject(method = "load", at = @At("RETURN"))
	private void obsidian$vsyncOnce(CallbackInfo ci) {
		ObsidianConfig c = ObsidianConfig.get();
		if (!c.vsyncTurnedOn) {
			c.vsyncTurnedOn = true;
			enableVsync.set(true);
			c.save();
			((Options) (Object) this).save();
		}
	}
}
