package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.light.Fullbright;
import io.github.wojtacho.obsidian.settings.SettingsScreen;
import io.github.wojtacho.obsidian.zoom.Zoom;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

/** Obsidian's keys in the Controls screen and options.txt. */
@Mixin(Options.class)
public abstract class ObsidianKeysMixin {
	@Shadow @Final @Mutable public KeyMapping[] keyMappings;

	@Inject(method = "load", at = @At("HEAD"))
	private void obsidian$keys(CallbackInfo ci) {
		if (!Arrays.asList(keyMappings).contains(Fullbright.KEY)) {
			KeyMapping[] own = {Fullbright.KEY, Zoom.KEY, SettingsScreen.KEY};
			KeyMapping[] more = Arrays.copyOf(keyMappings, keyMappings.length + own.length);
			System.arraycopy(own, 0, more, keyMappings.length, own.length);
			keyMappings = more;
		}
	}
}
