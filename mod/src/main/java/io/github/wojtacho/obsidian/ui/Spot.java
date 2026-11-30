package io.github.wojtacho.obsidian.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

/** A button that draws itself with a lambda. The name is for narration and tests. */
public class Spot extends Button {
	public interface Painter {
		void paint(GuiGraphicsExtractor g, Spot s, boolean hot);
	}

	private final Runnable action;
	private final Painter painter;

	public Spot(int x, int y, int w, int h, String name, Runnable action, Painter painter) {
		super(x, y, w, h, Component.literal(name), b -> {}, DEFAULT_NARRATION);
		this.action = action;
		this.painter = painter;
	}

	public Spot tip(String text) {
		setTooltip(Tooltip.create(Component.literal(text)));
		return this;
	}

	public Spot enabled(boolean on) {
		active = on;
		return this;
	}

	@Override
	public void onPress(InputWithModifiers input) {
		action.run();
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		painter.paint(g, this, active && isHoveredOrFocused());
	}

	/** An icon without a box. */
	public static Spot icon(int x, int y, int size, String icon, String name, Runnable action) {
		return new Spot(x, y, size, size, name, action, (g, s, hot) -> {
			if (hot) {
				Ui.round(g, s.getX(), s.getY(), size, size, 4, 0x26FFFFFF);
			}
			int i = Math.round(size * 0.68f);
			Ui.icon(g, icon, s.getX() + (size - i) / 2, s.getY() + (size - i) / 2, i, !s.active ? Theme.DIM : hot ? 0xFFFFFFFF : 0xFFD8D2E8);
		}).tip(name);
	}

	/** Primary (accent) or quiet (outlined) rounded button. */
	public static Spot button(int x, int y, int w, int h, String label, String icon, boolean primary, int size, Runnable action) {
		return new Spot(x, y, w, h, label, action, (g, s, hot) -> {
			int fill = primary ? (!s.active ? 0xFF2A2338 : hot ? 0xFF8F6BFF : 0xFF7548F5) : hot ? 0x33FFFFFF : 0x14FFFFFF;
			if (primary) {
				Ui.round(g, s.getX(), s.getY(), w, h, 5, fill);
			} else {
				Ui.round(g, s.getX(), s.getY(), w, h, 5, fill, hot ? 0x66FFFFFF : 0x24FFFFFF);
			}
			int color = !s.active ? Theme.DIM : 0xFFFFFFFF;
			int iw = icon == null ? 0 : size + 4;
			String t = Ui.fit(s.getMessage().getString(), w - 8 - iw, size, primary);
			int tx = s.getX() + (w - Ui.width(t, size, primary) - iw) / 2;
			if (icon != null) {
				Ui.icon(g, icon, tx, s.getY() + (h - size) / 2, size, color);
			}
			Ui.text(g, t, tx + iw, s.getY() + h / 2, size, primary, color);
		});
	}
}
