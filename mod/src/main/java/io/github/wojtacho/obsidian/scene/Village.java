package io.github.wojtacho.obsidian.scene;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * The menu's village: plain data, 64x32x64 blocks, built by this code. No world, no chunks, no server.
 * Block pictures are taken from the running game's resources (so resource packs apply).
 */
final class Village {
	static final int X = 64, Y = 32, Z = 64, GROUND = 5;

	/** A light that can be clicked on and off. */
	static final class Lamp {
		final int x, y, z;
		final float strength;
		boolean on = true;
		float level = 1;

		Lamp(int x, int y, int z, float strength) {
			this.x = x;
			this.y = y;
			this.z = z;
			this.strength = strength;
		}
	}

	// shapes, as in village.fsh
	private static final int CUBE = 0, STAIR_PX = 2, STAIR_NX = 3, STAIR_PZ = 4, STAIR_NZ = 5, POST = 6, LANTERN = 7, CROSS = 8, LAYER = 9, PATH = 10,
			PANE_Z = 11, PANE_X = 12, SLAB = 1;
	// special tints
	private static final int NEEDLES = 1, FERN = 2, LAMP = 3;

	private final List<String> tiles = new ArrayList<>();
	private final List<int[]> table = new ArrayList<>(); // top, side, bottom, shape, glow, reflection, snow, tint
	private final byte[] grid = new byte[X * Y * Z];
	private final int[] ground = new int[X * Z];
	private final boolean[] walk = new boolean[X * Z];
	final List<Lamp> lamps = new ArrayList<>();
	final int monumentX = 32, monumentZ = 39;

	private final int snow, dirt, stone, ice, path, planks, log, strip, cobble, leaves, fern, pane1, pane2, doorB1, doorT1, doorB2, doorT2, lantern, post,
			slab, hay, bricks, obsidian, crying, cluster, layer, bush, barrel;
	private final int[] stairs = new int[4];

	Village() {
		table.add(new int[8]); // air
		snow = add("snow", "grass_block_snow", "dirt", CUBE);
		dirt = add("dirt", "dirt", "dirt", CUBE);
		stone = add("stone", "stone", "stone", CUBE);
		ice = add("packed_ice", "packed_ice", "packed_ice", CUBE, 0, 190, 0, 0);
		path = add("dirt_path_top", "dirt_path_side", "dirt", PATH);
		planks = add("spruce_planks", "spruce_planks", "spruce_planks", CUBE);
		log = add("spruce_log_top", "spruce_log", "spruce_log_top", CUBE);
		strip = add("stripped_spruce_log_top", "stripped_spruce_log", "stripped_spruce_log_top", CUBE);
		cobble = add("cobblestone", "cobblestone", "cobblestone", CUBE, 0, 0, 1, 0);
		leaves = add("spruce_leaves", "spruce_leaves", "spruce_leaves", CUBE, 0, 0, 1, NEEDLES);
		fern = add("fern", "fern", "fern", CROSS, 0, 0, 0, FERN);
		pane1 = add("+window", "+window", "+window", PANE_Z, 255, 0, 0, LAMP);
		pane2 = add("+window", "+window", "+window", PANE_X, 255, 0, 0, LAMP);
		doorB1 = add("spruce_door_bottom", "spruce_door_bottom", "spruce_door_bottom", PANE_Z);
		doorT1 = add("spruce_door_top", "spruce_door_top", "spruce_door_top", PANE_Z);
		doorB2 = add("spruce_door_bottom", "spruce_door_bottom", "spruce_door_bottom", PANE_X);
		doorT2 = add("spruce_door_top", "spruce_door_top", "spruce_door_top", PANE_X);
		lantern = add("lantern", "lantern", "lantern", LANTERN, 255, 0, 0, LAMP);
		post = add("spruce_planks", "spruce_planks", "spruce_planks", POST);
		slab = add("spruce_planks", "spruce_planks", "spruce_planks", SLAB, 0, 0, 1, 0);
		hay = add("hay_block_top", "hay_block_side", "hay_block_top", CUBE, 0, 0, 1, 0);
		bricks = add("stone_bricks", "stone_bricks", "stone_bricks", CUBE, 0, 0, 1, 0);
		obsidian = add("obsidian", "obsidian", "obsidian", CUBE, 40, 60, 0, 0);
		crying = add("crying_obsidian", "crying_obsidian", "crying_obsidian", CUBE, 255, 60, 0, 0);
		cluster = add("amethyst_cluster", "amethyst_cluster", "amethyst_cluster", CROSS, 160, 0, 0, 0);
		layer = add("snow", "snow", "snow", LAYER);
		bush = add("sweet_berry_bush_stage3", "sweet_berry_bush_stage3", "sweet_berry_bush_stage3", CROSS);
		barrel = add("barrel_top", "barrel_side", "barrel_bottom", CUBE, 0, 0, 1, 0);
		for (int i = 0; i < 4; i++) {
			stairs[i] = add("spruce_planks", "spruce_planks", "spruce_planks", STAIR_PX + i, 0, 0, 1, 0);
		}
		build();
	}

