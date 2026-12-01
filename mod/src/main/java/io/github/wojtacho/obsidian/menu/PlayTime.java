package io.github.wojtacho.obsidian.menu;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.wojtacho.obsidian.ObsidianCore;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Measures time spent in worlds and on servers (not in menus, not while the game is paused), per day.
 * Stored in {@code <instance>/.obsidian/playtime.json}. Time played in existing worlds before this was
 * introduced is taken once from their statistics, as part of the all-time total. Also kept per world and server.
 */
public final class PlayTime {
	private static final class Data {
		TreeMap<String, Long> days = new TreeMap<>(); // ISO date -> ms
		long before;                                   // ms from world statistics, before tracking
		long longest;                                  // longest session, ms
		int sessions;
		TreeMap<String, Place> places; // "world:<folder>" or "server:<address>"
	}

	/** One world or server. */
	public static final class Place {
		String name = "";
		TreeMap<String, Long> days = new TreeMap<>();
		long imported; // ms from the world's statistics, before places were tracked
		long longest, last; // ms; last: when it was played
		int sessions, deaths;

		public long total() {
			return imported + days.values().stream().mapToLong(Long::longValue).sum();
		}

		public String name() {
			return name;
		}

		public long day(LocalDate d) {
			return days.getOrDefault(d.toString(), 0L);
		}
	}

	private static Place place;
	private static boolean dead;

	private static Data data;
	private static long last;
	private static long session;
	private static long unsaved;

	private PlayTime() {}

	private static boolean playing(Minecraft mc) {
		return mc.level != null && mc.player != null && !mc.isPaused();
	}

	public static void tick(Minecraft mc) {
		long now = System.nanoTime() / 1_000_000;
		long step = last == 0 ? 0 : now - last;
		last = now;
		if (mc.level == null) {
			if (session > 0) { // left a world
				session = 0;
				place = null;
				save();
			}
			return;
		}
		if (!playing(mc) || step <= 0 || step > 10_000) { // a long gap is a frozen or suspended computer
			return;
		}
		Data d = data();
		if (session == 0) {
			d.sessions++;
			place = enter(mc, d);
			dead = false;
		}
		session += step;
		if (place != null) {
			place.days.merge(LocalDate.now().toString(), step, Long::sum);
			place.longest = Math.max(place.longest, session);
			place.last = System.currentTimeMillis();
			boolean nowDead = mc.player.isDeadOrDying();
			if (nowDead && !dead) {
				place.deaths++;
			}
			dead = nowDead;
		}
		d.longest = Math.max(d.longest, session);
		d.days.merge(LocalDate.now().toString(), step, Long::sum);
		unsaved += step;
		if (unsaved > 30_000) {
			save();
		}
	}

	/** The world or server being played, counted as visited once more. */
	private static Place enter(Minecraft mc, Data d) {
		String key, name;
		var server = mc.getSingleplayerServer();
		if (server != null && mc.isLocalServer()) {
			key = WORLD + server.getWorldPath(LevelResource.ROOT).normalize().getFileName();
			name = server.getWorldData().getLevelName();
		} else {
			var data = mc.getCurrentServer();
			if (data == null) {
				return null;
			}
			String ip = data.ip == null ? "" : data.ip.toLowerCase(Locale.ROOT).strip();
			ip = ip.endsWith(":25565") ? ip.substring(0, ip.length() - 6) : ip;
			key = SERVER + (data.isRealm() ? "realm " + data.name : data.isLan() ? "LAN" : ip);
			name = data.isLan() ? "LAN worlds" : data.name;
		}
		Place p = d.places.computeIfAbsent(key, k -> new Place());
		p.name = name == null ? "" : name;
		p.sessions++;
		return p;
	}

	public static final String WORLD = "world:", SERVER = "server:";

	public static Map<String, Place> places() {
		return Collections.unmodifiableMap(data().places);
	}

	/** Forgets a world or server. The totals stay. */
	public static void remove(String key) {
		data().places.remove(key);
		save();
	}

	/** Forgets every world or every server. The totals stay. */
	public static void removeAll(String prefix) {
		data().places.keySet().removeIf(k -> k.startsWith(prefix));
		save();
	}

	/** Starts over: totals, days, worlds and servers. */
	public static void reset() {
		data = new Data();
		data.places = new TreeMap<>();
		place = null;
		save();
	}

	public static long day(LocalDate d) {
		return data().days.getOrDefault(d.toString(), 0L);
	}

