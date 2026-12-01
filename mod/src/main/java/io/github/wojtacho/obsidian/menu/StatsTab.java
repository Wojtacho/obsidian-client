package io.github.wojtacho.obsidian.menu;

import io.github.wojtacho.obsidian.ui.Tr;
import io.github.wojtacho.obsidian.ui.Spot;
import io.github.wojtacho.obsidian.ui.Theme;
import io.github.wojtacho.obsidian.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.text.DateFormat;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.ToLongFunction;

/** Play time: an overview, every world and every server, and one of them in detail. All of it can be deleted. */
final class StatsTab {
	private enum View { OVERVIEW, WORLDS, SERVERS }

	private enum Sort {
		TIME("Most played", Comparator.comparingLong(p -> -p.total())),
		RECENT("Last played", Comparator.comparingLong(p -> -p.last)),
		NAME("Name", Comparator.comparing(p -> p.name.toLowerCase(Locale.ROOT)));

		final String label;
		final Comparator<PlayTime.Place> order;

		Sort(String label, Comparator<PlayTime.Place> order) {
			this.label = label;
			this.order = order;
		}
	}

	private static final int ROW = 32;
	private static View view = View.OVERVIEW;
	private static Sort sort = Sort.TIME;
	private static int scroll;
	private static String open; // key of the place shown in detail

	private final Minecraft mc;
	private final Screen screen;
	private final int x, y, w, h;
	private final Consumer<AbstractWidget> add;
	private final Runnable rebuild;
	private Map<String, Long> statistics = Map.of();

	StatsTab(Minecraft mc, Screen screen, int x, int y, int w, int h, Consumer<AbstractWidget> add, Runnable rebuild) {
		this.mc = mc;
		this.screen = screen;
		this.w = Math.min(560, w);
		this.x = x + (w - this.w) / 2;
		this.y = y;
		this.h = h;
		this.add = add;
		this.rebuild = rebuild;
	}

	private String prefix() {
		return view == View.WORLDS ? PlayTime.WORLD : PlayTime.SERVER;
	}

	private List<Map.Entry<String, PlayTime.Place>> list() {
		List<Map.Entry<String, PlayTime.Place>> l = new ArrayList<>(PlayTime.places().entrySet());
		l.removeIf(e -> !e.getKey().startsWith(prefix()));
		l.sort(Map.Entry.comparingByValue(sort.order));
		return l;
	}

	private PlayTime.Place place() {
		return open == null || view == View.OVERVIEW ? null : PlayTime.places().get(open);
	}

	private int top() {
		return y + 30;
	}

	private int rows() {
		return Math.max(1, (y + h - 18 - top()) / ROW);
	}

	private boolean exists(String key) {
		return !key.startsWith(PlayTime.WORLD)
				|| Files.isDirectory(mc.gameDirectory.toPath().resolve("saves").resolve(key.substring(PlayTime.WORLD.length())));
	}