	private int add(String top, String side, String bottom, int shape, int... more) {
		int[] r = {tile(top), tile(side), tile(bottom), shape, 0, 0, 0, 0};
		System.arraycopy(more, 0, r, 4, more.length);
		table.add(r);
		return table.size() - 1;
	}

	private int tile(String name) {
		int i = tiles.indexOf(name);
		if (i < 0) {
			tiles.add(name);
			i = tiles.size() - 1;
		}
		return i;
	}

	// ------------------------------------------------------------------ building

	static boolean inside(int x, int y, int z) {
		return x >= 0 && y >= 0 && z >= 0 && x < X && y < Y && z < Z;
	}

	int get(int x, int y, int z) {
		return inside(x, y, z) ? grid[(y * Z + z) * X + x] & 255 : 0;
	}

	private void set(int x, int y, int z, int id) {
		if (inside(x, y, z)) {
			grid[(y * Z + z) * X + x] = (byte) id;
		}
	}

	int groundAt(int x, int z) {
		return x < 0 || z < 0 || x >= X || z >= Z ? GROUND : ground[z * X + x];
	}

	private void build() {
		Random r = new Random(263);
		for (int z = 0; z < Z; z++) {
			for (int x = 0; x < X; x++) {
				double d = Math.hypot(x - 31.5, z - 31.5);
				double bumps = Math.sin(x * 0.31 + 1) * Math.cos(z * 0.27) + Math.sin((x + z) * 0.17);
				int h = GROUND + (int) Math.round(Math.max(0, d - 22) * 0.34 + Math.max(0, d - 18) * 0.10 * Math.max(0, bumps));
				h = Math.min(h, 13);
				ground[z * X + x] = h;
				for (int y = 0; y < h; y++) {
					set(x, y, z, y == h - 1 ? snow : y > h - 4 ? dirt : stone);
				}
			}
		}
		// frozen pond
		for (int z = 38; z < 54; z++) {
			for (int x = 10; x < 25; x++) {
				double d = Math.hypot((x - 17.5) / 6.6, (z - 45.5) / 5.6) + 0.10 * Math.sin(x * 1.3) + 0.08 * Math.cos(z * 1.7);
				if (d < 1) {
					flat(x, z);
					set(x, GROUND - 1, z, ice);
				}
			}
		}
		// paths: a ring around the monument and four ways out
		for (int z = 8; z < 58; z++) {
			for (int x = 8; x < 58; x++) {
				double d = Math.hypot(x - monumentX, z - monumentZ);
				boolean way = Math.abs(x - 32 - Math.round(1.6 * Math.sin(z * 0.28))) <= 1 && z < monumentZ - 4 && z > 10
						|| Math.abs(z - 27 - Math.round(1.3 * Math.sin(x * 0.3))) <= 1 && x > 14 && x < 50 || d > 4.3 && d < 6.6;
				if (way && ground[z * X + x] <= GROUND && get(x, GROUND - 1, z) == snow && r.nextInt(9) > 0) {
					set(x, GROUND - 1, z, path);
				}
			}
		}
		house(38, 17, 8, 7, true, 0);
		house(16, 17, 7, 8, false, 1);
		house(42, 32, 7, 9, false, 0);
		house(18, 30, 8, 6, true, 1);
		house(27, 9, 7, 6, true, 1);
		monument();

		lampPost(29, 24, 1, 0);
		lampPost(36, 30, -1, 0);
		lampPost(27, 34, 1, 0);
		lampPost(38, 43, -1, 0);
		lampPost(25, 47, -1, 0);
		lampPost(48, 28, -1, 0);

		for (int i = 0, n = 0; i < 900 && n < 64; i++) {
			int x = 2 + r.nextInt(60), z = 2 + r.nextInt(60);
			double d = Math.hypot(x - 31.5, z - 31.5);
			if ((d > 23 || d > 19 && r.nextInt(7) == 0) && clear(x, z, d > 26 ? 2 : 3)) {
				tree(x, z, 5 + r.nextInt(5));
				n++;
			}
		}
		for (int i = 0; i < 130; i++) {
			int x = 6 + r.nextInt(52), z = 6 + r.nextInt(52), g = groundAt(x, z);
			if (get(x, g - 1, z) == snow && get(x, g, z) == 0) {
				int k = r.nextInt(10);
				set(x, g, z, k < 5 ? fern : k < 6 ? bush : layer);
			}
		}
		for (int[] b : new int[][] {{37, 24, 0}, {36, 24, 1}, {26, 29, 0}, {41, 40, 0}, {41, 41, 1}, {24, 23, 1}}) {
			if (get(b[0], GROUND, b[1]) == 0 || get(b[0], GROUND, b[1]) == layer || get(b[0], GROUND, b[1]) == fern) {
				set(b[0], GROUND, b[1], b[2] == 0 ? hay : barrel);
			}
		}
		for (int z = 0; z < Z; z++) {
			for (int x = 0; x < X; x++) {
				int g = groundAt(x, z);
				walk[z * X + x] = x > 3 && z > 3 && x < X - 4 && z < Z - 4 && g < GROUND + 4 && passable(get(x, g, z)) && passable(get(x, g + 1, z));
			}
		}
	}

