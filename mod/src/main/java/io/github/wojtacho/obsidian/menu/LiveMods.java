package io.github.wojtacho.obsidian.menu;

import io.github.wojtacho.obsidian.ui.Tr;
import io.github.wojtacho.obsidian.ObsidianCore;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.fabricmc.loader.api.metadata.ModDependency;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.ModContainerImpl;
import net.fabricmc.loader.impl.discovery.ModCandidateImpl;
import net.fabricmc.loader.impl.entrypoint.EntrypointStorage;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.fabricmc.loader.impl.metadata.DependencyOverrides;
import net.fabricmc.loader.impl.metadata.EntrypointMetadata;
import net.fabricmc.loader.impl.metadata.LoaderModMetadata;
import net.fabricmc.loader.impl.metadata.ModMetadataParser;
import net.fabricmc.loader.impl.metadata.VersionOverrides;
import net.minecraft.client.Minecraft;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipFile;

/**
 * Starts freshly installed mods without restarting, when that is safe: the jar joins Fabric's class
 * path, the mod is registered with Fabric Loader, its main and client entrypoints run and resources
 * reload. Mods that change Minecraft's own classes (mixins, class tweakers) can't: those classes are
 * already loaded, and Java can't add methods or fields to a loaded class. Those start on the next start.
 */
public final class LiveMods {
	/** Mods loaded this way, and mods waiting for a restart (jar file name -> reason). */
	private static final Set<String> LIVE = Collections.synchronizedSet(new TreeSet<>());
	private static final Map<String, String> WAITING = Collections.synchronizedMap(new LinkedHashMap<>());

	private record Part(Path jar, LoaderModMetadata meta) {}

	private static final class NeedsRestart extends Exception {
		NeedsRestart(String reason) {
			super(reason);
		}
	}

	private LiveMods() {}

	public static boolean isLive(String file) {
		return LIVE.contains(file);
	}

	public static Map<String, String> waiting() {
		return WAITING;
	}

	/** Something in the mods folder changed that only a restart applies. */
	public static void needsRestart(String file, String reason) {
		WAITING.put(file, reason);
	}

	/**
	 * Call on the main thread with all jars one install added (a mod and its dependencies).
	 * Returns null when they all run now, otherwise why a restart is needed.
	 */
	public static String load(Minecraft mc, Path modsDir, List<String> files) {
		try {
			Map<String, Part> parts = new LinkedHashMap<>();
			for (String f : files) {
				read(modsDir.resolve(f), parts);
			}
			for (Part p : parts.values()) {
				check(p.meta, parts.keySet());
			}
			start(parts.values());
			LIVE.addAll(files);
			mc.getResourcePackRepository().reload();
			mc.reloadResourcePacks(); // their textures, translations, sounds
			ObsidianCore.LOG.info("Started without a restart: {}", parts.keySet());
			return null;
		} catch (NeedsRestart e) {
			return waiting(files, e.getMessage());
		} catch (Throwable t) {
			ObsidianCore.LOG.warn("Could not start {} without a restart", files, t);
			return waiting(files, Tr.s("it could not start while the game is running"));
		}
	}

	private static String waiting(List<String> files, String reason) {
		for (String f : files) {
			WAITING.put(f, reason);
		}
		return reason;
	}