	void build() {
		int part = 62;
		for (View v : View.values()) {
			String n = Tr.s(v.name().charAt(0) + v.name().substring(1).toLowerCase(Locale.ROOT));
			add.accept(new Spot(x + 10 + v.ordinal() * part, y + 8, part, 16, n, () -> {
				view = v;
				open = null;
				scroll = 0;
				rebuild.run();
			}, (g, s, hot) -> {
				boolean on = view == v;
				if (on) {
					Ui.round(g, s.getX(), s.getY(), part, 16, 4, 0xFF7548F5);
				}
				Ui.centered(g, n, s.getX() + part / 2, s.getY() + 8, Ui.SMALL, false, on ? 0xFFFFFFFF : hot ? Theme.TEXT : 0xFF8D86A0);
			}));
		}
		int rx = x + w - 10;
		PlayTime.Place p = place();
		if (p != null) {
			String key = open;
			if (key.startsWith(PlayTime.WORLD)) {
				statistics = PlayTime.statistics(key.substring(PlayTime.WORLD.length()));
			}
			add.accept(Spot.button(rx - 62, y + 8, 62, 16, Tr.s("Delete"), "trash-2", false, Ui.SMALL, () -> delete(key, p)));
			add.accept(Spot.button(rx - 62 - 56, y + 8, 52, 16, Tr.s("Back"), "arrow-left", false, Ui.SMALL, () -> {
				open = null;
				rebuild.run();
			}));
			return;
		}
		open = null;
		if (view == View.OVERVIEW) {
			add.accept(Spot.button(rx - 74, y + 8, 74, 16, Tr.s("Reset all…"), "trash-2", false, Ui.SMALL,
					() -> confirm("Reset all stats?", "Total and daily play time and the stats of every world and server are deleted. Your worlds are not touched.", PlayTime::reset)));
			return;
		}
		List<Map.Entry<String, PlayTime.Place>> l = list();
		if (!l.isEmpty()) {
			add.accept(Spot.button(rx - 70, y + 8, 70, 16, Tr.s("Delete all…"), "trash-2", false, Ui.SMALL, () -> confirm(
					view == View.WORLDS ? "Delete the stats of all worlds?" : "Delete the stats of all servers?",
					view == View.WORLDS ? "The total play time stays. Your worlds are not touched." : "The total play time stays. Your server list is not touched.",
					() -> PlayTime.removeAll(prefix()))));
			add.accept(Spot.button(rx - 70 - 88, y + 8, 84, 16, Tr.s(sort.label), "arrow-up-down", false, Ui.SMALL, () -> {
				sort = Sort.values()[(sort.ordinal() + 1) % Sort.values().length];
				rebuild.run();
			}).tip(Tr.s("Sort order")));
		}
		scroll = Math.max(0, Math.min(scroll, l.size() - rows()));
		for (int i = 0; i < Math.min(rows(), l.size() - scroll); i++) {
			var e = l.get(scroll + i);
			int ry = top() + i * ROW;
			add.accept(Spot.icon(x + w - 30, ry + 6, 16, "trash-2", Tr.s("Delete the stats of %s", e.getValue().name), () -> delete(e.getKey(), e.getValue())));
			add.accept(new Spot(x + 8, ry, w - 16, ROW - 4, e.getValue().name, () -> {
				open = e.getKey();
				rebuild.run();
			}, (g, s, hot) -> {
				if (hot) {
					Ui.round(g, s.getX(), s.getY(), s.getWidth(), s.getHeight(), 5, 0x14FFFFFF, 0x669068FF);
				}
			}));
		}
	}

	private void delete(String key, PlayTime.Place p) {
		confirm(Tr.s("Delete the stats of %s?", p.name), key.startsWith(PlayTime.WORLD) ? "The total play time stays. The world itself is not touched."
				: "The total play time stays. The server in your list is not touched.", () -> {
			open = null;
			PlayTime.remove(key);
		});
	}

	private void confirm(String title, String text, Runnable yes) {
		mc.gui.setScreen(new ConfirmScreen(ok -> {
			if (ok) {
				yes.run();
			}
			mc.gui.setScreen(screen);
		}, Component.literal(Tr.s(title)), Component.literal(Tr.s(text))));
	}

	boolean scrolled(double dy) {
		if (view == View.OVERVIEW || open != null) {
			return true;
		}
		int before = scroll;
		scroll = Math.max(0, Math.min(scroll + (dy > 0 ? -1 : 1), Math.max(0, list().size() - rows())));
		if (scroll != before) {
			rebuild.run();
		}
		return true;
	}

	void draw(GuiGraphicsExtractor g) {
		Ui.round(g, x, y, w, h, 8, Ui.PANEL, Ui.PANEL_BORDER);
		Ui.round(g, x + 10, y + 8, 186, 16, 4, 0x66000000);
		PlayTime.Place p = place();
		if (view == View.OVERVIEW) {
			cards(g, top(), new String[][] {
					{Tr.s("Today"), PlayTime.text(PlayTime.today())}, {Tr.s("This week"), PlayTime.text(PlayTime.week())},
					{Tr.s("All time"), PlayTime.text(PlayTime.allTime())}, {Tr.s("Longest session"), PlayTime.text(PlayTime.longest())}});
			int cy = top() + 46;
			chart(g, x + 10, cy, w - 20, y + h - 8 - cy, PlayTime::day, PlayTime.sessions());
		} else if (p != null) {
			detail(g, p);
		} else {
			places(g);
		}
	}

