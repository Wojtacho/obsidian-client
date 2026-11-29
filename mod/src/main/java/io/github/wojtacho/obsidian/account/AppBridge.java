package io.github.wojtacho.obsidian.account;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.wojtacho.obsidian.ObsidianCore;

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
 * Microsoft login; this side only shows the menu. Tokens never pass through here.
 */
public final class AppBridge {
	public record AccountInfo(String type, String username, String uuid) {
		public boolean microsoft() {
			return "msa".equals(type);
		}
	}

	public record AccountList(String selected, List<AccountInfo> accounts) {}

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

	/** Asks the app to start the game again (with the newly selected account) once this one exits. */
	public static void requestRestart() {
		try {
			Files.writeString(Path.of(System.getProperty("obsidian.instanceDir"), ".obsidian-restart"), "account");
		} catch (IOException e) {
			ObsidianCore.LOG.warn("Could not request a restart: {}", e.toString());
		}
	}

	public static AccountInfo info(JsonObject o) {
		return new AccountInfo(str(o, "type"), str(o, "username"), str(o, "uuid"));
	}

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}

	private static Process start(String... args) throws IOException {
		List<String> cmd = new ArrayList<>();
		cmd.add(System.getProperty("obsidian.app"));
		cmd.add("--account");
		cmd.addAll(List.of(args));
		return new ProcessBuilder(cmd).redirectErrorStream(true).start();
	}

	private static JsonObject runOnce(String... args) {
		try {
			Process p = start(args);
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
