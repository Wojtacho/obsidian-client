package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.light.Fullbright;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fullbright: white ambient light. The Darkness and Blindness effects still work. */
@Mixin(LightmapRenderStateExtractor.class)
public abstract class FullbrightMixin {
	@Inject(method = "extract", at = @At("TAIL"))
	private void obsidian$bright(LightmapRenderState state, float partialTicks, CallbackInfo ci) {
		float a = Fullbright.amount();
		if (a > 0 && state.needsUpdate && state.ambientColor != null) {
			state.ambientColor = new Vector3f(state.ambientColor).lerp(new Vector3f(1, 1, 1), a);
		}
	}
}
