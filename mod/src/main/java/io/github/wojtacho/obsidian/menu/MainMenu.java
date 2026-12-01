package io.github.wojtacho.obsidian.menu;

import io.github.wojtacho.obsidian.ui.Tr;
import io.github.wojtacho.obsidian.ObsidianConfig;
import io.github.wojtacho.obsidian.account.AccountProblem;
import io.github.wojtacho.obsidian.account.AccountScreen;
import io.github.wojtacho.obsidian.account.AppBridge;
import io.github.wojtacho.obsidian.account.MicrosoftLoginScreen;
import io.github.wojtacho.obsidian.account.SessionSwitcher;
import io.github.wojtacho.obsidian.gallery.GalleryScreen;
import io.github.wojtacho.obsidian.settings.SettingsScreen;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import io.github.wojtacho.obsidian.scene.MenuScene;
import io.github.wojtacho.obsidian.ui.Heads;
import io.github.wojtacho.obsidian.ui.Spot;
import io.github.wojtacho.obsidian.ui.Theme;
import io.github.wojtacho.obsidian.ui.Ui;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.storage.LevelSummary;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Obsidian Client's main menu: a top bar with Play, Mods, Textures and Stats, over the 3D village (MenuScene). Minecraft's
 * own title-screen buttons (and the ones other mods add) exist but are hidden; this menu presses them, and
 * those without a place of their own are listed under Tr.s("More").
 */
public final class MainMenu {
	public enum Tab { PLAY, MODS, TEXTURES, STATS }

	public static final int BAR = 30, FOOT = 14, M = 14;

	private static Tab tab = Tab.PLAY;
	private static boolean multiplayer;
	private static boolean moreOpen;

	private final Screen screen;
	private final Minecraft mc = Minecraft.getInstance();
	private final List<AbstractButton> vanilla;
	private final Consumer<AbstractWidget> add;
	private final int w, h;
	private final List<AbstractButton> moreItems = new ArrayList<>();

	private static List<LevelSummary> worlds; // newest first; null while loading
	private ServerList servers;
	private ModsTab mods;
	private TexturesTab textures;
	private StatsTab stats;

	public MainMenu(Screen screen, List<AbstractButton> vanilla, Consumer<AbstractWidget> add) {
		this.screen = screen;
		this.vanilla = vanilla;
		this.add = add;
		this.w = screen.width;
		this.h = screen.height;
		build();
	}

	public static void show(Tab t) {
		tab = t;
		moreOpen = false;
	}

	public static Tab tab() {
		return tab;
	}

	private void rebuild() {
		screen.resize(w, h);
	}

	private AbstractButton vanilla(String key) {
		for (AbstractButton b : vanilla) {
			if (b.getMessage().getContents() instanceof TranslatableContents t && t.getKey().equals(key)) {
				return b;
			}
		}
		return null;
	}

	private void press(AbstractButton b) {
		if (b != null && b.active) {
			b.onPress(new net.minecraft.client.input.KeyEvent(0, 0, 0));
		}
	}

	private boolean multiplayerAllowed() {
		AbstractButton b = vanilla("menu.multiplayer");
		return b != null && b.active;
	}

	// ------------------------------------------------------------------ widgets

	private void build() {
		topBar();
		for (AbstractButton b : vanilla) { // the copyright notice, opening the credits as usual
			if (b instanceof net.minecraft.client.gui.components.PlainTextButton) {
				String c = b.getMessage().getString();
				int cw = Ui.width(c, Ui.SMALL, false);
				add.accept(new Spot(w - M - cw, h - FOOT + 1, cw, FOOT - 2, c, () -> press(b), (g, s, hot) ->
						Ui.text(g, c, s.getX(), h - FOOT / 2, Ui.SMALL, false, hot ? Theme.TEXT : Theme.MUTED)));
			}
		}
		switch (tab) {
			case PLAY -> play();
			case MODS -> {
				mods = new ModsTab(mc, M, BAR + 8, w - 2 * M, h - BAR - FOOT - 16, add, this::rebuild);
				mods.build();
			}
			case TEXTURES -> {
				textures = new TexturesTab(mc, screen, M, BAR + 8, w - 2 * M, h - BAR - FOOT - 16, add, this::rebuild);
				textures.build();
			}
			case STATS -> {
				stats = new StatsTab(mc, screen, M, BAR + 8, w - 2 * M, h - BAR - FOOT - 16, add, this::rebuild);
				stats.build();
			}
		}
		if (moreOpen) {
			int y = BAR + 2;
			for (AbstractButton b : moreItems) {
				int mw = 110;
				Spot s = new Spot(w - M - mw, y + 4, mw - 8, 16, b.getMessage().getString(), () -> {
					moreOpen = false;
					press(b);
				}, (g, sp, hot) -> {
					if (hot) {
						Ui.round(g, sp.getX(), sp.getY(), sp.getWidth(), sp.getHeight(), 4, 0x26FFFFFF);
					}
					Ui.text(g, Ui.fit(sp.getMessage().getString(), sp.getWidth() - 12, Ui.SMALL, false), sp.getX() + 6, sp.getY() + 8,
							Ui.SMALL, false, sp.active ? Theme.TEXT : Theme.DIM);
				});
				s.setX(w - M - mw + 4);
				s.active = b.active;
				add.accept(s);
				y += 17;
			}
		}
	}

