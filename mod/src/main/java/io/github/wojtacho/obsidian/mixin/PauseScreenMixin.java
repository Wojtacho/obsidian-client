package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ui.Tr;
import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.gallery.GalleryScreen;
import io.github.wojtacho.obsidian.settings.SettingsScreen;
import io.github.wojtacho.obsidian.ui.Spot;
import io.github.wojtacho.obsidian.ui.Ui;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** The pause menu: centred, icon buttons last, with Obsidian's settings and the screenshots top left. */
@Mixin(PauseScreen.class)
public abstract class PauseScreenMixin extends Screen {
	protected PauseScreenMixin(Component title) {
		super(title);
	}

	/** Title and buttons as one block in the middle of the screen, the row of small icon buttons at its end. */
	@Unique
	private void obsidian$arrange() {
		List<AbstractWidget> icons = new ArrayList<>(), buttons = new ArrayList<>();
		StringWidget heading = null;
		for (GuiEventListener l : children()) {
			if (l instanceof StringWidget s) {
				heading = s;
			} else if (l instanceof AbstractWidget b) {
				(b.getWidth() <= 20 ? icons : buttons).add(b);
			}
		}
		if (heading == null || buttons.isEmpty()) {
			return;
		}
		int top = buttons.stream().mapToInt(AbstractWidget::getY).min().orElseThrow();
		if (!icons.isEmpty()) {
			int row = icons.stream().mapToInt(AbstractWidget::getY).min().orElseThrow();
			for (AbstractWidget b : buttons) {
				if (b.getY() > row) {
					b.setY(b.getY() - 24);
				}
			}
			int end = buttons.stream().mapToInt(AbstractWidget::getBottom).max().orElseThrow();
			icons.forEach(i -> i.setY(end + 4));
		}
		int bottom = Stream.concat(buttons.stream(), icons.stream()).mapToInt(AbstractWidget::getBottom).max().orElseThrow();
		int head = heading.getHeight() + 10;
		int move = (height - (head + bottom - top)) / 2 + head - top;
		for (AbstractWidget b : buttons) {
			b.setY(b.getY() + move);
		}
		for (AbstractWidget i : icons) {
			i.setY(i.getY() + move);
		}
		heading.setY(top + move - head);
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void obsidian$buttons(CallbackInfo ci) {
		if (ObsidianConfig.get().customPauseMenu && ((PauseScreen) (Object) this).showsPauseMenu()) {
			obsidian$arrange();
			addRenderableWidget(Spot.button(6, 6, 96, 18, Tr.s("Obsidian settings"), "sliders-horizontal", false, Ui.SMALL,
					() -> minecraft.gui.setScreen(new SettingsScreen(this))));
			addRenderableWidget(Spot.button(106, 6, 78, 18, Tr.s("Screenshots"), "image", false, Ui.SMALL,
					() -> minecraft.gui.setScreen(new GalleryScreen(this))));
		}
	}
}
