package io.github.wojtacho.obsidian.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Obsidian Client's colours (the same as the app's) and a few drawing helpers. */
public final class Theme {
	public static final int BACKGROUND = 0xFF0C0A10;
	public static final int PANEL = 0xEE0C0A10;
	public static final int CARD = 0xCC17131F;
	public static final int CARD_HOVER = 0xE0221C2E;
	public static final int BORDER = 0x26FFFFFF;
	public static final int ACCENT = 0xFF9068FF;
	public static final int ACCENT_SOFT = 0x409068FF;
	public static final int ACCENT_TEXT = 0xFFB9A2FF;
	public static final int TEXT = 0xFFECE8F5;
	public static final int MUTED = 0xFFA8A0BC;
	public static final int DIM = 0xFF6E6880;
	public static final int ERROR = 0xFFFF8A8A;
	public static final int SUCCESS = 0xFF8AE6A8;

	public static final Identifier ICON = Identifier.fromNamespaceAndPath("obsidiancore", "icon.png");

	private Theme() {}

	/** A filled rectangle with a 1-pixel border. */
	public static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, int fill, int border) {
		g.fill(x, y, x + w, y + h, fill);
		g.outline(x, y, w, h, border);
	}

	/** A soft shadow fading out to the right of x (for the side panel). */
	public static void shadowRight(GuiGraphicsExtractor g, int x, int top, int bottom, int size) {
		for (int i = 0; i < size; i++) {
			int a = (int) (0x50 * (1 - i / (float) size) * (1 - i / (float) size));
			g.fill(x + i, top, x + i + 1, bottom, a << 24);
		}
	}
}