	private void places(GuiGraphicsExtractor g) {
		List<Map.Entry<String, PlayTime.Place>> l = list();
		for (int i = 0; i < Math.min(rows(), l.size() - scroll); i++) {
			var e = l.get(scroll + i);
			PlayTime.Place p = e.getValue();
			int ry = top() + i * ROW;
			Ui.round(g, x + 8, ry, w - 16, ROW - 4, 5, 0x14FFFFFF);
			Ui.icon(g, view == View.WORLDS ? "mountain" : "server", x + 16, ry + 8, 12, 0xFFD8D2E8);
			String time = PlayTime.text(p.total());
			int tw = Ui.width(time, Ui.NORMAL, true), max = w - 84 - tw;
			Ui.text(g, Ui.fit(title(p, e.getKey()), max, Ui.NORMAL, true), x + 36, ry + 9, Ui.NORMAL, true, 0xFFFFFFFF);
			String sub = visits(p) + (p.last > 0 ? "  ·  " + Tr.s("last played %s", date(p.last)) : "") + (exists(e.getKey()) ? "" : "  ·  " + Tr.s("world deleted"));
			Ui.text(g, Ui.fit(sub, max, Ui.SMALL, false), x + 36, ry + 20, Ui.SMALL, false, Theme.MUTED);
			Ui.right(g, time, x + w - 38, ry + 14, Ui.NORMAL, true, Theme.TEXT);
		}
		if (l.isEmpty()) {
			Ui.centered(g, view == View.WORLDS ? Tr.s("No worlds played yet") : Tr.s("No servers played on yet"), x + w / 2, top() + 34, Ui.NORMAL, false, Theme.MUTED);
		} else {
			Ui.right(g, (scroll + 1) + "–" + Math.min(l.size(), scroll + rows()) + Tr.s(" of ") + l.size(), x + w - 12, y + h - 10, Ui.SMALL, false, Theme.DIM);
			Ui.text(g, Tr.s("Click one for details"), x + 12, y + h - 10, Ui.SMALL, false, Theme.DIM);
		}
	}

	private static String title(PlayTime.Place p, String key) {
		return p.name.isBlank() ? key.substring(key.indexOf(':') + 1) : p.name;
	}

	private static String visits(PlayTime.Place p) {
		return Tr.n(p.sessions, "%s session", "%s sessions");
	}

