package io.github.wojtacho.obsidian.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** A slider over whole steps. Saves when the mouse is released (or a key moved it). */
public class Slider extends AbstractSliderButton {
	private final int min, max, step;
	private final IntFunction<String> label;
	private final IntConsumer live, done;
	private boolean pressed;

	public Slider(int x, int y, int w, int h, String name, int min, int max, int step, int value, IntFunction<String> label, IntConsumer live, IntConsumer done) {
		super(x, y, w, h, Component.literal(name), max == min ? 0 : (double) (Math.max(min, Math.min(max, value)) - min) / (max - min));
		this.min = min;
		this.max = max;
		this.step = step;
		this.label = label;
		this.live = live;
		this.done = done;
	}

	private int current() {
		return min + (int) Math.round(value * (max - min) / step) * step;
	}

	@Override
	protected void updateMessage() {}

	@Override
	protected void applyValue() {
		live.accept(current());
		if (!pressed) {
			done.accept(current());
		}
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		pressed = true;
		super.onClick(event, doubleClick);
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		super.onRelease(event);
		if (pressed) {
			pressed = false;
			done.accept(current());
		}
	}

	@Override
	public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		int x = getX(), cy = getY() + getHeight() / 2, text = 54, w = getWidth() - text;
		double v = max == min ? 0 : (double) (current() - min) / (max - min);
		int knob = x + (int) (v * (w - 8));
		Ui.round(g, x, cy - 2, w, 4, 2, 0x33FFFFFF);
		Ui.round(g, x, cy - 2, knob - x + 4, 4, 2, active ? 0xFF7548F5 : Theme.DIM);
		Ui.round(g, knob, cy - 4, 8, 8, 4, !active ? Theme.DIM : isHoveredOrFocused() ? 0xFFFFFFFF : 0xFFD8D2E8);
		Ui.right(g, Ui.fit(label.apply(current()), text - 4, Ui.SMALL, false), x + getWidth(), cy, Ui.SMALL, false, Theme.TEXT);
		handleCursor(g);
	}
}
