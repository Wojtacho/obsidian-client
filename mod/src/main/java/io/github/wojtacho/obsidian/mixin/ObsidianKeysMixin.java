package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.light.Fullbright;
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
			KeyMapping[] more = Arrays.copyOf(keyMappings, keyMappings.length + 1);
			more[keyMappings.length] = Fullbright.KEY;
			keyMappings = more;
		}
	}
}
