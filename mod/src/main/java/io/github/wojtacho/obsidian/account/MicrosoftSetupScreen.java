package io.github.wojtacho.obsidian.account;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.net.URI;

/**
 * Microsoft login needs an Azure app ("Application (client) ID") that Microsoft has approved for the
 * Minecraft API. This screen stores it (in Obsidian Client's settings, via the app).
 */
public class MicrosoftSetupScreen extends Screen {
	private static final String[] HELP = {
			"Microsoft sign-in needs your own Azure app, approved by Microsoft",
			"for Minecraft. Paste its Application (client) ID below.",
			"Until it is approved, signing in fails with error 403.",
	};

	private final Screen parent;
	private final boolean continueToLogin;
	private EditBox idBox;
	private String value = "";
	private String status = "";

	public MicrosoftSetupScreen(Screen parent, boolean continueToLogin) {
		super(Component.literal("Microsoft app ID"));
		this.parent = parent;
		this.continueToLogin = continueToLogin;
	}

	@Override
	protected void init() {
		int cx = width / 2;
		int y = Math.max(70, height / 2 - 10);
		idBox = new EditBox(font, cx - 150, y, 300, 20, Component.literal("Application (client) ID"));
		idBox.setMaxLength(36);
		idBox.setHint(Component.literal("12345678-abcd-1234-abcd-1234567890ab"));
		idBox.setValue(value);
		idBox.setResponder(s -> value = s);
		addRenderableWidget(idBox);
		if (value.isEmpty()) {
			AppBridge.clientId().thenAccept(id -> minecraft.execute(() -> {
				if (value.isEmpty()) {
					value = id;
					idBox.setValue(id);
				}
			}));
		}
		addRenderableWidget(Button.builder(Component.literal("Save"), b -> save()).bounds(cx - 150, y + 26, 98, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Azure portal"), b -> ConfirmLinkScreen.confirmLinkNow(this,
				URI.create("https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade")))
				.bounds(cx - 49, y + 26, 98, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Approval form"), b -> ConfirmLinkScreen.confirmLinkNow(this,
				URI.create("https://aka.ms/mce-reviewappid"))).bounds(cx + 52, y + 26, 98, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> onClose())
				.bounds(cx - 100, height - 26, 200, 20).build());
		setInitialFocus(idBox);
	}

	private void save() {
		String id = value.trim();
		AppBridge.command("set-client-id", id).thenAccept(err -> minecraft.execute(() -> {
			if (err != null) {
				status = err;
			} else if (!id.isEmpty() && continueToLogin) {
				minecraft.gui.setScreen(new MicrosoftLoginScreen(parent));
			} else {
				minecraft.gui.setScreen(parent);
			}
		}));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int cx = width / 2;
		g.centeredText(font, title, cx, 16, 0xFFFFFFFF);
		int y = Math.max(70, height / 2 - 10) - 12 - HELP.length * 11;
		for (String line : HELP) {
			g.centeredText(font, Component.literal(line), cx, y, 0xFFC8C0DC);
			y += 11;
		}
		if (!status.isEmpty()) {
			g.centeredText(font, Component.literal(status), cx, Math.max(70, height / 2 - 10) + 54, 0xFFFF8080);
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