	private void topBar() {
		// Tabs, centred.
		String[] names = {Tr.s("Play"), Tr.s("Mods"), Tr.s("Textures"), Tr.s("Stats")};
		int gap = w < 500 ? 12 : 20;
		int total = gap * (names.length - 1);
		for (String n : names) {
			total += Ui.width(n, Ui.NORMAL, false);
		}
		int x = (w - total) / 2;
		for (Tab t : Tab.values()) {
			String n = names[t.ordinal()];
			int tw = Ui.width(n, Ui.NORMAL, false);
			add.accept(new Spot(x - 4, 4, tw + 8, BAR - 8, n, () -> {
				show(t);
				rebuild();
			}, (g, s, hot) -> {
				boolean on = tab == t;
				Ui.text(g, n, s.getX() + 4, BAR / 2, Ui.NORMAL, false, on ? 0xFFFFFFFF : hot ? 0xFFD8D2E8 : 0xFF8D86A0);
				if (on) {
					Ui.round(g, s.getX() + 4, BAR - 7, tw, 2, 1, Theme.ACCENT);
				}
			}));
			x += tw + gap;
		}

		// Right side, from the edge inwards.
		int rx = w - M - 14;
		add.accept(Spot.icon(rx, 8, 14, "x", Tr.s("Quit game"), mc::stop));
		rx -= 17;
		add.accept(Spot.icon(rx, 8, 14, "maximize", Tr.s("Fullscreen"), () -> mc.options.fullscreen().set(!mc.options.fullscreen().get())));
		User user = mc.getUser();
		boolean wide = w >= 520;
		String name = wide ? Ui.fit(user.getName(), 90, Ui.SMALL, false) : "";
		int nw = wide ? Ui.width(name, Ui.SMALL, false) + 5 : 0;
		rx -= nw + 18 + 5;
		add.accept(new Spot(rx, 7, nw + 18, 16, Tr.s("Account %s", user.getName()), this::accounts, (g, s, hot) -> {
			if (wide) {
				Ui.text(g, name, s.getX(), BAR / 2, Ui.SMALL, false, hot ? 0xFFFFFFFF : Theme.TEXT);
			}
			Heads.draw(g, user.getProfileId(), user.getName(), online(), s.getX() + nw, 7, 16);
			if (hot) {
				g.outline(s.getX() + nw - 1, 6, 18, 18, Theme.ACCENT);
			}
		}).tip(Tr.s("Switch account")));
		rx -= 8;

		List<AbstractButton> rest = new ArrayList<>(vanilla);
		for (String used : new String[] {"menu.singleplayer", "menu.multiplayer", "menu.options"}) {
			rest.remove(vanilla(used));
		}
		moreItems.addAll(rest.stream().filter(b -> !(b instanceof net.minecraft.client.gui.components.PlainTextButton) && !b.getMessage().getString().isBlank() && !b.getMessage().getString().equals("TW")).toList());
		rx -= 14;
		add.accept(Spot.icon(rx, 8, 14, "ellipsis-vertical", Tr.s("More"), () -> {
			moreOpen = !moreOpen;
			rebuild();
		}));
		rx -= 17;
		add.accept(Spot.icon(rx, 8, 14, "settings", Tr.s("Options"), () -> mc.gui.setScreen(new OptionsScreen(screen, mc.options))));
		rx -= 17;
		add.accept(Spot.icon(rx, 8, 14, "sliders-horizontal", Tr.s("Obsidian settings"), () -> mc.gui.setScreen(new SettingsScreen(screen))));
		if (w >= 640) {
			for (String[] e : new String[][] {{"languages", "options.language"}, {"accessibility", "options.accessibility"}}) {
				AbstractButton b = vanilla(e[1]);
				if (b != null) {
					rx -= 17;
					add.accept(Spot.icon(rx, 8, 14, e[0], b.getMessage().getString(), () -> press(b)));
				}
			}
		}
	}

