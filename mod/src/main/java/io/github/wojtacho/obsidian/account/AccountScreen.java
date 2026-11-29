package io.github.wojtacho.obsidian.account;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Choose who to play as: saved accounts, a new offline name, or a Microsoft account. */
public class AccountScreen extends Screen {
	private static final int ROW = 24;

	private final Screen parent;
	private AppBridge.AccountList accounts;
	private String status = "Loading accounts…";
	private EditBox nameBox;
	private String typedName = "";
	private int maxRows = 1;
	private int shownRows = 0;

	public AccountScreen(Screen parent) {
		super(Component.literal("Account"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int cx = width / 2;
		int top = 48;
		// Rows that fit above the name box, the Microsoft button and Done.
		maxRows = Math.max(1, (height - top - 96) / ROW);
		shownRows = 0;

		if (accounts != null) {
			List<AppBridge.AccountInfo> list = accounts.accounts();
			shownRows = Math.min(list.size(), maxRows);
			for (int i = 0; i < shownRows; i++) {
				AppBridge.AccountInfo a = list.get(i);
				boolean current = a.uuid().equals(currentUuid());
				int y = top + i * ROW;
				String label = a.username() + (a.microsoft() ? "  (Microsoft)" : "  (Offline)");
				Button use = addRenderableWidget(Button.builder(Component.literal(current ? "✔ " + label : label),
						b -> choose(a)).bounds(cx - 150, y, 220, 20).build());
				use.active = !current;
				if (!current) {
					use.setTooltip(Tooltip.create(Component.literal("Play as " + a.username())));
				}
				Button remove = addRenderableWidget(Button.builder(Component.literal("Remove"), b -> remove(a))
						.bounds(cx + 76, y, 74, 20).build());
				remove.active = !current;
			}
		}

		int y = top + shownRows * ROW + (accounts != null && accounts.accounts().size() > maxRows ? 14 : 6);
		nameBox = new EditBox(font, cx - 150, y, 220, 20, Component.literal("Username"));
		nameBox.setMaxLength(16);
		nameBox.setHint(Component.literal("New offline username"));
		nameBox.setValue(typedName);
		nameBox.setResponder(s -> typedName = s);
		addRenderableWidget(nameBox);
		addRenderableWidget(Button.builder(Component.literal("Add"), b -> addOffline())
				.bounds(cx + 76, y, 74, 20).build());

		y += ROW + 4;
		addRenderableWidget(Button.builder(Component.literal("Sign in with Microsoft"),
				b -> minecraft.gui.setScreen(new MicrosoftLoginScreen(this))).bounds(cx - 150, y, 300, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
				.bounds(cx - 100, height - 26, 200, 20).build());

		if (accounts == null) {
			reload();
		}
	}

	private void reload() {
		AppBridge.list().whenComplete((list, err) -> minecraft.execute(() -> {
			accounts = list;
			status = err != null ? "Could not load accounts: " + err.getMessage() : "";
			rebuildWidgets();
		}));
	}

	private static String currentUuid() {
		return net.minecraft.client.Minecraft.getInstance().getUser().getProfileId().toString().replace("-", "");
	}

	private void choose(AppBridge.AccountInfo a) {
		AppBridge.command("select", a.uuid()).thenAccept(err -> minecraft.execute(() -> {
			if (err != null) {
				status = err;
			} else {
				confirmRestart(this, minecraft, a.username());
			}
		}));
	}

	private void remove(AppBridge.AccountInfo a) {
		AppBridge.command("remove", a.uuid()).thenAccept(err -> minecraft.execute(() -> {
			status = err != null ? err : "Removed " + a.username();
			accounts = null;
			reload();
		}));
	}

	private void addOffline() {
		String name = typedName.trim();
		AppBridge.command("add-offline", name).thenAccept(err -> minecraft.execute(() -> {
			if (err != null) {
				status = err;
			} else {
				typedName = "";
				confirmRestart(this, minecraft, name);
			}
		}));
	}

	/** The account a running game uses can't be swapped safely, so the game restarts as the new one. */
	static void confirmRestart(Screen back, net.minecraft.client.Minecraft mc, String username) {
		mc.gui.setScreen(new ConfirmScreen(yes -> {
			if (yes) {
				AppBridge.requestRestart();
				mc.stop();
			} else {
				mc.gui.setScreen(back instanceof AccountScreen s ? new AccountScreen(s.parent) : back);
			}
		}, Component.literal("Play as " + username + "?"),
				Component.literal("Minecraft restarts to switch accounts. This takes a few seconds.")));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		g.centeredText(font, title, width / 2, 14, 0xFFFFFFFF);
		g.centeredText(font, Component.literal("Playing as " + minecraft.getUser().getName()), width / 2, 30, 0xFFA8A0BC);
		if (accounts != null && accounts.accounts().size() > maxRows) {
			g.centeredText(font, Component.literal("+" + (accounts.accounts().size() - maxRows) + " more (remove some to see them)"),
					width / 2, 48 + maxRows * ROW + 1, 0xFF8A829E);
		}
		if (!status.isEmpty()) {
			g.centeredText(font, Component.literal(status), width / 2, height - 38, 0xFFFF8080);
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
