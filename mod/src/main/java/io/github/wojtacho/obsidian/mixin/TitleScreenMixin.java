package io.github.wojtacho.obsidian.mixin;

import io.github.wojtacho.obsidian.account.AccountScreen;
import io.github.wojtacho.obsidian.account.AppBridge;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adds the account button (top left of the main menu): this is where you pick who you play as. */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {
	protected TitleScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void obsidian$accountButton(CallbackInfo ci) {
		if (!AppBridge.available()) {
			return;
		}
		String name = minecraft.getUser().getName();
		Button b = Button.builder(Component.literal("Account: " + name), btn -> minecraft.gui.setScreen(new AccountScreen(this)))
				.bounds(6, 6, Math.max(90, font.width("Account: " + name) + 20), 20).build();
		b.setTooltip(Tooltip.create(Component.literal("Change username or account")));
		addRenderableWidget(b);
	}
}