	private static boolean online() {
		return Minecraft.getInstance().getUser().getAccessToken().startsWith("eyJ");
	}

	private void accounts() {
		if (AppBridge.available()) {
			mc.gui.setScreen(new AccountScreen(screen));
		}
	}

	// Play tab geometry
	private int cardW() {
		return Math.min(208, Math.max(170, w / 4));
	}

	private int cardH() {
		return Math.min(190, h - BAR - FOOT - 24);
	}

	private void play() {
		if (worlds == null) {
			loadWorlds();
		}
		servers = new ServerList(mc);
		servers.load();

		int cw = cardW(), ch = cardH(), cx = w - M - cw, cy = h - FOOT - 4 - ch;
		// Singleplayer | Multiplayer
		int half = (cw - 14) / 2;
		for (int i = 0; i < 2; i++) {
			boolean multi = i == 1;
			add.accept(new Spot(cx + 7 + i * half, cy + 7, half, 16, multi ? Tr.s("Multiplayer") : Tr.s("Singleplayer"), () -> {
				multiplayer = multi;
				rebuild();
			}, (g, s, hot) -> {
				boolean on = multiplayer == multi;
				if (on) {
					Ui.round(g, s.getX(), s.getY(), s.getWidth(), s.getHeight(), 4, 0xFF7548F5);
				}
				Ui.centered(g, s.getMessage().getString(), s.getX() + half / 2, s.getY() + 8, Ui.SMALL, false, on ? 0xFFFFFFFF : hot ? Theme.TEXT : 0xFF8D86A0);
			}));
		}
		int mid = cy + 23 + (ch - 23 - 64) / 2; // between the toggle and the big button
		int tx = cx + 7 + 48 + 8;
		add.accept(Spot.button(tx, mid + 10, Math.min(80, cw - 70), 15, multiplayer ? Tr.s("Add server") : Tr.s("New world"), "plus", false, Ui.SMALL,
				multiplayer ? this::addServer : this::createWorld).enabled(!multiplayer || multiplayerAllowed()));
		add.accept(Spot.button(cx + 7, cy + ch - 62, cw - 14, 32, bigLabel(), null, true, Ui.BIG, this::big)
				.enabled(multiplayer ? multiplayerAllowed() : worlds != null));
		add.accept(Spot.button(cx + cw - 7 - 74, cy + ch - 23, 74, 16, multiplayer ? Tr.s("All servers") : Tr.s("All worlds"), "arrow-right", false, Ui.SMALL,
				() -> {
					if (multiplayer) {
						press(vanilla("menu.multiplayer"));
					} else {
						mc.gui.setScreen(new SelectWorldScreen(screen));
					}
				}).enabled(!multiplayer || multiplayerAllowed()));

		add.accept(new Spot(M, h - FOOT - 4 - 28 - 26, 152, 22, Tr.s("FPS counter"), () -> {
			ObsidianConfig.get().fpsCounter ^= true;
			ObsidianConfig.get().save();
			rebuild();
		}, (g, s, hot) -> {
			if (hot) {
				Ui.round(g, s.getX(), s.getY(), 152, 22, 7, 0x14FFFFFF);
			}
		}).tip(ObsidianConfig.get().fpsCounter ? Tr.s("Real FPS of this menu. Click to switch the FPS counter in the game off.") : Tr.s("Real FPS of this menu. Click to switch the FPS counter in the game on.")));

		if (!AccountProblem.text().isEmpty()) { // the Microsoft session could not be refreshed
			add.accept(Spot.button(M + 6, problemY() + 27, 70, 14, AccountProblem.signIn() ? Tr.s("Sign in again") : Tr.s("Try again"), null, true, Ui.SMALL, this::solveProblem)
					.enabled(!solving && AppBridge.available()));
		}

		// Bottom left: account, screenshots and sound
		int ly = h - FOOT - 4 - 28;
		add.accept(new Spot(M, ly, 106, 28, Tr.s("Player %s", mc.getUser().getName()), this::accounts, (g, s, hot) -> {
			Ui.round(g, s.getX(), s.getY(), 106, 28, 7, Ui.PANEL, hot ? Theme.ACCENT : Ui.PANEL_BORDER);
			User u = mc.getUser();
			Heads.draw(g, u.getProfileId(), u.getName(), online(), s.getX() + 6, s.getY() + 6, 16);
			Ui.text(g, Ui.fit(u.getName(), 60, Ui.SMALL, false), s.getX() + 27, s.getY() + 10, Ui.SMALL, false, Theme.TEXT);
			Ui.text(g, Tr.s("You"), s.getX() + 27, s.getY() + 20, Ui.SMALL, false, Theme.MUTED);
			Ui.icon(g, "users", s.getX() + 90, s.getY() + 9, 10, hot ? 0xFFFFFFFF : Theme.MUTED);
		}).tip(Tr.s("Switch account")));
		add.accept(Spot.icon(M + 115, ly + 7, 14, "image", Tr.s("Screenshots"), () -> mc.gui.setScreen(new GalleryScreen(screen))));
		add.accept(Spot.icon(M + 134, ly + 7, 14, "volume-2", Tr.s("Music & sounds"), () -> mc.gui.setScreen(new SoundOptionsScreen(screen, mc.options))));
	}

