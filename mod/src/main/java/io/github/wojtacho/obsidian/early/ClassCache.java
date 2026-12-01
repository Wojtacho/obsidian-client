package io.github.wojtacho.obsidian.early;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.CRC32C;

/**
 * Transformed-class cache. Every start, Fabric's class loader (Knot) reads each Minecraft and mod class
 * from its jar, strips client/server code, applies access wideners and then every mod's mixins, which
 * costs about two seconds of the main thread. The result is identical as long as the mods, their
 * configs, the game and Java stay the same, so it is saved here and loaded directly next time.
 *
 * <p>How it stays correct:
 * <ul>
 * <li>The cache is keyed on everything that decides the result: all class-path jars, every mod jar,
 *     the config folder's contents, Java, Fabric/Mixin system properties and this agent itself.</li>
 * <li>The first class is still transformed by Mixin for real, so Mixin selects and prepares every mod's
 *     mixin config (and runs their plugins) exactly as without the cache, before anything is served.</li>
 * <li>Classes that depend on classes Mixin or MixinExtras generate while transforming (synthetic
 *     {@code Args}, copied inner classes with random names, {@code @Local}/{@code @Share} refs) are never
 *     cached, so they and their helpers are always made the normal way.</li>
 * <li>Classes that aren't cached yet (e.g. ones first needed in a world) take the normal path and are
 *     added. Every entry has a checksum; anything unexpected switches the cache off.</li>
 * </ul>
 * {@code -Dobsidian.classCache=off} disables it, {@code =verify} transforms everything normally and
 * compares the result with the cache (mismatches are listed in the stats).
 */
public final class ClassCache {
	private static final String KNOT_DELEGATE = "net/fabricmc/loader/impl/launch/knot/KnotClassDelegate";
	private static final String TARGET = "getPostMixinClassByteArray";
	private static final String ORIGINAL = "obsidian$uncachedPostMixinClassByteArray";
	private static final MethodTypeDesc TARGET_TYPE = MethodTypeDesc.ofDescriptor("(Ljava/lang/String;Z)[B");
	private static final long MAGIC = 0x4f42434c53534331L; // "OBCLSSC1"
	private static final byte[][] NEVER_CACHE = {
			"org/spongepowered/asm/synthetic/".getBytes(StandardCharsets.ISO_8859_1),
			"com/llamalad7/mixinextras/sugar/impl/ref/generated/".getBytes(StandardCharsets.ISO_8859_1),
	};

	/** One saved file: a read-only mapping and where each class is in it. */
	private record Index(MemorySegment data, Map<String, long[]> entries) {}

	private static volatile boolean enabled;
	private static boolean verify;
	/** Set once Mixin has transformed a class for real (and so has prepared all mixin configs). */
	private static volatile boolean ready;
	private static volatile Index index;
	private static Path file;
	private static final Map<String, byte[]> pending = new ConcurrentHashMap<>();
	private static volatile long lastPut;
	/** Shown in the stats (the game's console output isn't kept). */
	private static volatile String problem;
	private static final AtomicInteger hits = new AtomicInteger();
	private static final AtomicInteger misses = new AtomicInteger();
	private static final AtomicInteger skipped = new AtomicInteger();
	private static final AtomicInteger mismatches = new AtomicInteger();
	private static final List<String> mismatchNames = new ArrayList<>();
	/** Per thread: how many of Knot's normal class loads are in progress (more than one = nested). */
	private static final ThreadLocal<int[]> depth = ThreadLocal.withInitial(() -> new int[1]);

	private ClassCache() {}