	private boolean passable(int id) {
		return id == 0 || id == fern || id == layer || id == bush;
	}

	private void flat(int x, int z) {
		for (int y = GROUND; y < Y; y++) {
			set(x, y, z, 0);
		}
		set(x, GROUND - 1, z, snow);
		ground[z * X + x] = GROUND;
	}

	private boolean clear(int x, int z, int radius) {
		for (int dz = -radius; dz <= radius; dz++) {
			for (int dx = -radius; dx <= radius; dx++) {
				int g = groundAt(x + dx, z + dz);
				if (get(x + dx, g, z + dz) != 0 || get(x + dx, g + 1, z + dz) != 0 || get(x + dx, g - 1, z + dz) != snow) {
					return false;
				}
			}
		}
		return true;
	}

	private void tree(int x, int z, int trunk) {
		int g = groundAt(x, z);
		for (int y = 0; y < trunk; y++) {
			set(x, g + y, z, log);
		}
		int radius = 0;
		for (int y = trunk; y >= 2; y--) {
			int rad = y == trunk ? 0 : Math.min(2, (trunk - y) % 2 == 1 ? 1 + (trunk - y) / 4 : (trunk - y) / 3);
			radius = Math.max(radius, rad);
			for (int dz = -rad; dz <= rad; dz++) {
				for (int dx = -rad; dx <= rad; dx++) {
					if ((Math.abs(dx) < rad || Math.abs(dz) < rad || rad == 0) && get(x + dx, g + y, z + dz) == 0) {
						set(x + dx, g + y, z + dz, leaves);
					}
				}
			}
		}
		set(x, g + trunk, z, leaves);
	}