	private static boolean solving;

	private int problemY() {
		return h - FOOT - 4 - 28 - 26 - 50;
	}

	private void solveProblem() {
		if (AccountProblem.signIn()) {
			mc.gui.setScreen(new MicrosoftLoginScreen(new AccountScreen(screen)));
			return;
		}
		solving = true;
		rebuild();
		AppBridge.session(mc.getUser().getProfileId().toString().replace("-", ""))
				.thenCompose(s -> SessionSwitcher.switchTo(mc, s))
				.whenComplete((ok, err) -> mc.execute(() -> {
					solving = false;
					if (err != null) {
						Throwable c = err.getCause() != null ? err.getCause() : err;
						AccountProblem.changed(c.getMessage() != null ? c.getMessage() : c.toString());
					}
					if (mc.gui.screen() == screen) {
						rebuild();
					}
				}));
	}

	private LevelSummary newest() {
		return worlds == null || worlds.isEmpty() ? null : worlds.getFirst();
	}

	private ServerData firstServer() {
		return servers != null && servers.size() > 0 ? servers.get(0) : null;
	}

	private String bigLabel() {
		if (multiplayer) {
			return firstServer() == null ? Tr.s("Choose a server") : Tr.s("Join server");
		}
		return worlds != null && worlds.isEmpty() ? Tr.s("Create a world") : Tr.s("Play");
	}

	private void big() {
		if (multiplayer) {
			ServerData s = firstServer();
			if (s == null || !mc.options.skipMultiplayerWarning) { // Minecraft's safety notice comes first
				press(vanilla("menu.multiplayer"));
			} else {
				net.minecraft.client.gui.screens.ConnectScreen.startConnecting(screen, mc,
						net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(s.ip), s, false, null);
			}
			return;
		}
		LevelSummary s = newest();
		if (s == null) {
			createWorld();
		} else {
			worlds = null;
			mc.createWorldOpenFlows().openWorld(s.getLevelId(), () -> mc.gui.setScreen(screen));
		}
	}

	private void createWorld() {
		worlds = null;
		CreateWorldScreen.openFresh(mc, () -> mc.gui.setScreen(screen));
	}

	private void addServer() {
		ServerData data = new ServerData("Minecraft Server", "", ServerData.Type.OTHER);
		mc.gui.setScreen(new net.minecraft.client.gui.screens.ManageServerScreen(screen, Component.translatable("manageServer.add.title"), ok -> {
			if (ok) {
				ServerList l = new ServerList(mc);
				l.load();
				l.add(data, false);
				l.save();
			}
			mc.gui.setScreen(screen);
		}, data));
	}

	/** The menu was opened again: worlds may have changed. */
	public static void opened() {
		worlds = null;
		moreOpen = false;
		MenuScene.opened();
	}

	private void loadWorlds() {
		try {
			mc.getLevelSource().loadLevelSummaries(mc.getLevelSource().findLevelCandidates()).whenComplete((l, e) -> mc.execute(() -> {
				worlds = l == null ? List.of() : l.stream().filter(s -> !s.isDisabled()).sorted().toList();
				if (mc.gui.screen() == screen && tab == Tab.PLAY) {
					rebuild();
				}
			}));
		} catch (Exception e) {
			worlds = List.of();
		}
	}

