package io.github.wojtacho.obsidian.account;

import io.github.wojtacho.obsidian.ui.Tr;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.net.URI;

/** Microsoft sign-in with a device code: open the page, type the code, done. */
public class MicrosoftLoginScreen extends Screen {
	private final Screen parent;
	private Process process;
	private String code;
	private String url;
	private String status = Tr.s("Asking Microsoft for a sign-in code…");
	private Button openButton;
	private Button copyButton;

	public MicrosoftLoginScreen(Screen parent) {
		super(Component.literal(Tr.s("Sign in with Microsoft")));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int cx = width / 2;
		openButton = addRenderableWidget(Button.builder(Component.literal(Tr.s("Open sign-in page")),
				b -> ConfirmLinkScreen.confirmLinkNow(this, URI.create(url))).bounds(cx - 150, height / 2 + 20, 146, 20).build());
		copyButton = addRenderableWidget(Button.builder(Component.literal(Tr.s("Copy code")),
				b -> minecraft.keyboardHandler.setClipboard(code)).bounds(cx + 4, height / 2 + 20, 146, 20).build());
		addRenderableWidget(Button.builder(Component.literal(Tr.s("Change app ID")),
				b -> minecraft.gui.setScreen(new MicrosoftSetupScreen(parent, true))).bounds(cx - 150, height - 30, 146, 20).build());
		addRenderableWidget(Button.builder(Component.literal(Tr.s("Cancel")), b -> onClose())
				.bounds(cx + 4, height - 30, 146, 20).build());
		updateButtons();

		if (process == null) {
			try {
				process = AppBridge.microsoftLogin(e -> minecraft.execute(() -> handle(e)));
			} catch (Exception e) {
				status = Tr.s("Could not start the sign-in: %s", e.getMessage());
			}
		}
	}

	private void handle(JsonObject e) {
		String event = e.has("event") ? e.get("event").getAsString() : "";
		switch (event) {
			case "code" -> {
				code = e.get("code").getAsString();
				url = e.get("url").getAsString();
				status = Tr.s("Open the page, enter the code and sign in. This screen continues by itself.");
			}
			case "done" -> {
				AppBridge.AccountInfo a = AppBridge.info(e.getAsJsonObject("account"));
				process = null;
				minecraft.gui.setScreen(parent);
				if (parent instanceof AccountScreen accounts) {
					accounts.switchTo(a.uuid(), a.username()); // play as it right away
				}
				return;
			}
			default -> status = e.has("message") ? e.get("message").getAsString()
					: e.has("error") ? e.get("error").getAsString() : Tr.s("Sign-in failed.");
		}
		updateButtons();
	}

	private void updateButtons() {
		if (openButton != null) {
			openButton.active = url != null;
			copyButton.active = code != null;
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int cx = width / 2;
		g.centeredText(font, title, cx, 20, 0xFFFFFFFF);
		if (code != null) {
			g.centeredText(font, Component.literal(url), cx, height / 2 - 36, 0xFFA8A0BC);
			var pose = g.pose();
			pose.pushMatrix();
			pose.translate(cx, height / 2f - 18);
			pose.scale(2f, 2f);
			g.centeredText(font, Component.literal(code), 0, 0, 0xFFFFFFFF);
			pose.popMatrix();
		}
		g.centeredText(font, Component.literal(status), cx, height / 2 + 50, 0xFFD0C8E4);
	}

	@Override
	public void onClose() {
		if (process != null) {
			process.destroy();
		}
		minecraft.gui.setScreen(parent);
	}
}
