package io.github.wojtacho.obsidian.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/** Drawing for the main menu: Poppins text, rounded panels, Lucide icons. All y positions are vertical centres for text. */
public final class Ui {
	public static final int SMALL = 7, NORMAL = 9, BIG = 13;
	public static final int PANEL = 0xD60F0D16, PANEL_BORDER = 0x1FFFFFFF;

	private static final Map<String, FontDescription> FONTS = new HashMap<>();
	private static final Map<String, Identifier> ICONS = new HashMap<>();
	private static final Identifier CORNER = id("textures/menu/corner.png");
	private static final Identifier RING = id("textures/menu/corner_ring.png");

	private Ui() {}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath("obsidiancore", path);
	}

	private static Font font() {
		return Minecraft.getInstance().font;
	}

	/** Text in Poppins, rasterised for the current GUI scale so it stays sharp. */
	public static Component styled(String s, int size, boolean bold) {
		if (!s.chars().allMatch(c -> c < 0x180 || "–—…·•».".indexOf(c) >= 0)) {
			return Component.literal(s); // not in Poppins (a world named in Japanese, say): Minecraft's font
		}
		int scale = Math.max(1, Math.min(4, Math.round((float) Minecraft.getInstance().getWindow().getGuiScale())));
		// Only the sizes that are used exist as semibold/medium pairs.
		FontDescription f = FONTS.computeIfAbsent((bold || size == BIG ? "semibold_" : "medium_") + size + "_" + scale,
				k -> new FontDescription.Resource(id(k)));
		return Component.literal(s).withStyle(st -> st.withFont(f));
	}

	public static int width(String s, int size, boolean bold) {
		return font().width(styled(s, size, bold));
	}

	public static void text(GuiGraphicsExtractor g, String s, int x, int cy, int size, boolean bold, int color) {
		g.text(font(), styled(s, size, bold), x, Math.round(cy - 7 + 0.35f * size), color, false);
	}

	public static void centered(GuiGraphicsExtractor g, String s, int cx, int cy, int size, boolean bold, int color) {
		text(g, s, cx - width(s, size, bold) / 2, cy, size, bold, color);
	}

	public static void right(GuiGraphicsExtractor g, String s, int rx, int cy, int size, boolean bold, int color) {
		text(g, s, rx - width(s, size, bold), cy, size, bold, color);
	}

	/** Shortened with "…" to fit. */
	public static String fit(String s, int max, int size, boolean bold) {
		if (width(s, size, bold) <= max) {
			return s;
		}
		int lo = 0, hi = s.length();
		while (lo < hi) {
			int mid = (lo + hi + 1) / 2;
			if (width(s.substring(0, mid) + "…", size, bold) <= max) {
				lo = mid;
			} else {
				hi = mid - 1;
			}
		}
		return s.substring(0, lo).stripTrailing() + "…";
	}

	public static void icon(GuiGraphicsExtractor g, String name, int x, int y, int size, int color) {
		Identifier t = ICONS.computeIfAbsent(name, n -> id("textures/menu/icons/" + n.replace('-', '_') + ".png"));
		g.blit(RenderPipelines.GUI_TEXTURED, t, x, y, 0, 0, size, size, 48, 48, 48, 48, color);
	}

	public static void logo(GuiGraphicsExtractor g, int x, int y, int size) {
		g.blit(RenderPipelines.GUI_TEXTURED, Theme.ICON, x, y, 0, 0, size, size, 128, 128, 128, 128);
	}

	public static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int fill) {
		r = Math.min(r, Math.min(w, h) / 2);
		g.fill(x + r, y, x + w - r, y + h, fill);
		g.fill(x, y + r, x + r, y + h - r, fill);
		g.fill(x + w - r, y + r, x + w, y + h - r, fill);
		corners(g, CORNER, x, y, w, h, r, fill);
	}

	public static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int fill, int border) {
		round(g, x, y, w, h, r, fill);
		r = Math.min(r, Math.min(w, h) / 2);
		g.fill(x + r, y, x + w - r, y + 1, border);
		g.fill(x + r, y + h - 1, x + w - r, y + h, border);
		g.fill(x, y + r, x + 1, y + h - r, border);
		g.fill(x + w - 1, y + r, x + w, y + h - r, border);
		corners(g, RING, x, y, w, h, r, border);
	}

	private static void corners(GuiGraphicsExtractor g, Identifier t, int x, int y, int w, int h, int r, int color) {
		if (r <= 0) {
			return;
		}
		var p = RenderPipelines.GUI_TEXTURED;
		g.blit(p, t, x, y, 0, 0, r, r, 32, 32, 32, 32, color);
		g.blit(p, t, x + w - r, y, 32, 0, r, r, -32, 32, 32, 32, color);
		g.blit(p, t, x, y + h - r, 0, 32, r, r, 32, -32, 32, 32, color);
		g.blit(p, t, x + w - r, y + h - r, 32, 32, r, r, -32, -32, 32, 32, color);
	}
}