	/** Reads a mod's metadata and, recursively, the mods packed inside its jar. */
	private static void read(Path jar, Map<String, Part> out) throws Exception {
		LoaderModMetadata meta;
		List<Path> nested = new ArrayList<>();
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			var entry = zip.getEntry("fabric.mod.json");
			if (entry == null) {
				throw new NeedsRestart(Tr.s("it isn't a plain Fabric mod"));
			}
			try (InputStream in = zip.getInputStream(entry)) {
				meta = ModMetadataParser.parseMetadata(in, jar.toString(), List.of(), new VersionOverrides(),
						new DependencyOverrides(FabricLoader.getInstance().getConfigDir()), false);
			}
			if (out.containsKey(meta.getId()) || FabricLoader.getInstance().isModLoaded(meta.getId())) {
				return; // already have it
			}
			Path dir = modsCache();
			for (var n : meta.getJars()) {
				var ne = zip.getEntry(n.getFile());
				if (ne == null) {
					throw new NeedsRestart(Tr.s("a packed library is missing"));
				}
				String base = n.getFile().substring(n.getFile().lastIndexOf('/') + 1);
				Path target = dir.resolve(meta.getId() + "-" + base);
				try (InputStream in = zip.getInputStream(ne)) {
					Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
				}
				nested.add(target);
			}
		}
		for (Path n : nested) {
			read(n, out);
		}
		out.put(meta.getId(), new Part(jar, meta)); // after what it contains
	}

	private static Path modsCache() throws Exception {
		Path dir = Path.of(System.getProperty("obsidian.instanceDir"), ".obsidian", "live-mods");
		Files.createDirectories(dir);
		return dir;
	}

	private static void check(LoaderModMetadata m, Set<String> together) throws NeedsRestart {
		if (!m.loadsInEnvironment(EnvType.CLIENT)) {
			throw new NeedsRestart(Tr.s("%s is for servers", m.getName()));
		}
		if (!m.getMixinConfigs(EnvType.CLIENT).isEmpty() || m.getClassTweaker() != null) {
			throw new NeedsRestart(Tr.s("%s changes Minecraft's code", m.getName()));
		}
		if (!m.getEntrypoints("preLaunch").isEmpty() || !m.getLanguageAdapterDefinitions().isEmpty() || !m.getOldInitializers().isEmpty()) {
			throw new NeedsRestart(Tr.s("%s must start before Minecraft", m.getName()));
		}
		for (ModDependency d : m.getDependencies()) {
			var mod = FabricLoader.getInstance().getModContainer(d.getModId());
			if (d.getKind() == ModDependency.Kind.DEPENDS) {
				if (mod.isPresent() ? !d.matches(mod.get().getMetadata().getVersion()) : !together.contains(d.getModId())) {
					throw new NeedsRestart(Tr.s("%s needs %s", m.getName(), d.getModId()));
				}
			} else if (d.getKind() == ModDependency.Kind.BREAKS && mod.isPresent() && d.matches(mod.get().getMetadata().getVersion())) {
				throw new NeedsRestart(Tr.s("%s doesn't work with %s", m.getName(), mod.get().getMetadata().getName()));
			}
		}
	}

	@SuppressWarnings("unchecked")
	private static void start(Collection<Part> parts) throws Exception {
		FabricLoaderImpl loader = FabricLoaderImpl.INSTANCE;
		List<ModContainerImpl> mods = (List<ModContainerImpl>) field(loader, "mods");
		Map<String, ModContainerImpl> modMap = (Map<String, ModContainerImpl>) field(loader, "modMap");
		EntrypointStorage storage = (EntrypointStorage) field(loader, "entrypointStorage");
		Map<String, net.fabricmc.loader.api.LanguageAdapter> adapters =
				(Map<String, net.fabricmc.loader.api.LanguageAdapter>) field(loader, "adapterMap");
		Method plain = ModCandidateImpl.class.getDeclaredMethod("createPlain", List.class, LoaderModMetadata.class, boolean.class, Collection.class);
		plain.setAccessible(true);

		for (Part p : parts) { // everything must be found by later class loads, before any of it runs
			for (String key : p.meta.getEntrypointKeys()) {
				for (EntrypointMetadata e : p.meta.getEntrypoints(key)) {
					if (!adapters.containsKey(e.getAdapter())) {
						throw new NeedsRestart(Tr.s("%s needs the language adapter %s", p.meta.getName(), e.getAdapter()));
					}
				}
			}
		}
		List<ModContainerImpl> added = new ArrayList<>();
		for (Part p : parts) {
			ModContainerImpl c = new ModContainerImpl((ModCandidateImpl) plain.invoke(null, List.of(p.jar), p.meta, false, List.of()));
			FabricLauncherBase.getLauncher().addToClassPath(p.jar);
			mods.add(c);
			modMap.put(p.meta.getId(), c);
			for (String provided : p.meta.getProvides()) {
				modMap.putIfAbsent(provided, c);
			}
			for (String key : p.meta.getEntrypointKeys()) {
				for (EntrypointMetadata e : p.meta.getEntrypoints(key)) {
					storage.add(c, key, e, adapters);
				}
			}
			added.add(c);
		}
		for (ModContainerImpl c : added) {
			for (EntrypointContainer<ModInitializer> e : loader.getEntrypointContainers("main", ModInitializer.class)) {
				if (e.getProvider() == c) {
					e.getEntrypoint().onInitialize();
				}
			}
			for (EntrypointContainer<ClientModInitializer> e : loader.getEntrypointContainers("client", ClientModInitializer.class)) {
				if (e.getProvider() == c) {
					e.getEntrypoint().onInitializeClient();
				}
			}
		}
	}

	private static Object field(Object o, String name) throws ReflectiveOperationException {
		Field f = FabricLoaderImpl.class.getDeclaredField(name);
		f.setAccessible(true);
		return f.get(o);
	}
}