	/** A spruce house. alongX: the roof ridge runs along x; doorEnd picks which long side has the door. */
	private void house(int x0, int z0, int w, int d, boolean alongX, int doorEnd) {
		for (int z = z0 - 1; z <= z0 + d; z++) {
			for (int x = x0 - 1; x <= x0 + w; x++) {
				flat(x, z);
			}
		}
		int top = GROUND + 4;
		for (int z = z0; z < z0 + d; z++) {
			for (int x = x0; x < x0 + w; x++) {
				boolean ex = x == x0 || x == x0 + w - 1, ez = z == z0 || z == z0 + d - 1;
				set(x, GROUND - 1, z, planks);
				if (ex || ez) {
					for (int y = GROUND; y < top; y++) {
						set(x, y, z, ex && ez ? log : y == GROUND ? cobble : planks);
					}
				}
			}
		}
		// roof, in (length, across) coordinates
		int len = alongX ? w : d, across = alongX ? d : w;
		for (int i = 0; i <= (across + 1) / 2; i++) {
			int y = top - 1 + i;
			for (int l = -1; l <= len; l++) {
				int a = -1 + i, b = across - i;
				if (a < b) {
					put(x0, z0, alongX, l, y, a, alongX ? stairs[2] : stairs[0]);
					put(x0, z0, alongX, l, y, b, alongX ? stairs[3] : stairs[1]);
				} else if (a == b) {
					put(x0, z0, alongX, l, y, a, slab);
				}
			}
			for (int c = i; c < across - i; c++) { // gable ends
				put(x0, z0, alongX, 0, y, c, i > 0 && c == across / 2 && i == 1 ? planks : planks);
				put(x0, z0, alongX, len - 1, y, c, planks);
			}
		}
		// windows on the long sides, door on one of them
		int side = doorEnd == 0 ? 0 : across - 1, other = across - 1 - side, mid = len / 2;
		for (int s : new int[] {side, other}) {
			for (int l : new int[] {1, len - 2}) {
				put(x0, z0, alongX, l == 1 ? 2 : len - 3, GROUND + 2, s, alongX ? pane1 : pane2);
				if (l == 1 == (s == side)) {
					int gl = l == 1 ? 2 : len - 3;
					lamps.add(new Lamp(alongX ? x0 + gl : x0 + s, GROUND + 2, alongX ? z0 + s : z0 + gl, 0.75f));
				}
			}
		}
		put(x0, z0, alongX, mid, GROUND, side, alongX ? doorB1 : doorB2);
		put(x0, z0, alongX, mid, GROUND + 1, side, alongX ? doorT1 : doorT2);
		// chimney
		for (int y = top; y < top + across / 2 + 2; y++) {
			put(x0, z0, alongX, len - 2, y, across / 2 + 1, cobble);
		}
	}

	private void put(int x0, int z0, boolean alongX, int l, int y, int a, int id) {
		set(alongX ? x0 + l : x0 + a, y, alongX ? z0 + a : z0 + l, id);
	}

	private void lampPost(int x, int z, int dx, int dz) {
		int g = groundAt(x, z);
		for (int y = 0; y < 4; y++) {
			set(x, g + y, z, post);
		}
		set(x, g + 4, z, slab);
		set(x + dx, g + 4, z + dz, slab);
		set(x + dx, g + 3, z + dz, lantern);
		lamps.add(new Lamp(x + dx, g + 3, z + dz, 1.15f));
	}

	/** The obsidian crystal from the client's logo. */
	private void monument() {
		int cx = monumentX, cz = monumentZ;
		for (int dz = -3; dz <= 3; dz++) {
			for (int dx = -3; dx <= 3; dx++) {
				flat(cx + dx, cz + dz);
				if (Math.abs(dx) + Math.abs(dz) < 6) {
					set(cx + dx, GROUND - 1, cz + dz, bricks);
				}
				if (Math.abs(dx) < 3 && Math.abs(dz) < 3) {
					set(cx + dx, GROUND, cz + dz, Math.abs(dx) == 2 && Math.abs(dz) == 2 ? slab : bricks);
				}
			}
		}
		int[] radius = {1, 1, 2, 2, 2, 1, 1, 0, 0};
		for (int i = 0; i < radius.length; i++) {
			int rad = radius[i];
			for (int dz = -rad; dz <= rad; dz++) {
				for (int dx = -rad; dx <= rad; dx++) {
					if (Math.abs(dx) + Math.abs(dz) <= rad) {
						set(cx + dx, GROUND + 1 + i, cz + dz, (dx * 3 + dz * 5 + i * 7 & 3) == 0 || i >= 7 ? crying : obsidian);
					}
				}
			}
		}
		for (int[] c : new int[][] {{2, 0}, {-2, 0}, {0, 2}, {0, -2}}) {
			set(cx + c[0], GROUND + 1, cz + c[1], cluster);
		}
	}

