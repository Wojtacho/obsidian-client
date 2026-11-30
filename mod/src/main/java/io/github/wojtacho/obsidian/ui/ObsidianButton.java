package io.github.wojtacho.obsidian.ui;

import io.github.wojtacho.obsidian.mixin.WidgetTooltipAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Obsidian Client's button. {@link Style#MENU} is a borderless, left-aligned row for the main menu;
 * the others are boxed. A button can stand in for another one ({@link #proxyFor}): it then presses that
 * button and copies its label, tooltip and enabled state every frame, so other mods' buttons keep working.
 */
public class ObsidianButton extends Button {
	public enum Style { MENU, NORMAL, PRIMARY, DANGER }

	private final Style style;
	private final Consumer<InputWithModifiers> action;
	private AbstractButton source;

	public ObsidianButton(int x, int y, int w, int h, Component label, Style style, Runnable action) {
		this(x, y, w, h, label, style, input -> action.run());
	}

	public ObsidianButton(int x, int y, int w, int h, Component label, Style style, Consumer<InputWithModifiers> action) {
		super(x, y, w, h, label, b -> {}, DEFAULT_NARRATION);
		this.style = style;
		this.action = action;
	}

	/** A menu row that presses {@code original}, which is hidden. */
	public static ObsidianButton proxyFor(AbstractButton original, int x, int y, int w, int h, Style style) {
		ObsidianButton b = new ObsidianButton(x, y, w, h, original.getMessage(), style, original::onPress);
		b.source = original;
		b.syncFromSource();
		original.visible = false;
		return b;
	}

	private void syncFromSource() {
		if (source != null) {
			active = source.active;
			setMessage(source.getMessage());
			setTooltip(((WidgetTooltipAccessor) source).obsidian$tooltip().get());
		}
	}

	@Override
	public void onPress(InputWithModifiers input) {
		action.accept(input);
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		syncFromSource();
		Font font = Minecraft.getInstance().font;
		boolean hot = active && isHoveredOrFocused();
		int x = getX(), y = getY(), w = getWidth(), h = getHeight();
		int textColor = !active ? Theme.DIM : Theme.TEXT;
		int ty = y + (h - 8) / 2;
		switch (style) {
			case MENU -> {
				if (hot) {
					g.fill(x, y, x + w, y + h, Theme.ACCENT_SOFT);
					g.fill(x, y, x + 2, y + h, Theme.ACCENT);
				}
				g.text(font, getMessage(), x + (hot ? 12 : 10), ty, textColor, true);
			}
			case NORMAL, DANGER -> {
				int border = hot ? (style == Style.DANGER ? 0xFFE06060 : Theme.ACCENT) : Theme.BORDER;
				Theme.card(g, x, y, w, h, hot ? Theme.CARD_HOVER : Theme.CARD, border);
				g.centeredText(font, getMessage(), x + w / 2, ty, style == Style.DANGER && active ? Theme.ERROR : textColor);
			}
			case PRIMARY -> {
				int fill = !active ? 0xFF2A2338 : hot ? 0xFFA283FF : Theme.ACCENT;
				Theme.card(g, x, y, w, h, fill, hot ? 0xFFD4C6FF : 0x40FFFFFF);
				g.centeredText(font, getMessage(), x + w / 2, ty, active ? 0xFFFFFFFF : Theme.DIM);
			}
		}
	}
}
