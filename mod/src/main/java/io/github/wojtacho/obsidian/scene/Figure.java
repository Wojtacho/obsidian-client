package io.github.wojtacho.obsidian.scene;

import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** The player or a villager in the menu's village: walks, looks around, jumps. Made of boxes, like the game's models. */
final class Figure {
	private static final float PX = 0.9375f / 16;

	final boolean villager;
	double x, y, z;
	float yaw, headYaw, headPitch, swing, swingAmount, velocity;
	boolean airborne;
	private final Deque<double[]> way = new ArrayDeque<>();
	float wait, blocked;
	private float speed;

	Figure(boolean villager, double x, double z, float yaw) {
		this.villager = villager;
		this.x = x;
		this.z = z;
		this.yaw = yaw;
	}

	boolean walking() {
		return !way.isEmpty();
	}

	void go(List<double[]> route) {
		way.clear();
		way.addAll(route);
	}

	void jump() {
		if (!airborne) {
			airborne = true;
			velocity = 7.2f;
		}
	}

	void update(Village v, float dt, float lookYaw, float lookPitch, boolean stop) {
		float top = villager ? 1.35f : 3.6f, moved = 0;
		boolean going = !way.isEmpty() && !stop;
		speed += ((going ? top : 0) - speed) * Math.min(1, dt * 7);
		if (going) {
			double[] t = way.peek();
			double dx = t[0] - x, dz = t[1] - z, d = Math.hypot(dx, dz);
			float step = speed * dt;
			if (d <= step) {
				x = t[0];
				z = t[1];
				way.poll();
			} else {
				x += dx / d * step;
				z += dz / d * step;
			}
			moved = speed;
			if (d > 0.02) {
				yaw += wrap((float) Math.atan2(dx, dz) - yaw) * Math.min(1, dt * 7);
			}
			lookYaw = yaw;
			lookPitch = 0;
		}
		float floor = v.floorAt(x, z);
		if (airborne) {
			velocity -= 24 * dt;
			y += velocity * dt;
			if (y <= floor && velocity < 0) {
				airborne = false;
			}
		}
		if (!airborne) {
			y += (floor - y) * Math.min(1, dt * 14);
		}
		swing += moved * dt * 2.6f;
		swingAmount += (moved / top - swingAmount) * Math.min(1, dt * 8);
		float want = Math.max(-1.1f, Math.min(1.1f, wrap(lookYaw - yaw)));
		headYaw += (want - headYaw) * Math.min(1, dt * 7);
		headPitch += (lookPitch - headPitch) * Math.min(1, dt * 7);
	}

	static float wrap(float a) {
		a %= (float) (Math.PI * 2);
		return a > Math.PI ? a - (float) Math.PI * 2 : a < -Math.PI ? a + (float) Math.PI * 2 : a;
	}

	private float[] out;
	private int at;

	/** Writes 12 (player) or 9 (villager) parts of 24 floats each: see village.fsh. */
	int write(float[] target, int offset, boolean slim, float time) {
		out = target;
		at = offset;
		float s = (float) Math.sin(swing) * swingAmount, breathe = (float) Math.sin(time * 1.6) * 0.04f;
		if (villager) {
			part(0, 24, 0, headPitch, headYaw, 0, -4, 0, -4, 8, 10, 8, 0, 0, 0.0f);
			part(0, 24, 0, headPitch, headYaw, 0, -1, -1, 4, 2, 4, 2, 24, 0, 0.01f);
			part(0, 12, 0, 0, 0, 0, -4, 0, -3, 8, 12, 6, 16, 20, 0.0f);
			part(0, 12, 0, 0, 0, 0, -4, -8, -3, 8, 20, 6, 0, 38, 0.5f);
			part(0, 22, 1, -0.75f, 0, 0, -8, -6, -2, 4, 8, 4, 44, 22, 0.0f);
			part(0, 22, 1, -0.75f, 0, 0, 4, -6, -2, 4, 8, 4, 44, 22, 0.0f);
			part(0, 22, 1, -0.75f, 0, 0, -4, -6, -2, 8, 4, 4, 40, 38, 0.0f);
			part(-2, 12, 0, -s * 0.28f, 0, 0, -2, -12, -2, 4, 12, 4, 0, 22, 0.0f);
			part(2, 12, 0, s * 0.28f, 0, 0, -2, -12, -2, 4, 12, 4, 0, 22, 0.01f);
			return at;
		}
		int aw = slim ? 3 : 4;
		float air = airborne ? 0.5f : 0;
		for (int l = 0; l < 2; l++) { // skin, then its outer layer
			float in = l == 0 ? 0 : 0.25f;
			part(0, 24, 0, headPitch, headYaw, 0, -4, 0, -4, 8, 8, 8, l * 32, 0, l == 0 ? 0 : 0.5f);
			part(0, 12, 0, 0, 0, 0, -4, 0, -2, 8, 12, 4, 16, 16 + l * 16, in);
			part(-5, 22, 0, s * 0.75f - air, 0, -0.04f - breathe - air * 0.8f, 1 - aw, -10, -2, aw, 12, 4, 40, 16 + l * 16, in);
			part(5, 22, 0, -s * 0.75f - air, 0, 0.04f + breathe + air * 0.8f, -1, -10, -2, aw, 12, 4, l == 0 ? 32 : 48, 48, in);
			part(-2, 12, 0, -s * 0.8f, 0, 0, -2, -12, -2, 4, 12, 4, 0, 16 + l * 16, in - 0.01f);
			part(2, 12, 0, s * 0.8f, 0, 0, -2, -12, -2, 4, 12, 4, l == 0 ? 16 : 0, 48, in + 0.01f);
		}
		return at;
	}

	private void part(float px, float py, float pz, float rx, float ry, float rz, float x0, float y0, float z0, float w, float h, float d, float u, float vv, float inflate) {
		Matrix4f m = new Matrix4f().translate((float) x, (float) y, (float) z).rotateY(yaw).scale(PX).translate(px, py, pz).rotateY(ry).rotateX(rx).rotateZ(rz).invert();
		Vector4f r = new Vector4f();
		for (int i = 0; i < 3; i++) {
			m.getRow(i, r);
			put(r.x, r.y, r.z, r.w);
		}
		put(x0 - inflate, y0 - inflate, z0 - inflate, u);
		put(x0 + w + inflate, y0 + h + inflate, z0 + d + inflate, vv);
		put(w, h, d, 0);
	}

	private void put(float a, float b, float c, float d) {
		out[at++] = a;
		out[at++] = b;
		out[at++] = c;
		out[at++] = d;
	}
}
