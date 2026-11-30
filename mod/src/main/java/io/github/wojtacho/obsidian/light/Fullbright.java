package io.github.wojtacho.obsidian.light;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.wojtacho.obsidian.ObsidianConfig;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Everything as bright as in daylight, faded in and out. Toggled with a key (B by default, in Controls). */
public final class Fullbright {
	public static final KeyMapping KEY = new KeyMapping("key.obsidian.fullbright",
			InputConstants.Type.KEYBOARD.getOrCreate(5).getValue(), KeyMapping.Category.GAMEPLAY); // B
	private static float amount = -1;

	private Fullbright() {}

	public static void tick(Minecraft mc) {
		boolean on = ObsidianConfig.get().fullbright;
		if (mc.player != null) {
			while (KEY.consumeClick()) {
				on = !on;
				ObsidianConfig.get().fullbright = on;
				ObsidianConfig.get().save();
				mc.gui.hud.setOverlayMessage(Component.translatable(on ? "obsidian.fullbright.on" : "obsidian.fullbright.off"), false);
			}
		}
		float want = on ? 1 : 0;
		amount = amount < 0 ? want : amount + Math.max(-0.2f, Math.min(0.2f, want - amount));
	}

	/** 0 normal .. 1 fully bright. */
	public static float amount() {
		return Math.max(0, amount);
	}
}
