package io.github.wojtacho.obsidian.zoom;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Magnifies the view while the key is held (Z by default, in Controls). The wheel changes how much. */
public final class Zoom {
	public static final KeyMapping KEY = new KeyMapping("key.obsidian.zoom",
			InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_Z).getValue(), KeyMapping.Category.GAMEPLAY);
	public static final float MIN = 1.5f, MAX = 30;

	private static float wanted;      // while the key is held
	private static float current = 1; // what is drawn, moving towards it
	private static long last;
	private static boolean held;

	private Zoom() {}

	public static boolean held() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && mc.gui.screen() == null && KEY.isDown();
	}

	/** Called once per frame: the field of view to draw. */
	public static float fov(float fov) {
		long now = System.nanoTime();
		float dt = Math.min(0.1f, (now - last) / 1e9f);
		last = now;
		boolean on = held();
		if (on && !held) {
			wanted = Math.max(MIN, Math.min(MAX, ObsidianConfig.get().zoom));
		}
		held = on;
		float target = on ? wanted : 1;
		if (!ObsidianConfig.get().zoomSmooth || Math.abs(target / current - 1) < 0.002f) {
			current = target;
		} else { // evenly in magnification, independent of the frame rate
			current = (float) Math.exp(Math.log(current) + (Math.log(target) - Math.log(current)) * (1 - Math.exp(-dt * 16)));
		}
		return current == 1 ? fov : (float) Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(fov) / 2) / current));
	}

	/** True when the wheel was used for the zoom. */
	public static boolean scroll(double dy) {
		if (!held || !held() || !ObsidianConfig.get().zoomScroll || dy == 0) {
			return false;
		}
		wanted = (float) Math.max(MIN, Math.min(MAX, wanted * Math.pow(1.2, Math.signum(dy))));
		return true;
	}

	/** Mouse movement is divided by this, so aiming feels the same. */
	public static float magnification() {
		return current;
	}
}
