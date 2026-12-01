package io.github.wojtacho.obsidian.menu;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.wojtacho.obsidian.ObsidianCore;
import io.github.wojtacho.obsidian.account.AppBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Icons of Modrinth projects. The app downloads and converts them; they stay loaded. */
final class ProjectIcons {
	private static final Map<String, Identifier> ICONS = new HashMap<>();

	private ProjectIcons() {}

	static Identifier get(String url) {
		return ICONS.get(url);
	}

	static void load(Minecraft mc, List<String> urls) {
		List<String> args = new ArrayList<>(List.of("icons"));
		urls.stream().filter(u -> !u.isEmpty() && !ICONS.containsKey(u)).distinct().forEach(args::add);
		if (args.size() == 1) {
			return;
		}
		AppBridge.mods(args.toArray(String[]::new)).thenAccept(o -> {
			if (!o.has("icons")) {
				return;
			}
			for (var e : o.getAsJsonObject("icons").entrySet()) {
				try (InputStream in = Files.newInputStream(Path.of(e.getValue().getAsString()))) {
					NativeImage img = NativeImage.read(in);
					mc.execute(() -> {
						Identifier id = Identifier.fromNamespaceAndPath("obsidiancore", "mod_icon/" + Integer.toHexString(e.getKey().hashCode()));
						mc.getTextureManager().register(id, new DynamicTexture(() -> "mod icon", img));
						ICONS.put(e.getKey(), id);
					});
				} catch (Exception ex) {
					ObsidianCore.LOG.debug("Project icon {}: {}", e.getKey(), ex.toString());
				}
			}
		});
	}
}
