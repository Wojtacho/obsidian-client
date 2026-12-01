package io.github.wojtacho.obsidian.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;

import java.util.Locale;

/**
 * The menus' texts in the game's language. The English text is the key ("obsidian.ui." + text in lang/*.json), so
 * whatever has no translation is shown in English.
 */
public final class Tr {
	private static final String PREFIX = "obsidian.ui.";

	private Tr() {}

	public static String s(String english, Object... args) {
		String t = Language.getInstance().getOrDefault(PREFIX + english, english);
		return args.length == 0 ? t : String.format(Locale.ROOT, t, args);
	}

	/** A number with its noun. Languages with a form for 2-4 (Polish) have it under "many|few". */
	public static String n(long n, String one, String many) {
		String key = n == 1 ? one : many;
		if (n != 1 && language().startsWith("pl") && n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14)) {
			return String.format(Locale.ROOT, Language.getInstance().getOrDefault(PREFIX + many + "|few", s(many)), n);
		}
		return s(key, n);
	}

	private static String language() {
		return Minecraft.getInstance().getLanguageManager().getSelected();
	}

	/** For names of days. */
	public static Locale locale() {
		return language().startsWith("pl") ? Locale.forLanguageTag("pl") : Locale.ENGLISH;
	}
}
