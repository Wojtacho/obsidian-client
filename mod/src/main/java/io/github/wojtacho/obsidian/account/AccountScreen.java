package io.github.wojtacho.obsidian.account;

import io.github.wojtacho.obsidian.ui.Tr;
import io.github.wojtacho.obsidian.ui.Heads;
import io.github.wojtacho.obsidian.ui.ObsidianButton;
import io.github.wojtacho.obsidian.ui.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.concurrent.CompletionException;

/**
 * The account switcher: every saved account with its head, one click to play as it (instantly, no
 * restart), add an offline name or sign in with Microsoft. Accounts are stored by the Obsidian Client app.
 */
public class AccountScreen extends Screen {
	private static final int ROW_H = 30;
	private static final int ROW_GAP = 4;

	private final Screen parent;
	private AppBridge.AccountList accounts;
	private String status = "";
	private int statusColor = Theme.MUTED;
	private boolean busy;
	private EditBox nameBox;
	private String typedName = "";
	private int scroll;
	private int visibleRows = 1;

	public AccountScreen(Screen parent) {
		super(Component.literal(Tr.s("Accounts")));
		this.parent = parent;
	}

	// Layout: a centred panel, the list, then "add" controls, then Done.
	private int panelW() {
		return Math.min(320, width - 24);
	}

	private int panelX() {
		return (width - panelW()) / 2;
	}

	private int listTop() {
		return 58;
	}

	private int controlsTop() {
		return height - 96;
	}