	public static long today() {
		return day(LocalDate.now());
	}

	public static LocalDate weekStart() {
		return LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
	}

	public static long week() {
		long sum = 0;
		for (int i = 0; i < 7; i++) {
			sum += day(weekStart().plusDays(i));
		}
		return sum;
	}

	public static long allTime() {
		return data().before + data().days.values().stream().mapToLong(Long::longValue).sum();
	}

	public static int sessions() {
		return data().sessions;
	}

	public static long longest() {
		return data().longest;
	}

	public static String text(long ms) {
		long min = ms / 60_000;
		return min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min > 0 || ms == 0 ? min + " min" : (ms / 1000) + " s";
	}

	private static Path file() {
		String dir = System.getProperty("obsidian.instanceDir");
		return (dir != null ? Path.of(dir) : Minecraft.getInstance().gameDirectory.toPath()).resolve(".obsidian").resolve("playtime.json");
	}

	private static Data data() {
		if (data == null) {
			try {
				if (Files.exists(file())) {
					data = new Gson().fromJson(Files.readString(file()), Data.class);
				}
			} catch (Exception e) {
				ObsidianCore.LOG.warn("Play time could not be read: {}", e.toString());
				try { // never overwrite what may still be recoverable
					Files.move(file(), file().resolveSibling("playtime-unreadable.json"), StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ignored) {
					// starts over
				}
			}
			if (data == null || data.days == null) {
				data = new Data();
				data.places = fromWorldStatistics();
				data.before = data.places.values().stream().mapToLong(p -> p.imported).sum();
				save();
			} else if (data.places == null) { // from before worlds and servers were told apart
				data.places = fromWorldStatistics();
				save();
			}
		}
		return data;
	}

	/** Worlds played before this was introduced, from "play_time" (ticks) in their statistics. */
	private static TreeMap<String, Place> fromWorldStatistics() {
		TreeMap<String, Place> out = new TreeMap<>();
		Path saves = Minecraft.getInstance().gameDirectory.toPath().resolve("saves");
		if (!Files.isDirectory(saves)) {
			return out;
		}
		try (Stream<Path> worlds = Files.list(saves)) {
			for (Path w : worlds.filter(Files::isDirectory).toList()) {
				Place p = new Place();
				p.name = w.getFileName().toString();
				p.imported = statistics(p.name).getOrDefault("minecraft:custom/minecraft:play_time", 0L) * 50;
				if (p.imported > 0) {
					Path level = w.resolve("level.dat");
					p.last = Files.exists(level) ? Files.getLastModifiedTime(level).toMillis() : 0;
					out.put(WORLD + p.name, p);
				}
			}
		} catch (IOException e) {
			ObsidianCore.LOG.warn("World statistics: {}", e.toString());
		}
		return out;
	}

	/** Minecraft's own statistics of a world, all players together: "category/thing" -> value. Empty when there are none. */
	static Map<String, Long> statistics(String folder) {
		Map<String, Long> out = new HashMap<>();
		Path world = Minecraft.getInstance().gameDirectory.toPath().resolve("saves").resolve(folder);
		for (String dir : new String[] {"players/stats", "stats"}) {
			if (!Files.isDirectory(world.resolve(dir))) {
				continue;
			}
			try (Stream<Path> files = Files.list(world.resolve(dir))) {
				for (Path p : files.filter(f -> f.toString().endsWith(".json")).toList()) {
					try {
						JsonObject stats = JsonParser.parseString(Files.readString(p)).getAsJsonObject().getAsJsonObject("stats");
						for (var category : stats.entrySet()) {
							for (var e : category.getValue().getAsJsonObject().entrySet()) {
								out.merge(category.getKey() + "/" + e.getKey(), e.getValue().getAsLong(), Long::sum);
							}
						}
					} catch (Exception ignored) {
						// another format
					}
				}
			} catch (IOException e) {
				ObsidianCore.LOG.warn("World statistics: {}", e.toString());
			}
		}
		return out;
	}

	public static void save() {
		if (data == null) {
			return;
		}
		unsaved = 0;
		try {
			Files.createDirectories(file().getParent());
			Path tmp = file().resolveSibling("playtime.json.tmp");
			Files.writeString(tmp, new Gson().toJson(data));
			Files.move(tmp, file(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			ObsidianCore.LOG.warn("Play time not saved: {}", e.toString());
		}
	}
}