	/** Called from the agent before Fabric starts. Never throws: without the cache the game just starts normally. */
	public static void install(Instrumentation inst) {
		String mode = System.getProperty("obsidian.classCache", "on");
		String instanceDir = System.getProperty("obsidian.instanceDir");
		if (mode.equals("off") || instanceDir == null) {
			return;
		}
		verify = mode.equals("verify");
		ClassFileTransformer patcher = new ClassFileTransformer() {
			@Override
			public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain pd, byte[] bytes) {
				if (!KNOT_DELEGATE.equals(name)) {
					return null;
				}
				inst.removeTransformer(this); // only needed once; an active transformer slows every class load
				try {
					byte[] out = patch(bytes);
					enabled = out != null;
					return out;
				} catch (Throwable t) {
					System.err.println("[obsidian] class cache disabled: " + t);
					return null;
				}
			}
		};
		inst.addTransformer(patcher);
		Thread loader = new Thread(() -> {
			try {
				Path dir = Path.of(instanceDir, ".obsidian", "class-cache");
				file = dir.resolve(key(Path.of(instanceDir)) + ".bin");
				if (Files.size(file) > 0) {
					index = open(file);
				}
			} catch (java.nio.file.NoSuchFileException e) {
				// no cache yet
			} catch (Throwable t) {
				problem = "unreadable, rebuilding (" + t + ")";
				index = null;
			}
			startWriter();
		}, "Obsidian class cache");
		loader.setDaemon(true);
		loader.start();
	}

	/**
	 * Renames Knot's {@code getPostMixinClassByteArray} and puts a version in front of it that asks the
	 * cache first and records what the original produced.
	 */
	private static byte[] patch(byte[] bytes) {
		ClassFile cf = ClassFile.of();
		ClassModel model = cf.parse(bytes);
		boolean found = model.methods().stream().anyMatch(m -> isTarget(m));
		boolean hasFlag = model.fields().stream().anyMatch(f -> f.fieldName().equalsString("transformInitialized"));
		if (!found || !hasFlag) {
			System.err.println("[obsidian] class cache: unknown Fabric Loader version, disabled");
			return null;
		}
		ClassDesc self = model.thisClass().asSymbol();
		ClassDesc cache = ClassDesc.of(ClassCache.class.getName());
		MethodTypeDesc getType = MethodTypeDesc.of(ConstantDescs.CD_byte.arrayType(), ConstantDescs.CD_String, ConstantDescs.CD_boolean);
		MethodTypeDesc putType = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_boolean,
				ConstantDescs.CD_byte.arrayType(), ConstantDescs.CD_boolean);
		MethodTypeDesc failedType = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Throwable);
		return cf.transformClass(model, (cb, element) -> {
			if (element instanceof MethodModel m && isTarget(m)) {
				// The original, unchanged, under a new name.
				cb.withMethod(ORIGINAL, TARGET_TYPE, m.flags().flagsMask(), mb -> m.forEach(mb::with));
				// The new front:
				//   byte[] b = ClassCache.get(name, allowFromParent); if (b != null) return b;
				//   try { b = original(name, allowFromParent); } catch (Throwable t) { ClassCache.failed(t); throw t; }
				//   ClassCache.put(name, allowFromParent, b, this.transformInitialized); return b;
				cb.withMethod(TARGET, TARGET_TYPE, m.flags().flagsMask(), mb -> mb.withCode(code -> code
						.aload(1).iload(2).invokestatic(cache, "get", getType).astore(3)
						.aload(3).ifThen(java.lang.classfile.Opcode.IFNONNULL, b -> b.aload(3).areturn())
						.trying(t -> t.aload(0).aload(1).iload(2).invokespecial(self, ORIGINAL, TARGET_TYPE).astore(3),
								c -> c.catchingAll(h -> h.dup().invokestatic(cache, "failed", failedType).athrow()))
						.aload(1).iload(2).aload(3).aload(0).getfield(self, "transformInitialized", ConstantDescs.CD_boolean)
						.invokestatic(cache, "put", putType)
						.aload(3).areturn()));
			} else {
				cb.with(element);
			}
		});
	}

	private static boolean isTarget(MethodModel m) {
		return m.methodName().equalsString(TARGET) && m.methodType().equalsString(TARGET_TYPE.descriptorString());
	}

	// ------------------------------------------------------------------ called by Knot

	/** Returns the cached bytes, or null: then Knot runs its normal path and calls {@link #put} (or {@link #failed}). */
	public static byte[] get(String name, boolean allowFromParent) {
		int[] d = depth.get();
		// Inside another class's transformation (nested), behave exactly as without the cache.
		byte[] out = d[0] > 0 ? null : lookup(name, allowFromParent);
		if (out == null) {
			d[0]++;
		}
		return out;
	}

	private static byte[] lookup(String name, boolean allowFromParent) {
		Index i = index;
		if (!ready || i == null || verify) {
			return null;
		}
		long[] e = i.entries.get(entryName(name, allowFromParent));
		if (e == null) {
			return null;
		}
		byte[] out = new byte[(int) e[1]];
		MemorySegment.copy(i.data, ValueLayout.JAVA_BYTE, e[0], out, 0, out.length);
		CRC32C crc = new CRC32C();
		crc.update(out);
		if ((int) crc.getValue() != (int) e[2]) {
			System.err.println("[obsidian] class cache damaged, switching it off");
			index = null;
			deleteQuietly();
			return null;
		}
		hits.incrementAndGet();
		return out;
	}

	public static void put(String name, boolean allowFromParent, byte[] bytes, boolean transformed) {
		// Classes loaded while another class is being transformed on this thread (Mixin loading its
		// plugins while it sets itself up) come back without mixins: never record those, and only the
		// end of an outermost load means Mixin is fully set up.
		boolean nested = --depth.get()[0] > 0;
		if (nested || !enabled || bytes == null || !transformed || name.startsWith("org.apache.logging.log4j")) {
			return;
		}
		if (!ready && !readSession()) {
			return;
		}
		ready = true;
		if (neverCache(bytes)) {
			skipped.incrementAndGet();
			return;
		}
		String key = entryName(name, allowFromParent);
		Index i = index;
		if (verify && i != null) {
			long[] e = i.entries.get(key);
			if (e != null) {
				byte[] cached = new byte[(int) e[1]];
				MemorySegment.copy(i.data, ValueLayout.JAVA_BYTE, e[0], cached, 0, cached.length);
				if (java.util.Arrays.equals(maskSessionIds(cached), maskSessionIds(bytes.clone()))) {
					hits.incrementAndGet();
				} else {
					mismatches.incrementAndGet();
					synchronized (mismatchNames) {
						if (mismatchNames.size() < 20) {
							mismatchNames.add(name);
						}
					}
				}
				return;
			}
		}
		if (i == null || !i.entries.containsKey(key)) {
			pending.put(key, bytes);
			misses.incrementAndGet();
			lastPut = System.nanoTime();
		}
	}

	/** Knot's normal path threw (e.g. a mixin failed). If cached classes were used, rebuild the cache next start. */
	public static void failed(Throwable t) {
		depth.get()[0]--;
		if (hits.get() > 0) {
			System.err.println("[obsidian] class transformation failed after using the class cache; it is rebuilt next start: " + t);
			deleteQuietly();
		}
	}

	private static String entryName(String name, boolean allowFromParent) {
		return allowFromParent ? name : name + "\u0000own";
	}

	/**
	 * Mixin names some members it adds after its session ID, a random UUID made at every start
	 * ({@code name_$md$<6 hex>$n}, {@code md<6 hex>$...}, {@code fd<6 hex>$...}), and other classes (accessor
	 * interfaces) call them by that name. Classes containing such a name of this session are never cached,
	 * so a class and the classes using its members are always made in the same session.
	 */
	private static volatile byte[][] sessionNames;

	/** Reads this start's Mixin session ID (Mixin is set up by now). False switches the cache off. */
	private static synchronized boolean readSession() {
		if (sessionNames != null) {
			return true;
		}
		try {
			Class<?> envClass = Class.forName("org.spongepowered.asm.mixin.MixinEnvironment");
			Object env = envClass.getMethod("getCurrentEnvironment").invoke(null);
			Object transformer = envClass.getMethod("getActiveTransformer").invoke(env);
			java.lang.reflect.Field pf = transformer.getClass().getDeclaredField("processor");
			pf.setAccessible(true);
			Object processor = pf.get(transformer);
			java.lang.reflect.Field sf = processor.getClass().getDeclaredField("sessionId");
			sf.setAccessible(true);
			String frag = ((String) sf.get(processor)).substring(30);
			sessionNames = new byte[][] {("_$md$" + frag + "$").getBytes(StandardCharsets.ISO_8859_1),
					("md" + frag + "$").getBytes(StandardCharsets.ISO_8859_1), ("fd" + frag + "$").getBytes(StandardCharsets.ISO_8859_1)};
			return true;
		} catch (Throwable t) {
			problem = "off: unknown Mixin version (" + t + ")";
			enabled = false;
			return false;
		}
	}

	/** Blanks UUID-shaped text (Mixin's session ID in @MixinMerged), which differs per start, for comparing. */
	static byte[] maskSessionIds(byte[] b) {
		for (int i = 0; i + 36 <= b.length; i++) {
			if (b[i + 8] == '-' && b[i + 13] == '-' && b[i + 18] == '-' && b[i + 23] == '-' && hexRun(b, i, 8)
					&& hexRun(b, i + 9, 4) && hexRun(b, i + 14, 4) && hexRun(b, i + 19, 4) && hexRun(b, i + 24, 12)) {
				java.util.Arrays.fill(b, i, i + 36, (byte) '0');
				i += 35;
			}
		}
		return b;
	}

	private static boolean hexRun(byte[] b, int from, int n) {
		for (int i = from; i < from + n; i++) {
			if (!isHex(b[i])) {
				return false;
			}
		}
		return true;
	}

	/** True for classes that use classes or names generated while transforming (they change per start). */
	static boolean neverCache(byte[] b) {
		for (byte[] p : NEVER_CACHE) {
			if (indexOf(b, p) >= 0) {
				return true;
			}
		}
		for (byte[] p : sessionNames) {
			if (indexOf(b, p) >= 0) {
				return true;
			}
		}
		// Mixin's copies of mixin inner classes: Target$Inner$<32 hex digits of a random UUID>
		for (int i = 0; i + 33 <= b.length; i++) {
			if (b[i] == '$') {
				int j = 1;
				while (j <= 32 && isHex(b[i + j])) {
					j++;
				}
				if (j == 33 && (i + 33 == b.length || !isHex(b[i + 33]))) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean isHex(byte c) {
		return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
	}

	private static int indexOf(byte[] b, byte[] p) {
		outer:
		for (int i = 0; i + p.length <= b.length; i++) {
			if (b[i] != p[0]) {
				continue;
			}
			for (int j = 1; j < p.length; j++) {
				if (b[i + j] != p[j]) {
					continue outer;
				}
			}
			return i;
		}
		return -1;
	}

	/** "hits/misses/skipped" for the start-up log. */
	public static String stats() {
		if (!enabled) {
			return "off";
		}
		String s = (verify ? "verify: " + hits.get() + " identical, " + mismatches.get() + " different " + mismatchNames
				: hits.get() + " cached, " + misses.get() + " new") + ", " + skipped.get() + " not cacheable";
		Index i = index;
		return s + (i == null ? ", building" : ", " + i.entries.size() + " in cache") + (problem == null ? "" : ", " + problem);
	}

	// ------------------------------------------------------------------ key

	/** A hash of everything that changes what Knot + Mixin produce. */
	static String key(Path instanceDir) throws Exception {
		MessageDigest md = MessageDigest.getInstance("SHA-256");
		StringBuilder meta = new StringBuilder();
		meta.append(System.getProperty("java.vm.version")).append('\n');
		describe(meta, Path.of(ClassCache.class.getProtectionDomain().getCodeSource().getLocation().toURI())); // this agent
		for (String cp : System.getProperty("java.class.path", "").split(java.io.File.pathSeparator)) {
			describe(meta, Path.of(cp));
		}
		TreeMap<String, String> props = new TreeMap<>();
		System.getProperties().forEach((k, v) -> {
			String s = k.toString();
			if (s.startsWith("fabric.") || s.startsWith("mixin.")) {
				props.put(s, v.toString());
			}
		});
		meta.append(props).append('\n');
		try (DirectoryStream<Path> mods = Files.newDirectoryStream(instanceDir.resolve("mods"))) {
			List<Path> list = new ArrayList<>();
			mods.forEach(list::add);
			list.sort(null);
			for (Path p : list) {
				describe(meta, p);
			}
		} catch (IOException e) {
			meta.append("no mods\n");
		}
		md.update(meta.toString().getBytes(StandardCharsets.UTF_8));
		// Configs decide which mixins apply (Sodium, Lithium, ...): hash their contents.
		Path config = instanceDir.resolve("config");
		if (Files.isDirectory(config)) {
			try (Stream<Path> files = Files.walk(config)) {
				for (Path p : files.filter(Files::isRegularFile).sorted().toList()) {
					if (p.getFileName().toString().equals("obsidiancore.json")) {
						continue; // Obsidian Core's own settings are read while running; no mixin depends on them
					}
					md.update(config.relativize(p).toString().getBytes(StandardCharsets.UTF_8));
					md.update(Files.readAllBytes(p));
				}
			}
		}
		return HexFormat.of().formatHex(md.digest(), 0, 12);
	}

	private static void describe(StringBuilder out, Path p) {
		try {
			BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
			out.append(p).append(' ').append(a.size()).append(' ').append(a.lastModifiedTime().toMillis()).append('\n');
		} catch (IOException e) {
			out.append(p).append(" missing\n");
		}
	}

	// ------------------------------------------------------------------ file

	/*
	 * Format: magic, entry count, then per entry: name length, name (UTF-8), data offset, data length,
	 * CRC32C; then the class data. The index is read at start; class data is read from the mapping on demand.
	 */
	private static Index open(Path f) throws IOException {
		try (FileChannel ch = FileChannel.open(f, StandardOpenOption.READ)) {
			MemorySegment seg = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size(), Arena.global());
			// Written with DataOutputStream: big-endian.
			ValueLayout.OfLong L = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
			ValueLayout.OfInt I = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
			ValueLayout.OfShort S = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
			if (seg.byteSize() < 12 || seg.get(L, 0) != MAGIC) {
				throw new IOException("not a class cache");
			}
			int count = seg.get(I, 8);
			Map<String, long[]> entries = new HashMap<>(count * 2);
			long pos = 12;
			for (int n = 0; n < count; n++) {
				int len = seg.get(S, pos) & 0xffff;
				byte[] name = new byte[len];
				MemorySegment.copy(seg, ValueLayout.JAVA_BYTE, pos + 2, name, 0, len);
				pos += 2 + len;
				long off = seg.get(L, pos);
				int size = seg.get(I, pos + 8);
				int crc = seg.get(I, pos + 12);
				pos += 16;
				if (off < 0 || size < 0 || off + size > seg.byteSize()) {
					throw new IOException("damaged class cache");
				}
				entries.put(new String(name, StandardCharsets.UTF_8), new long[] {off, size, crc});
			}
			return new Index(seg, entries);
		}
	}

	/** Saves new classes a couple of seconds after the game stops loading new ones, and when it closes. */
	private static void startWriter() {
		Thread t = new Thread(() -> {
			try {
				while (true) {
					Thread.sleep(1000);
					if (!pending.isEmpty() && System.nanoTime() - lastPut > 3_000_000_000L) {
						write();
					}
				}
			} catch (InterruptedException ignored) {
				// exiting
			}
		}, "Obsidian class cache writer");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		t.start();
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			write();
			// The game's log is closed by now: keep the numbers next to the cache for troubleshooting.
			try {
				if (file != null) {
					Files.writeString(file.resolveSibling("last-run.txt"), stats() + "\n");
				}
			} catch (IOException ignored) {
				// not important
			}
		}, "Obsidian class cache save"));
	}

	private static synchronized void write() {
		if (!enabled || verify || file == null || pending.isEmpty()) {
			return;
		}
		Map<String, byte[]> add = new HashMap<>(pending);
		Index old = index;
		TreeMap<String, Object> all = new TreeMap<>();
		if (old != null) {
			old.entries.forEach(all::put);
		}
		all.putAll(add);
		Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		try {
			Files.createDirectories(file.getParent());
			long dataStart = 12;
			for (String name : all.keySet()) {
				dataStart += 2 + name.getBytes(StandardCharsets.UTF_8).length + 16;
			}
			try (OutputStream os = Files.newOutputStream(tmp);
					DataOutputStream out = new DataOutputStream(new BufferedOutputStream(os, 1 << 16))) {
				out.writeLong(MAGIC);
				out.writeInt(all.size());
				long off = dataStart;
				CRC32C crc = new CRC32C();
				for (Map.Entry<String, Object> e : all.entrySet()) {
					byte[] name = e.getKey().getBytes(StandardCharsets.UTF_8);
					int size;
					int sum;
					if (e.getValue() instanceof byte[] b) {
						size = b.length;
						crc.reset();
						crc.update(b);
						sum = (int) crc.getValue();
					} else {
						long[] o = (long[]) e.getValue();
						size = (int) o[1];
						sum = (int) o[2];
					}
					out.writeShort(name.length);
					out.write(name);
					out.writeLong(off);
					out.writeInt(size);
					out.writeInt(sum);
					off += size;
				}
				for (Object v : all.values()) {
					if (v instanceof byte[] b) {
						out.write(b);
					} else {
						long[] o = (long[]) v;
						out.write(old.data.asSlice(o[0], o[1]).toArray(ValueLayout.JAVA_BYTE));
					}
				}
			}
			Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			index = open(file);
			add.forEach(pending::remove);
			// Caches for other mod/config combinations are useless now.
			try (DirectoryStream<Path> others = Files.newDirectoryStream(file.getParent(), "*.bin")) {
				for (Path p : others) {
					if (!p.equals(file)) {
						Files.deleteIfExists(p);
					}
				}
			}
		} catch (IOException e) {
			problem = "not saved (" + e + ")";
			try {
				Files.deleteIfExists(tmp);
			} catch (IOException ignored) {
				// nothing else to do
			}
		}
	}

	private static void deleteQuietly() {
		enabled = false;
		try {
			if (file != null) {
				Files.deleteIfExists(file);
			}
		} catch (IOException ignored) {
			// next start rebuilds it anyway if the key changed
		}
	}
}
