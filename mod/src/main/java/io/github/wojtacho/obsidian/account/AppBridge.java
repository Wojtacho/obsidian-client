package io.github.wojtacho.obsidian.account;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Talks to the Obsidian Client app that started the game. The app owns the account file and the
 * Microsoft login; this side shows the menu. The only token that passes through here is the session
 * of the account being switched to ({@link #session}), which the game needs to play as it.
 */
public final class AppBridge {
	public record AccountInfo(String type, String username, String uuid) {
		public boolean microsoft() {
			return "msa".equals(type);
		}
	}

	public record AccountList(String selected, List<AccountInfo> accounts) {}

	/** What the game needs to play as an account. Never logged. */
	public record Session(String type, String username, String uuid, String accessToken, String xuid) {
		public boolean microsoft() {
			return "msa".equals(type);
		}

		@Override
		public String toString() {
			return "Session[" + username + "]";
		}
	}

	private AppBridge() {}

	/** False when the game was not started by Obsidian Client (then the account menu is hidden). */
	public static boolean available() {
		String app = System.getProperty("obsidian.app");
		return app != null && Files.isExecutable(Path.of(app)) && System.getProperty("obsidian.instanceDir") != null;
	}

	public static CompletableFuture<AccountList> list() {
		return CompletableFuture.supplyAsync(() -> {
			JsonObject o = runOnce("list");
			List<AccountInfo> out = new ArrayList<>();
			if (o.has("accounts")) {
				for (JsonElement e : o.getAsJsonArray("accounts")) {
					out.add(info(e.getAsJsonObject()));
				}
			}
			return new AccountList(o.has("selected") ? o.get("selected").getAsString() : "", out);
		});
	}

	/** Runs a command such as {@code select <uuid>}; completes with the error text, or null on success. */
	public static CompletableFuture<String> command(String... args) {
		return CompletableFuture.supplyAsync(() -> {
			JsonObject o = runOnce(args);
			return o.has("ok") && o.get("ok").getAsBoolean() ? null
					: (o.has("error") ? o.get("error").getAsString() : "Unknown error");
		});
	}

	/** The Azure app ID used for Microsoft login ("" when not set). */
	public static CompletableFuture<String> clientId() {
		return CompletableFuture.supplyAsync(() -> {
			JsonObject o = runOnce("client-id");
			return o.has("clientId") ? o.get("clientId").getAsString() : "";
		});
	}

	/**
	 * Selects the account and returns its session (the app refreshes an expiring Microsoft token first).
	 * Fails with a message for the player.
	 */
	public static CompletableFuture<Session> session(String uuid) {
		return CompletableFuture.supplyAsync(() -> {
			JsonObject o = runOnce("session", uuid);
			if (!o.has("session")) {
				throw new IllegalStateException(o.has("error") ? o.get("error").getAsString() : "Unknown error");
			}
			JsonObject s = o.getAsJsonObject("session");
			return new Session(str(s, "type"), str(s, "username"), str(s, "uuid"), str(s, "accessToken"), str(s, "xuid"));
		});
	}

	/** Starts the Microsoft device-code login; every JSON line the app prints is passed to {@code events}. */
	public static Process microsoftLogin(Consumer<JsonObject> events) throws IOException {
		Process p = start("microsoft");
		Thread t = new Thread(() -> {
			try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = r.readLine()) != null) {
					try {
						events.accept(JsonParser.parseString(line).getAsJsonObject());
					} catch (RuntimeException ignored) {
						// not JSON
					}
				}
			} catch (IOException ignored) {
				// process was cancelled
			}
		}, "Obsidian Microsoft login");
		t.setDaemon(true);
		t.start();
		return p;
	}

	public static AccountInfo info(JsonObject o) {
		return new AccountInfo(str(o, "type"), str(o, "username"), str(o, "uuid"));
	}

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}

	private static Process start(String... args) throws IOException {
		return startApp("--account", args);
	}

	private static Process startApp(String mode, String... args) throws IOException {
		List<String> cmd = new ArrayList<>();
		cmd.add(System.getProperty("obsidian.app"));
		cmd.add(mode);
		cmd.addAll(List.of(args));
		return new ProcessBuilder(cmd).redirectErrorStream(true).start();
	}

	/** Runs a command of the Mods tab ({@code ObsidianClient --mods ...}); its JSON answer, with "error" on failure. */
	public static CompletableFuture<JsonObject> mods(String... args) {
		return CompletableFuture.supplyAsync(() -> runOnce("--mods", args), net.minecraft.util.Util.nonCriticalIoPool());
	}

	/** The same for texture packs, the app's settings, and moving files to the trash. */
	public static CompletableFuture<JsonObject> app(String mode, String... args) {
		return CompletableFuture.supplyAsync(() -> runOnce(mode, args), net.minecraft.util.Util.nonCriticalIoPool());
	}

	/** "" when the app did what it was asked, otherwise its message. */
	public static String error(JsonObject o) {
		return o.has("ok") && o.get("ok").getAsBoolean() ? "" : o.has("error") ? str(o, "error") : "Unknown error";
	}

	/** Tells the app that this start worked (otherwise it undoes the last mod update). */
	public static void menuReady() {
		String dir = System.getProperty("obsidian.instanceDir");
		if (dir == null) {
			return;
		}
		CompletableFuture.runAsync(() -> {
			try {
				Path p = Path.of(dir, ".obsidian", "menu-ready");
				Files.createDirectories(p.getParent());
				Files.writeString(p, "1\n");
			} catch (IOException e) {
				io.github.wojtacho.obsidian.ObsidianCore.LOG.warn("Could not mark the start as working: {}", e.toString());
			}
		}, net.minecraft.util.Util.nonCriticalIoPool());
	}

	/** Has the app start the game again after it closes. */
	public static void requestRestart() throws IOException {
		Files.writeString(Path.of(System.getProperty("obsidian.instanceDir"), ".obsidian-restart"), "mods");
	}

	private static JsonObject runOnce(String... args) {
		return runOnce("--account", args);
	}

	private static JsonObject runOnce(String mode, String[] args) {
		try {
			Process p = startApp(mode, args);
			String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
			p.waitFor();
			String last = out.isEmpty() ? "{}" : out.substring(out.lastIndexOf('\n') + 1);
			return JsonParser.parseString(last).getAsJsonObject();
		} catch (Exception e) {
			JsonObject o = new JsonObject();
			o.addProperty("ok", false);
			o.addProperty("error", "Obsidian Client did not answer: " + e.getMessage());
			return o;
		}
	}
}