	// ------------------------------------------------------------------ for the simulation

	boolean walkable(int x, int z) {
		return x >= 0 && z >= 0 && x < X && z < Z && walk[z * X + x];
	}

	float floorAt(double x, double z) {
		int ix = (int) Math.floor(x), iz = (int) Math.floor(z), g = groundAt(ix, iz);
		return get(ix, g - 1, iz) == path ? g - 0.0625f : g;
	}

	boolean isLampBlock(int id) {
		return id == lantern || id == pane1 || id == pane2;
	}

	boolean isCrystal(int x, int y, int z) {
		int id = get(x, y, z);
		return id == crying || id == obsidian || id == cluster;
	}

	boolean seeThrough(int id) {
		return id == 0 || id == fern || id == layer || id == bush;
	}

	Lamp lampNear(int x, int y, int z) {
		Lamp best = null;
		int bd = 12;
		for (Lamp l : lamps) {
			int d = Math.abs(l.x - x) + Math.abs(l.y - y) + Math.abs(l.z - z);
			if (d < bd) {
				bd = d;
				best = l;
			}
		}
		return best;
	}

	/** Shortest way over walkable ground (steps of one block up or down), as few straight lines; empty when there is none. */
	List<double[]> route(double sx, double sz, int tx, int tz) {
		int fx = (int) Math.floor(sx), fz = (int) Math.floor(sz);
		if (!walkable(tx, tz) || !walkable(fx, fz) || fx == tx && fz == tz) {
			return List.of();
		}
		int start = fz * X + fx, goal = tz * X + tx;
		int[] from = new int[X * Z];
		double[] cost = new double[X * Z];
		java.util.Arrays.fill(from, -1);
		java.util.Arrays.fill(cost, Double.MAX_VALUE);
		var open = new java.util.PriorityQueue<double[]>((p, q) -> Double.compare(p[0], q[0]));
		cost[start] = 0;
		from[start] = start;
		open.add(new double[] {0, start});
		int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
		while (!open.isEmpty()) {
			double[] top = open.poll();
			int c = (int) top[1], x = c % X, z = c / X;
			if (c == goal) {
				break;
			}
			for (int[] d : dirs) {
				int nx = x + d[0], nz = z + d[1];
				if (!walkable(nx, nz) || Math.abs(groundAt(nx, nz) - groundAt(x, z)) > 1
						|| d[0] != 0 && d[1] != 0 && (!walkable(x + d[0], z) || !walkable(x, z + d[1]))) {
					continue;
				}
				int n = nz * X + nx;
				double k = cost[c] + (d[0] != 0 && d[1] != 0 ? Math.sqrt(2) : 1);
				if (k < cost[n] - 1e-9) {
					cost[n] = k;
					from[n] = c;
					open.add(new double[] {k + Math.hypot(nx - tx, nz - tz), n});
				}
			}
		}
		if (from[goal] < 0) {
			return List.of();
		}
		List<double[]> cells = new ArrayList<>();
		for (int c = goal; c != start; c = from[c]) {
			cells.add(new double[] {c % X + 0.5, c / X + 0.5});
		}
		Collections.reverse(cells);
		// Skip every corner that can be cut without touching anything.
		List<double[]> way = new ArrayList<>();
		double[] at = {sx, sz};
		for (int i = 0; i < cells.size(); ) {
			int j = cells.size() - 1;
			while (j > i && !free(at, cells.get(j))) {
				j--;
			}
			way.add(cells.get(j));
			at = cells.get(j);
			i = j + 1;
		}
		return way;
	}