	@Override
	protected void init() {
		int px = panelX() + 12, pw = panelW() - 24;
		visibleRows = Math.max(1, (controlsTop() - 10 - listTop()) / (ROW_H + ROW_GAP));

		if (accounts != null) {
			List<AppBridge.AccountInfo> list = accounts.accounts();
			scroll = Math.max(0, Math.min(scroll, list.size() - visibleRows));
			String current = currentUuid();
			for (int i = 0; i < Math.min(visibleRows, list.size() - scroll); i++) {
				AppBridge.AccountInfo a = list.get(scroll + i);
				int y = listTop() + i * (ROW_H + ROW_GAP);
				boolean active = a.uuid().equals(current);
				Row row = addRenderableWidget(new Row(px, y, pw - (active ? 0 : 26), a, active));
				row.active = !busy && !active;
				if (!active) {
					ObsidianButton remove = addRenderableWidget(new ObsidianButton(px + pw - 22, y + (ROW_H - 20) / 2, 22, 20,
							Component.literal("✕"), ObsidianButton.Style.DANGER, () -> confirmRemove(a)));
					remove.setTooltip(Tooltip.create(Component.literal(Tr.s("Remove %s", a.username()))));
					remove.active = !busy;
				}
			}
		}

		int y = controlsTop();
		nameBox = new EditBox(font, px, y, pw - 74, 20, Component.literal(Tr.s("Offline username")));
		nameBox.setMaxLength(16);
		nameBox.setHint(Component.literal(Tr.s("Offline username")));
		nameBox.setValue(typedName);
		nameBox.setResponder(s -> typedName = s);
		addRenderableWidget(nameBox);
		addRenderableWidget(new ObsidianButton(px + pw - 70, y, 70, 20, Component.literal(Tr.s("Add")),
				ObsidianButton.Style.NORMAL, this::addOffline)).active = !busy;

		y += 24;
		addRenderableWidget(new ObsidianButton(px, y, pw - 74, 20, Component.literal(Tr.s("Sign in with Microsoft")),
				ObsidianButton.Style.PRIMARY, this::signInWithMicrosoft)).active = !busy;
		ObsidianButton appId = addRenderableWidget(new ObsidianButton(px + pw - 70, y, 70, 20, Component.literal(Tr.s("App ID…")),
				ObsidianButton.Style.NORMAL, () -> minecraft.gui.setScreen(new MicrosoftSetupScreen(this, false))));
		appId.setTooltip(Tooltip.create(Component.literal(Tr.s("The Azure app ID used for Microsoft sign-in"))));

		addRenderableWidget(new ObsidianButton(width / 2 - 60, height - 32, 120, 20, Component.literal(Tr.s("Done")),
				ObsidianButton.Style.NORMAL, this::onClose));

		if (accounts == null) {
			reload();
		}
	}

	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		if (accounts != null && accounts.accounts().size() > visibleRows && dy != 0) {
			scroll += dy > 0 ? -1 : 1;
			rebuildWidgets();
			return true;
		}
		return super.mouseScrolled(x, y, dx, dy);
	}

	private void reload() {
		AppBridge.list().whenComplete((list, err) -> minecraft.execute(() -> {
			accounts = list;
			if (err != null) {
				setStatus(Tr.s("Could not load accounts: %s", message(err)), Theme.ERROR);
			}
			rebuildWidgets();
		}));
	}

	private static String currentUuid() {
		return Minecraft.getInstance().getUser().getProfileId().toString().replace("-", "");
	}

	/** Plays as the account right away. Used by the list and after adding or signing in. */
	public void switchTo(String uuid, String username) {
		if (!SessionSwitcher.canSwitch(minecraft)) {
			setStatus(Tr.s("Leave the world to switch accounts."), Theme.ERROR);
			return;
		}
		busy = true;
		setStatus(Tr.s("Switching to %s…", username), Theme.MUTED);
		rebuildWidgets();
		AppBridge.session(uuid)
				.thenCompose(s -> SessionSwitcher.switchTo(minecraft, s))
				.whenComplete((ok, err) -> minecraft.execute(() -> {
					busy = false;
					if (err != null) {
						setStatus(message(err), Theme.ERROR);
					} else {
						Heads.forget(minecraft.getUser().getProfileId());
						setStatus(Tr.s("Now playing as %s", minecraft.getUser().getName()), Theme.SUCCESS);
					}
					accounts = null;
					reload();
				}));
	}

	private void confirmRemove(AppBridge.AccountInfo a) {
		minecraft.gui.setScreen(new ConfirmScreen(yes -> {
			minecraft.gui.setScreen(this);
			if (yes) {
				AppBridge.command("remove", a.uuid()).thenAccept(err -> minecraft.execute(() -> {
					setStatus(err != null ? err : Tr.s("Removed %s", a.username()), err != null ? Theme.ERROR : Theme.MUTED);
					accounts = null;
					reload();
				}));
			}
		}, Component.literal(Tr.s("Remove %s?", a.username())),
				Component.literal(a.microsoft() ? Tr.s("You can sign in with Microsoft again later.") : Tr.s("You can add the name again later."))));
	}

	private void addOffline() {
		String name = typedName.trim();
		AppBridge.command("add-offline", name).thenAccept(err -> minecraft.execute(() -> {
			if (err != null) {
				setStatus(err, Theme.ERROR);
				return;
			}
			typedName = "";
			switchTo(offlineUuid(name), name);
		}));
	}

	/** The same name-based UUID the app gives offline accounts (and Minecraft gives offline players). */
	static String offlineUuid(String name) {
		return java.util.UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8))
				.toString().replace("-", "");
	}

	/** Without an app ID, ask for it first, then continue to the sign-in. */
	private void signInWithMicrosoft() {
		AppBridge.clientId().thenAccept(id -> minecraft.execute(() -> minecraft.gui.setScreen(
				id.isEmpty() ? new MicrosoftSetupScreen(this, true) : new MicrosoftLoginScreen(this))));
	}

	private void setStatus(String text, int color) {
		status = text;
		statusColor = color;
	}

	static String message(Throwable t) {
		Throwable c = t instanceof CompletionException && t.getCause() != null ? t.getCause() : t;
		return c.getMessage() != null ? c.getMessage() : c.toString();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		int x = panelX();
		Theme.card(g, x, 6, panelW(), height - 12, Theme.PANEL, 0x339068FF);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int px = panelX() + 12;
		var pose = g.pose();
		pose.pushMatrix();
		pose.translate(px, 20);
		pose.scale(1.5f, 1.5f);
		g.text(font, title, 0, 0, Theme.TEXT, true);
		pose.popMatrix();
		g.text(font, Tr.s("Click an account to play as it. No restart needed."), px, 38, Theme.MUTED, false);

		if (accounts == null) {
			g.text(font, Tr.s("Loading…"), px, listTop() + 4, Theme.DIM, false);
		} else {
			int n = accounts.accounts().size();
			if (n == 0) {
				g.text(font, Tr.s("No accounts yet: add one below."), px, listTop() + 4, Theme.DIM, false);
			}
			if (n > visibleRows) {
				String more = (scroll + 1) + "–" + Math.min(n, scroll + visibleRows) + Tr.s(" of ") + n + Tr.s(" (scroll)");
				g.text(font, more, panelX() + panelW() - 12 - font.width(more), 38, Theme.DIM, false);
			}
		}
		g.text(font, Tr.s("Add an account"), px, controlsTop() - 11, Theme.DIM, false);
		if (!status.isEmpty()) {
			g.centeredText(font, Component.literal(status), width / 2, height - 43, statusColor);
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	/** One saved account. */
	private class Row extends Button {
		private final AppBridge.AccountInfo account;
		private final boolean current;

		Row(int x, int y, int w, AppBridge.AccountInfo account, boolean current) {
			super(x, y, w, ROW_H, Component.literal(account.username()), b -> {}, DEFAULT_NARRATION);
			this.account = account;
			this.current = current;
			if (!current) {
				setTooltip(Tooltip.create(Component.literal(Tr.s("Play as %s", account.username()))));
			}
		}

		@Override
		public void onPress(InputWithModifiers input) {
			switchTo(account.uuid(), account.username());
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			Font font = Minecraft.getInstance().font;
			boolean hot = active && isHoveredOrFocused();
			int x = getX(), y = getY(), w = getWidth(), h = getHeight();
			int border = current ? Theme.ACCENT : hot ? 0x809068FF : Theme.BORDER;
			Theme.card(g, x, y, w, h, current ? 0xCC1E1830 : hot ? Theme.CARD_HOVER : Theme.CARD, border);
			Heads.draw(g, SessionSwitcher.parseUuid(account.uuid()), account.username(), account.microsoft(), x + 7, y + 7, 16);
			g.text(font, account.username(), x + 30, y + 6, Theme.TEXT, false);
			g.text(font, account.microsoft() ? "Microsoft" : Tr.s("Offline"), x + 30, y + 17, Theme.MUTED, false);
			String right = current ? Tr.s("Active") : hot ? Tr.s("Play »") : "";
			if (!right.isEmpty()) {
				g.text(font, right, x + w - 9 - font.width(right), y + (h - 8) / 2, current ? Theme.ACCENT_TEXT : Theme.MUTED, false);
			}
		}
	}
}