	private static String date(long ms) {
		return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(ms));
	}

	private void detail(GuiGraphicsExtractor g, PlayTime.Place p) {
		String name = title(p, open), at = open.substring(open.indexOf(':') + 1);
		int ty = top() + 4;
		String fit = Ui.fit(name, w - 130, Ui.NORMAL, true);
		Ui.text(g, fit, x + 12, ty, Ui.NORMAL, true, 0xFFFFFFFF);
		if (!at.equals(name)) {
			int ax = x + 18 + Ui.width(fit, Ui.NORMAL, true);
			Ui.text(g, Ui.fit(at, Math.max(10, x + w - 12 - ax), Ui.SMALL, false), ax, ty, Ui.SMALL, false, Theme.DIM);
		}
		cards(g, ty + 10, new String[][] {
				{Tr.s("Play time"), PlayTime.text(p.total())}, {visits(p), p.longest == 0 ? "–" : Tr.s("%s max", PlayTime.text(p.longest))},
				{Tr.s("Last played"), p.last == 0 ? "–" : date(p.last)}, {Tr.s("Deaths"), Long.toString(deaths(p))}});
		int cy = ty + 56, ch = y + h - 8 - cy;
		boolean world = !statistics.isEmpty();
		int cw = world ? (w - 28) * 3 / 5 : w - 20;
		chart(g, x + 10, cy, cw, ch, p::day, -1);
		if (world) {
			int sx = x + 18 + cw, sw = w - 28 - cw;
			Ui.round(g, sx, cy, sw, ch, 7, Ui.PANEL, Ui.PANEL_BORDER);
			String[][] rows = {
					{Tr.s("Blocks mined"), count(sum("minecraft:mined/", ""))}, {Tr.s("Items crafted"), count(sum("minecraft:crafted/", ""))},
					{Tr.s("Mobs killed"), count(stat("mob_kills"))}, {Tr.s("Distance"), distance(sum("minecraft:custom/", "_one_cm"))},
					{Tr.s("Jumps"), count(stat("jump"))}, {Tr.s("Damage taken"), Tr.s("%s hearts", count(stat("damage_taken") / 20))},
					{Tr.s("Fish caught"), count(stat("fish_caught"))}, {Tr.s("Times slept"), count(stat("sleep_in_bed"))}};
			int line = 12, n = Math.min(rows.length, (ch - 8) / line);
			for (int i = 0; i < n; i++) {
				int ry = cy + 10 + i * line;
				Ui.text(g, rows[i][0], sx + 8, ry, Ui.SMALL, false, Theme.MUTED);
				Ui.right(g, rows[i][1], sx + sw - 8, ry, Ui.SMALL, true, Theme.TEXT);
			}
		}
	}

	/** Worlds count their own, also from before this was tracked. */
	private long deaths(PlayTime.Place p) {
		return Math.max(p.deaths, stat("deaths"));
	}

	private long stat(String name) {
		return statistics.getOrDefault("minecraft:custom/minecraft:" + name, 0L);
	}

	private long sum(String prefix, String suffix) {
		return statistics.entrySet().stream().filter(e -> e.getKey().startsWith(prefix) && e.getKey().endsWith(suffix)
				&& !e.getKey().endsWith("fall_one_cm")).mapToLong(Map.Entry::getValue).sum();
	}

	private static String count(long n) {
		return String.format(Locale.ROOT, "%,d", n).replace(',', ' ');
	}

	private static String distance(long cm) {
		return cm >= 100_000 ? String.format(Locale.ROOT, "%.1f km", cm / 100_000.0) : cm / 100 + " m";
	}

	private void cards(GuiGraphicsExtractor g, int cy, String[][] cards) {
		int gap = 6, cw = (w - 20 - 3 * gap) / 4;
		for (int i = 0; i < 4; i++) {
			int cx = x + 10 + i * (cw + gap);
			Ui.round(g, cx, cy, cw, 40, 7, Ui.PANEL, Ui.PANEL_BORDER);
			Ui.text(g, Ui.fit(cards[i][0], cw - 16, Ui.SMALL, false), cx + 8, cy + 12, Ui.SMALL, false, Theme.MUTED);
			int size = Ui.width(cards[i][1], Ui.BIG, true) <= cw - 14 ? Ui.BIG : Ui.width(cards[i][1], Ui.NORMAL, true) <= cw - 14 ? Ui.NORMAL : Ui.SMALL;
			Ui.text(g, Ui.fit(cards[i][1], cw - 12, size, true), cx + 8, cy + 27, size, true, 0xFFFFFFFF);
		}
	}

	private static void chart(GuiGraphicsExtractor g, int px, int py, int pw, int ph, ToLongFunction<LocalDate> day, int sessions) {
		Ui.round(g, px, py, pw, ph, 7, Ui.PANEL, Ui.PANEL_BORDER);
		Ui.text(g, Tr.s("This week"), px + 10, py + 12, Ui.NORMAL, true, Theme.TEXT);
		if (sessions >= 0) {
			Ui.right(g, Tr.n(sessions, "%s session", "%s sessions"), px + pw - 10, py + 12, Ui.SMALL, false, Theme.MUTED);
		}
		long max = 1;
		LocalDate mon = PlayTime.weekStart();
		for (int i = 0; i < 7; i++) {
			max = Math.max(max, day.applyAsLong(mon.plusDays(i)));
		}
		int bottom = py + ph - 18, area = Math.max(4, bottom - (py + 32)), slot = (pw - 20) / 7, bw = Math.min(34, slot - 8);
		for (int i = 0; i < 7; i++) {
			LocalDate d = mon.plusDays(i);
			long v = day.applyAsLong(d);
			int cx = px + 10 + i * slot + slot / 2;
			int bh = v == 0 ? 2 : Math.max(4, (int) (area * v / max));
			boolean today = d.equals(LocalDate.now());
			Ui.round(g, cx - bw / 2, bottom - bh, bw, bh, 3, v == 0 ? 0x24FFFFFF : today ? Theme.ACCENT : 0xB36A4BC4);
			if (v > 0) {
				Ui.centered(g, Ui.fit(PlayTime.text(v), slot, Ui.SMALL, false), cx, bottom - bh - 6, Ui.SMALL, false, Theme.MUTED);
			}
			Ui.centered(g, d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Tr.locale()), cx, bottom + 9, Ui.SMALL, today, today ? 0xFFFFFFFF : Theme.MUTED);
		}
	}
}