	/** Someone (0.6 wide) can walk straight from a to b. */
	private boolean free(double[] a, double[] b) {
		double d = Math.hypot(b[0] - a[0], b[1] - a[1]);
		int steps = (int) Math.ceil(d / 0.15), last = groundAt((int) a[0], (int) a[1]);
		for (int i = 0; i <= steps; i++) {
			double x = a[0] + (b[0] - a[0]) * i / steps, z = a[1] + (b[1] - a[1]) * i / steps;
			for (int c = 0; c < 4; c++) {
				if (!walkable((int) Math.floor(x + ((c & 1) == 0 ? -0.3 : 0.3)), (int) Math.floor(z + (c < 2 ? -0.3 : 0.3)))) {
					return false;
				}
			}
			int g = groundAt((int) x, (int) z);
			if (Math.abs(g - last) > 1) {
				return false;
			}
			last = g;
		}
		return true;
	}

	// ------------------------------------------------------------------ pictures for the shader

	NativeImage voxelImage() {
		NativeImage img = new NativeImage(512, 258, true);
		for (int y = 0; y < Y; y++) {
			for (int z = 0; z < Z; z++) {
				for (int x = 0; x < X; x++) {
					img.setPixel(x + (y & 7) * 64, z + (y >> 3) * 64, 0xFF000000 | get(x, y, z) << 16);
				}
			}
		}
		for (int id = 0; id < table.size(); id++) {
			int[] t = table.get(id);
			img.setPixel(id, 256, t[3] << 24 | t[0] << 16 | t[1] << 8 | t[2]);
			img.setPixel(id, 257, t[7] << 24 | t[4] << 16 | t[5] << 8 | t[6]);
		}
		return img;
	}

	NativeImage tileImage(ResourceManager resources) {
		NativeImage img = new NativeImage(256, 16 * ((tiles.size() + 15) / 16), true);
		for (int i = 0; i < tiles.size(); i++) {
			int ox = (i % 16) * 16, oy = (i / 16) * 16;
			String name = tiles.get(i);
			boolean window = name.equals("+window");
			try (NativeImage src = read(resources, "textures/block/" + (window ? "glass" : name) + ".png")) {
				int s = src.getWidth(); // animations stack frames downwards: the first one is on top
				for (int y = 0; y < 16; y++) {
					for (int x = 0; x < 16; x++) {
						int p = src.getPixel(x * s / 16, Math.min(src.getHeight() - 1, y * s / 16));
						if (window) {
							boolean bar = x == 7 || x == 8 || y == 7 || y == 8 || x == 0 || x == 15 || y == 0 || y == 15;
							int glow = 200 + (x * 7 + y * 5) % 40;
							p = bar ? 0xFF3A2815 : (p >>> 24) > 128 ? 0xFFFFE2B0 : 0xFF000000 | Math.min(255, glow + 15) << 16 | (glow - 40) << 8 | 96;
						}
						img.setPixel(ox + x, oy + y, p);
					}
				}
			} catch (Exception e) {
				for (int k = 0; k < 256; k++) {
					img.setPixel(ox + k % 16, oy + k / 16, 0xFF808088);
				}
			}
		}
		return img;
	}

	NativeImage villagerImage(ResourceManager resources) {
		NativeImage img = new NativeImage(64, 64, true);
		for (String part : new String[] {"villager", "type/snow", "profession/farmer"}) {
			try (NativeImage src = read(resources, "textures/entity/villager/" + part + ".png")) {
				for (int y = 0; y < 64; y++) {
					for (int x = 0; x < 64; x++) {
						int p = src.getPixel(x * src.getWidth() / 64, y * src.getHeight() / 64);
						if ((p >>> 24) > 100) {
							img.setPixel(x, y, p | 0xFF000000);
						}
					}
				}
			} catch (Exception ignored) {
				// a missing layer just isn't drawn
			}
		}
		return img;
	}

	private static NativeImage read(ResourceManager resources, String path) throws Exception {
		try (InputStream in = resources.open(Identifier.withDefaultNamespace(path))) {
			return NativeImage.read(in);
		}
	}
}
