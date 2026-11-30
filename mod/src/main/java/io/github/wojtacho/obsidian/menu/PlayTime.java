package io.github.wojtacho.obsidian.menu;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.wojtacho.obsidian.ObsidianCore;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Measures time spent in worlds and on servers (not in menus, not while the game is paused), per day.
 * Stored in {@code <instance>/.obsidian/playtime.json}. Time played in existing worlds before this was
 * introduced is taken once from their statistics, as part of the all-time total.
 */
public final class PlayTime {
	private static final class Data {
		TreeMap<String, Long> days = new TreeMap<>(); // ISO date -> ms
		long before;                                   // ms from world statistics, before tracking
		long longest;                                  // longest session, ms
		int sessions;
	}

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
		}
		session += step;
		d.longest = Math.max(d.longest, session);
		d.days.merge(LocalDate.now().toString(), step, Long::sum);
		unsaved += step;
		if (unsaved > 30_000) {
			save();
		}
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
				data.before = fromWorldStatistics();
				save();
			}
		}
		return data;
	}

	/** Sum of "play_time" (ticks) in the statistics of all saved worlds. */
	private static long fromWorldStatistics() {
		Path saves = Minecraft.getInstance().gameDirectory.toPath().resolve("saves");
		if (!Files.isDirectory(saves)) {
			return 0;
		}
		long[] ticks = {0};
		try (Stream<Path> files = Files.walk(saves, 5)) {
			files.filter(p -> p.toString().endsWith(".json") && p.getParent().getFileName().toString().equals("stats")).forEach(p -> {
				try {
					JsonObject custom = JsonParser.parseString(Files.readString(p)).getAsJsonObject().getAsJsonObject("stats")
							.getAsJsonObject("minecraft:custom");
					ticks[0] += custom.get("minecraft:play_time").getAsLong();
				} catch (Exception ignored) {
					// another format or no play time
				}
			});
		} catch (IOException e) {
			ObsidianCore.LOG.warn("World statistics: {}", e.toString());
		}
		return ticks[0] * 50;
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
