package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.account.AccountScreen;
import io.github.wojtacho.obsidian.account.AppBridge;
import io.github.wojtacho.obsidian.menu.MainMenu;
import io.github.wojtacho.obsidian.ui.ObsidianButton;
import io.github.wojtacho.obsidian.ui.Tr;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.LogoRenderer;
import net.minecraft.client.gui.components.SplashRenderer;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/** Shows {@link MainMenu} in Minecraft's title screen. Off with "customMainMenu": false in config/obsidiancore.json. */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {
	@Unique private MainMenu obsidian$menu;

	protected TitleScreenMixin(Component title) {
		super(title);
	}

	@Unique
	private static boolean obsidian$custom() {
		return ObsidianConfig.get().customMainMenu;
	}

	@Inject(method = "added", at = @At("HEAD"))
	private void obsidian$opened(CallbackInfo ci) {
		MainMenu.opened();
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void obsidian$layout(CallbackInfo ci) {
		if (!obsidian$custom()) {
			if (AppBridge.available()) { // just the account button, top left
				String name = minecraft.getUser().getName();
				addRenderableWidget(new ObsidianButton(6, 6, Math.max(90, font.width(Tr.s("Account: %s", name)) + 20), 20,
						Component.literal(Tr.s("Account: %s", name)), ObsidianButton.Style.NORMAL,
						() -> minecraft.gui.setScreen(new AccountScreen(this))));
			}
			return;
		}
		List<AbstractButton> vanilla = new ArrayList<>();
		for (GuiEventListener l : List.copyOf(children())) {
			if (l instanceof AbstractButton b) {
				b.visible = false;
				vanilla.add(b);
			}
		}
		obsidian$menu = new MainMenu(this, vanilla, this::addRenderableWidget);
	}

	/** Panels go over the background and under the buttons. */
	@Inject(method = "extractRenderState", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/screens/Screen;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V"))
	private void obsidian$draw(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (obsidian$custom() && obsidian$menu != null) {
			// Buttons that mods show or enable later stay hidden too; the menu presses them.
			obsidian$menu.draw(g, mouseX, mouseY);
		}
	}

	@Redirect(method = "extractRenderState", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/components/LogoRenderer;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IF)V"))
	private void obsidian$logo(LogoRenderer logo, GuiGraphicsExtractor g, int width, float alpha) {
		if (!obsidian$custom()) {
			logo.extractRenderState(g, width, alpha);
		}
	}

	@Redirect(method = "extractRenderState", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/components/SplashRenderer;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;ILnet/minecraft/client/gui/Font;F)V"))
	private void obsidian$splash(SplashRenderer splash, GuiGraphicsExtractor g, int width, Font font, float alpha) {
		if (!obsidian$custom()) {
			splash.extractRenderState(g, width, font, alpha);
		}
	}

	/** Minecraft's version line (bottom left): the menu's footer shows it instead. */
	@Redirect(method = "extractRenderState", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V"))
	private void obsidian$version(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color) {
		if (!obsidian$custom()) {
			g.text(font, text, x, y, color);
		}
	}

	/** Realms' notification badges are placed for Minecraft's layout; the Realms screen still shows them. */
	@Inject(method = "realmsNotificationsEnabled", at = @At("HEAD"), cancellable = true)
	private void obsidian$noRealmsBadges(CallbackInfoReturnable<Boolean> cir) {
		if (obsidian$custom()) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "mouseClicked", at = @At("RETURN"), cancellable = true)
	private void obsidian$clicked(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValue() && obsidian$menu != null && event.button() == 1 && obsidian$menu.press(event.x(), event.y())) {
			clearFocus();
			cir.setReturnValue(true);
		}
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		return obsidian$menu != null && obsidian$menu.drag(event.x(), event.y(), dx, dy) || super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		return obsidian$menu != null && obsidian$menu.release(event.x(), event.y()) || super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		return obsidian$menu != null && dy != 0 && obsidian$menu.scrolled(x, y, dy) || super.mouseScrolled(x, y, dx, dy);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (obsidian$menu != null && event.isConfirmation() && obsidian$menu.enter()) {
			return true;
		}
		return super.keyPressed(event);
	}
}