	// ------------------------------------------------------------------ drawing (under the widgets)

	public void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		MenuScene.covered(tab == Tab.PLAY ? Math.max(0, (cardW() + M) / (float) w - 0.1f) : 0);
		boolean free = tab == Tab.PLAY && overScene(mouseX, mouseY);
		if (MenuScene.mouse(mouseX, mouseY, w, h, free)) {
			g.requestCursor(CursorTypes.POINTING_HAND);
		}
		// Readability: darker at the top and bottom, everywhere on the other tabs.
		g.fillGradient(0, 0, w, BAR + 34, 0xD00A0810, 0x000A0810);
		g.fillGradient(0, h - 70, w, h, 0x000A0810, 0xC00A0810);
		if (tab != Tab.PLAY) {
			g.fill(0, 0, w, h, 0x8C0A0810);
		} else {
			youTag(g);
		}

		Ui.logo(g, M, 6, 18);
		Ui.text(g, w >= 480 ? "OBSIDIAN CLIENT" : "OBSIDIAN", M + 23, BAR / 2, Ui.NORMAL, true, 0xFFFFFFFF);

		switch (tab) {
			case PLAY -> drawPlay(g);
			case MODS -> mods.draw(g);
			case TEXTURES -> textures.draw(g);
			case STATS -> stats.draw(g);
		}

		// Footer
		int fy = h - FOOT / 2;
		Ui.text(g, "OBSIDIAN CLIENT", M, fy, Ui.SMALL, true, Theme.MUTED);
		int fx = M + Ui.width("OBSIDIAN CLIENT", Ui.SMALL, true) + 8;
		String ver = FabricLoader.getInstance().getModContainer("obsidiancore").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
		String info = "Fabric " + SharedConstants.getCurrentVersion().name() + "   Core " + ver.replaceFirst("\\+.*", "");
		Ui.text(g, info, fx, fy, Ui.SMALL, false, Theme.DIM);
		if (tab == Tab.PLAY && MenuScene.ready() && w >= 560) {
			Ui.centered(g, Tr.s("Drag to look around  ·  scroll to zoom  ·  click the ground, lamps, people or the crystal"), w / 2, fy, Ui.SMALL, false, Theme.DIM);
		}

