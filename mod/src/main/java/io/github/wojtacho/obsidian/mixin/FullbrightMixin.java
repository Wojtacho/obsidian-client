package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.light.Fullbright;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fullbright: white ambient light. The Darkness and Blindness effects still work. The lightmap is redrawn whenever
 * fullbright changes: BadOptimizations otherwise skips that until the sky's light changes, which it never does in a
 * world or on a server with a fixed time.
 */
@Mixin(LightmapRenderStateExtractor.class)
public abstract class FullbrightMixin {
	@Shadow private boolean needsUpdate;
	@Unique private float obsidian$drawn;

	@Inject(method = "extract", at = @At("HEAD"))
	private void obsidian$changed(LightmapRenderState state, float partialTicks, CallbackInfo ci) {
		if (Fullbright.amount() != obsidian$drawn) {
			needsUpdate = true;
		}
	}

	@Inject(method = "extract", at = @At("TAIL"))
	private void obsidian$bright(LightmapRenderState state, float partialTicks, CallbackInfo ci) {
		float a = Fullbright.amount();
		if (!state.needsUpdate || needsUpdate) { // not updated, or no world yet
			return;
		}
		obsidian$drawn = a;
		if (a > 0 && state.ambientColor != null) {
			state.ambientColor = new Vector3f(state.ambientColor).lerp(new Vector3f(1, 1, 1), a);
		}
	}
}