		if (moreOpen) {
			Ui.round(g, w - M - 110, BAR + 2, 110, moreItems.size() * 17 + 7, 7, 0xF2100D18, Ui.PANEL_BORDER);
		}
	}

	private void youTag(GuiGraphicsExtractor g) {
		float[] p = MenuScene.tag();
		if (p == null) {
			return;
		}
		int x = Math.round(p[0] * w), y = Math.round(p[1] * h);
		String name = mc.getUser().getName();
		int nw = Ui.width(name, Ui.SMALL, true), yw = Ui.width(Tr.s("You"), Ui.SMALL, false);
		int tw = nw + yw + 5 + 12;
		Ui.round(g, x - tw / 2, y - 8, tw, 15, 4, 0xE0100D18, Theme.ACCENT);
		Ui.text(g, name, x - tw / 2 + 6, y, Ui.SMALL, true, 0xFFFFFFFF);
		Ui.text(g, Tr.s("You"), x - tw / 2 + 6 + nw + 5, y, Ui.SMALL, false, Theme.MUTED);
	}

	private void drawPlay(GuiGraphicsExtractor g) {
		int cw = cardW(), ch = cardH(), cx = w - M - cw, cy = h - FOOT - 4 - ch;
		Ui.round(g, cx, cy, cw, ch, 8, Ui.PANEL, Ui.PANEL_BORDER);
		Ui.round(g, cx + 7, cy + 7, cw - 14, 16, 4, 0x66000000);
		g.fill(cx + 1, cy + ch - 28, cx + cw - 1, cy + ch - 27, 0x1AFFFFFF);
		int mid = cy + 23 + (ch - 23 - 64) / 2;
		int top = mid - 24;
		Ui.round(g, cx + 7, top, 48, 48, 6, 0x59000000, 0x24FFFFFF);
		Ui.icon(g, multiplayer ? "globe" : "play", cx + 7 + 14, top + 14, 20, 0xFFD8D2E8);
		String title, sub;
		int count;
		if (multiplayer) {
			ServerData s = firstServer();
			title = s == null ? Tr.s("No servers yet") : s.name;
			sub = s == null ? Tr.s("Add one to start playing") : s.ip;
			count = servers == null ? 0 : servers.size();
		} else {
			LevelSummary s = newest();
			title = worlds == null ? Tr.s("Loading…") : s == null ? Tr.s("No worlds yet") : s.getLevelName();
			sub = s == null ? Tr.s("Create one to start playing") : Tr.s("Played %s", DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(s.getLastPlayed())));
			count = worlds == null ? 0 : worlds.size();
		}
		int tx = cx + 7 + 48 + 8, max = cw - 70;
		Ui.text(g, Ui.fit(title, max, Ui.NORMAL, true), tx, mid - 17, Ui.NORMAL, true, 0xFFFFFFFF);
		Ui.text(g, Ui.fit(sub, max, Ui.SMALL, false), tx, mid - 2, Ui.SMALL, false, Theme.MUTED);
		Ui.text(g, Tr.s("%s saved", count), cx + 8, cy + ch - 15, Ui.SMALL, false, Theme.MUTED);

		if (!AccountProblem.text().isEmpty()) {
			int py = problemY();
			Ui.round(g, M, py, 190, 46, 7, 0xF2231419, 0x80FF8A8A);
			Ui.text(g, Tr.s("Not signed in to Microsoft"), M + 7, py + 9, Ui.SMALL, true, Theme.ERROR);
			Ui.text(g, Ui.fit(AccountProblem.text(), 176, Ui.SMALL, false), M + 7, py + 20, Ui.SMALL, false, Theme.TEXT);
		}
		int ly = h - FOOT - 4 - 28;
		Ui.round(g, M + 111, ly, 41, 28, 7, Ui.PANEL, Ui.PANEL_BORDER);
		Ui.round(g, M, ly - 26, 152, 22, 7, Ui.PANEL, ObsidianConfig.get().fpsCounter ? 0x669068FF : Ui.PANEL_BORDER);
		Ui.icon(g, "loader", M + 7, ly - 20, 10, 0xFFD8D2E8);
		int fps = mc.getFps(); // what is really drawn
		Ui.text(g, fps + " FPS", M + 22, ly - 15, Ui.SMALL, true, Theme.TEXT);
		Ui.right(g, fps == 0 ? "" : String.format(Locale.ROOT, "%.1f ms", 1000f / fps), M + 145, ly - 15, Ui.SMALL, false, Theme.MUTED);
	}

	/** Nothing of the menu is at this place, so the mouse belongs to the scene. */
	private boolean overScene(double x, double y) {
		if (y < BAR || y > h - FOOT || x > w - M - cardW() && y > h - FOOT - 4 - cardH() || x < M + 156 && y > h - FOOT - 4 - 58
				|| !AccountProblem.text().isEmpty() && x < M + 190 && y > problemY()) {
			return false;
		}
		return !moreOpen;
	}

	private double pressX, pressY;
	private boolean pressed, dragged;

	/** A left press that no button took. */
	public boolean press(double x, double y) {
		if (moreOpen) {
			clickedOutside();
			return true;
		}
		pressed = tab == Tab.PLAY && overScene(x, y);
		dragged = false;
		pressX = x;
		pressY = y;
		return pressed;
	}

	public boolean drag(double x, double y, double dx, double dy) {
		if (!pressed) {
			return false;
		}
		if (!dragged && Math.hypot(x - pressX, y - pressY) < 3) {
			return true;
		}
		dragged = true;
		MenuScene.drag(dx, dy);
		return true;
	}

	public boolean release(double x, double y) {
		boolean was = pressed;
		pressed = false;
		if (was && !dragged) {
			MenuScene.click(x, y, w, h);
		}
		return was;
	}

	public boolean scrolled(double x, double y, double dy) {
		if (tab == Tab.PLAY && overScene(x, y)) {
			MenuScene.zoom(dy);
			return true;
		}
		return tab == Tab.MODS && mods != null && mods.scrolled(dy)
				|| tab == Tab.TEXTURES && textures != null && textures.scrolled(dy)
				|| tab == Tab.STATS && stats != null && stats.scrolled(dy);
	}

	public boolean enter() {
		return tab == Tab.MODS && mods != null && mods.enter() || tab == Tab.TEXTURES && textures != null && textures.enter();
	}

	/** Clicking elsewhere closes Tr.s("More"). */
	public void clickedOutside() {
		if (moreOpen) {
			moreOpen = false;
			rebuild();
		}
	}
}
