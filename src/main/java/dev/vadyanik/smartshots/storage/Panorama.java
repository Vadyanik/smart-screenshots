package dev.vadyanik.smartshots.storage;

import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.IntStream;

/**
 * 360° panoramas: six 90° cube faces stitched into one equirectangular image (2:1), and
 * perspective views rendered back out of it (viewer, thumbnails, "save this view as a shot").
 *
 * <p>Pure math on {@code int[]} ABGR pixels (NativeImage layout), no GL; safe on any thread.
 *
 * <p>Frame: x = right, y = up, z = forward of the camera at capture time, level (pitch 0). Longitude
 * 0 (image center) is the player's yaw at capture time and grows to the right; latitude grows up.
 * View yaw/pitch below are relative to that frame and use Minecraft's conventions (yaw + turns
 * right, pitch + looks down), so the view the player had is {@code yaw 0, pitch meta.pitch}.
 */
public final class Panorama {
	/** Stored in {@link ShotMeta#panorama} of panorama shots; null on normal shots. */
	public static class Info {
		/** Vertical FOV the player had at capture time (the "normal" view of this panorama). */
		public float fov = 70;
		/** Window size at capture time (aspect of the normal view). */
		public int viewWidth = 1920;
		public int viewHeight = 1080;
		/**
		 * Minecraft yaw the panorama is centered on. Panoramas attached to a normal shot are taken a
		 * moment after it, so this can differ a little from the shot's own yaw. Null on old shots.
		 */
		public Float yaw;
		/** Attached panoramas: their own edits ({@link EditOp#v} views), like {@link ShotMeta#edits}. */
		public java.util.List<EditOp> edits;
		/** Attached panoramas: outlined mask keys, like {@link ShotMeta#highlights}. */
		public java.util.List<String> highlights;
		/**
		 * Attached panoramas: what the scene analysis and the mask found all around (players, mobs,
		 * signs...), so the viewer can list and outline them. Null when not analyzed.
		 */
		public ShotMeta scene;
	}

	/** Where the panorama attached to a normal shot lives: {@code .smartshots/<name>.360.png}. */
	public static Path sidecar(Path shot) {
		return ShotMask.dataDir(shot).resolve(shot.getFileName().toString() + ".360.png");
	}

	public static boolean hasAttached(ShotMeta meta) {
		return meta != null && meta.attachedPanorama != null;
	}

	public static final String TAG = "panorama";
	/** Equirectangular widths offered in the settings. */
	public static final int[] WIDTHS = {2048, 4096, 6144, 8192};
	public static final float MIN_FOV = 20;
	public static final float MAX_FOV = 130;

	/** Cube faces in the order {@code capture.PanoramaCapture} renders them. */
	public static final int FRONT = 0;
	public static final int RIGHT = 1;
	public static final int BACK = 2;
	public static final int LEFT = 3;
	public static final int UP = 4;
	public static final int DOWN = 5;

	private Panorama() {
	}

	public static boolean is(ShotMeta meta) {
		return meta != null && meta.panorama != null;
	}

	/** Panorama files end in {@code _360.png} (or {@code _360_2.png}...): cheap to tell without metadata. */
	public static boolean isFile(Path file) {
		String n = file.getFileName().toString().toLowerCase(Locale.ROOT);
		return n.matches(".*_360(_\\d+)?\\.png");
	}

	// ------------------------------------------------------------------ cube -> equirect

	/**
	 * Stitches six square faces ({@code size x size}, top row first) into a {@code w x h}
	 * equirectangular image. Bilinear inside each face.
	 */
	public static int[] equirect(int[][] faces, int size, int w, int h) {
		int[] out = new int[w * h];
		IntStream.range(0, h).parallel().forEach(y -> {
			double lat = (0.5 - (y + 0.5) / h) * Math.PI;
			double cl = Math.cos(lat);
			double dy = Math.sin(lat);
			int row = y * w;
			for (int x = 0; x < w; x++) {
				double lon = ((x + 0.5) / w - 0.5) * 2 * Math.PI;
				double dx = cl * Math.sin(lon);
				double dz = cl * Math.cos(lon);
				out[row + x] = sampleCube(faces, size, dx, dy, dz);
			}
		});
		return out;
	}

	/**
	 * Nearest pixel of the cube faces ({@code size x size}, order as {@link #FRONT}...) in direction
	 * {@code dx, dy, dz}: {@code face * size * size + y * size + x}.
	 */
	public static int cubeIndex(int size, double dx, double dy, double dz) {
		double[] fuv = cubeUv(dx, dy, dz);
		int x = (int) Math.floor((fuv[1] + 1) * 0.5 * size);
		int y = (int) Math.floor((1 - fuv[2]) * 0.5 * size);
		x = Math.max(0, Math.min(size - 1, x));
		y = Math.max(0, Math.min(size - 1, y));
		return (int) fuv[0] * size * size + y * size + x;
	}

	/** {face, u, v} (u, v in -1..1, v up) of a direction. */
	private static double[] cubeUv(double dx, double dy, double dz) {
		double ax = Math.abs(dx);
		double ay = Math.abs(dy);
		double az = Math.abs(dz);
		if (az >= ax && az >= ay) {
			return dz > 0 ? new double[]{FRONT, dx / dz, dy / dz} : new double[]{BACK, dx / dz, -dy / dz};
		} else if (ax >= ay) {
			return dx > 0 ? new double[]{RIGHT, -dz / dx, dy / dx} : new double[]{LEFT, -dz / dx, -dy / dx};
		} else if (dy > 0) {
			return new double[]{UP, dx / dy, -dz / dy};
		}
		return new double[]{DOWN, -dx / dy, dz / -dy};
	}

	private static int sampleCube(int[][] faces, int size, double dx, double dy, double dz) {
		double ax = Math.abs(dx);
		double ay = Math.abs(dy);
		double az = Math.abs(dz);
		int face;
		double u;
		double v;
		if (az >= ax && az >= ay) {
			if (dz > 0) {
				face = FRONT;
				u = dx / dz;
				v = dy / dz;
			} else {
				face = BACK;
				u = dx / dz;
				v = -dy / dz;
			}
		} else if (ax >= ay) {
			if (dx > 0) {
				face = RIGHT;
				u = -dz / dx;
				v = dy / dx;
			} else {
				face = LEFT;
				u = -dz / dx;
				v = -dy / dx;
			}
		} else if (dy > 0) {
			face = UP;
			u = dx / dy;
			v = -dz / dy;
		} else {
			face = DOWN;
			u = -dx / dy;
			v = dz / -dy;
		}
		double fx = (u + 1) * 0.5 * size - 0.5;
		double fy = (1 - v) * 0.5 * size - 0.5;
		return bilinearClamp(faces[face], size, size, fx, fy);
	}

	// ------------------------------------------------------------------ equirect -> perspective

	/**
	 * Renders a perspective view of the panorama into {@code out} ({@code ow x oh}).
	 *
	 * @param yaw   degrees, + = right of the capture direction
	 * @param pitch degrees, + = down (Minecraft)
	 * @param vfov  vertical field of view, degrees
	 */
	public static void view(int[] src, int sw, int sh, double yaw, double pitch, double vfov, int[] out, int ow, int oh) {
		view(src, sw, sh, yaw, pitch, vfov, out, ow, oh, null);
	}

	/**
	 * Like {@link #view}, with outline overlays ({@link Outlines#render} regions in equirect pixels,
	 * the panorama's size) drawn over the panorama.
	 */
	public static void view(int[] src, int sw, int sh, double yaw, double pitch, double vfov, int[] out, int ow, int oh,
		java.util.List<Outlines.Region> overlays) {
		view(src, sw, sh, yaw, pitch, vfov, ow / (double) oh, out, ow, oh, overlays);
	}

	/** {@code aspect}: of the view (the output may be stretched to it when drawn). */
	public static void view(int[] src, int sw, int sh, double yaw, double pitch, double vfov, double aspect, int[] out, int ow, int oh,
		java.util.List<Outlines.Region> overlays) {
		Outlines.Region[] ov = overlays == null || overlays.isEmpty() ? null : overlays.toArray(new Outlines.Region[0]);
		double lam = Math.toRadians(yaw);
		double phi = Math.toRadians(-pitch);
		double sl = Math.sin(lam);
		double cl = Math.cos(lam);
		double sp = Math.sin(phi);
		double cp = Math.cos(phi);
		// Camera basis in the panorama frame.
		double fx = cp * sl, fy = sp, fz = cp * cl;
		double rx = cl, rz = -sl;
		double ux = -sp * sl, uy = cp, uz = -sp * cl;
		double tanV = Math.tan(Math.toRadians(vfov) / 2);
		double tanH = tanV * aspect;
		double invTwoPi = 1 / (2 * Math.PI);
		IntStream.range(0, oh).parallel().forEach(py -> {
			double ny = (1 - 2 * (py + 0.5) / oh) * tanV;
			int row = py * ow;
			for (int px = 0; px < ow; px++) {
				double nx = (2 * (px + 0.5) / ow - 1) * tanH;
				double dx = fx + rx * nx + ux * ny;
				double dy = fy + uy * ny;
				double dz = fz + rz * nx + uz * ny;
				double lon = Math.atan2(dx, dz);
				double lat = Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
				double sx = (lon * invTwoPi + 0.5) * sw - 0.5;
				double sy = (0.5 - lat / Math.PI) * sh - 0.5;
				int c = bilinearWrap(src, sw, sh, sx, sy);
				if (ov != null) {
					int ix = Math.floorMod((int) Math.floor(sx + 0.5), sw);
					int iy = Math.max(0, Math.min(sh - 1, (int) Math.floor(sy + 0.5)));
					for (Outlines.Region r : ov) {
						int lx = ix - r.x();
						int ly = iy - r.y();
						if (lx >= 0 && ly >= 0 && lx < r.w() && ly < r.h()) {
							c = over(c, r.argb()[ly * r.w() + lx]);
						}
					}
				}
				out[row + px] = c;
			}
		});
	}

	/** Source-over of a non-premultiplied ARGB color onto an opaque ABGR pixel. */
	private static int over(int dst, int src) {
		int sa = src >>> 24;
		if (sa == 0) {
			return dst;
		}
		int inv = 255 - sa;
		int r = ((src >> 16 & 0xFF) * sa + (dst & 0xFF) * inv + 127) / 255;
		int g = ((src >> 8 & 0xFF) * sa + (dst >> 8 & 0xFF) * inv + 127) / 255;
		int b = ((src & 0xFF) * sa + (dst >> 16 & 0xFF) * inv + 127) / 255;
		return 0xFF000000 | b << 16 | g << 8 | r;
	}

	/**
	 * Equirect position (0..1, 0..1) seen at point {@code nx, ny} (-1..1, y up) of a view, or null.
	 */
	public static double[] equirectAt(double yaw, double pitch, double vfov, double aspect, double nx, double ny) {
		double[] d = viewDir(yaw, pitch, vfov, aspect, nx, ny);
		double lon = Math.atan2(d[0], d[2]);
		double lat = Math.atan2(d[1], Math.sqrt(d[0] * d[0] + d[2] * d[2]));
		return new double[]{lon / (2 * Math.PI) + 0.5, 0.5 - lat / Math.PI};
	}

	/** View yaw / pitch (relative to the center) that looks at equirect position {@code u, v} (0..1). */
	public static double[] lookAt(double u, double v) {
		return new double[]{(u - 0.5) * 360, (v - 0.5) * 180};
	}

	public static int[] view(int[] src, int sw, int sh, double yaw, double pitch, double vfov, int ow, int oh) {
		int[] out = new int[ow * oh];
		view(src, sw, sh, yaw, pitch, vfov, out, ow, oh);
		return out;
	}

	/**
	 * Direction (panorama frame, normalized) through point {@code nx, ny} (-1..1, y up) of a view
	 * at {@code yaw / pitch} with vertical FOV {@code vfov} and {@code aspect}.
	 */
	public static double[] viewDir(double yaw, double pitch, double vfov, double aspect, double nx, double ny) {
		double lam = Math.toRadians(yaw);
		double phi = Math.toRadians(-pitch);
		double sl = Math.sin(lam);
		double cl = Math.cos(lam);
		double sp = Math.sin(phi);
		double cp = Math.cos(phi);
		double tanV = Math.tan(Math.toRadians(vfov) / 2);
		double u = nx * tanV * aspect;
		double v = ny * tanV;
		double dx = cp * sl + cl * u - sp * sl * v;
		double dy = sp + cp * v;
		double dz = cp * cl - sl * u - sp * cl * v;
		double n = Math.sqrt(dx * dx + dy * dy + dz * dz);
		return new double[]{dx / n, dy / n, dz / n};
	}

	/** Screen position (-1..1, y up) of a panorama-frame direction in a view, or null when behind or off it. */
	public static double[] project(double dx, double dy, double dz, double yaw, double pitch, double vfov, double aspect) {
		double lam = Math.toRadians(yaw);
		double phi = Math.toRadians(-pitch);
		double sl = Math.sin(lam);
		double cl = Math.cos(lam);
		double sp = Math.sin(phi);
		double cp = Math.cos(phi);
		double f = dx * cp * sl + dy * sp + dz * cp * cl;
		if (f <= 1e-6) {
			return null;
		}
		double r = dx * cl - dz * sl;
		double u = -dx * sp * sl + dy * cp - dz * sp * cl;
		double tanV = Math.tan(Math.toRadians(vfov) / 2);
		return new double[]{r / f / (tanV * aspect), u / f / tanV};
	}

	/**
	 * A world direction (Minecraft axes) in the panorama frame of a shot taken looking at
	 * {@code captureYaw}: {x right, y up, z forward}.
	 */
	public static double[] toFrame(double wx, double wy, double wz, float captureYaw) {
		double y = Math.toRadians(captureYaw);
		double fx = -Math.sin(y);
		double fz = Math.cos(y);
		// right = forward turned 90° to the right
		double rx = -Math.cos(y);
		double rz = -Math.sin(y);
		return new double[]{wx * rx + wz * rz, wy, wx * fx + wz * fz};
	}

	// ------------------------------------------------------------------ derived shots

	/**
	 * Metadata of a normal shot cut out of panorama {@code src} at the given view: same moment and
	 * place, the view direction it really has, only the players who are in that view (when their
	 * position is known). Edits, highlights, links and the favorite mark are not carried over.
	 */
	public static ShotMeta viewMeta(ShotMeta src, double centerYaw, double yaw, double pitch, double vfov, double aspect) {
		ShotMeta m = Json.GSON.fromJson(Json.GSON.toJson(src), ShotMeta.class);
		m.panorama = null;
		m.attachedPanorama = null;
		m.tags.remove(TAG);
		m.yaw = (float) wrap(centerYaw + yaw);
		m.pitch = (float) pitch;
		m.edits = new java.util.ArrayList<>();
		m.highlights = new java.util.ArrayList<>();
		m.shareUrl = null;
		m.shareHash = null;
		m.shareExpires = 0;
		m.favorite = false;
		m.archived = false;

		double eye = src.tags.contains("freecam") ? 0 : 1.62;
		java.util.Set<String> gone = new java.util.HashSet<>();
		for (String nick : src.players) {
			double[] p = src.playerPos(nick);
			if (p == null) {
				continue; // old data: can't tell, keep
			}
			double[] d = toFrame(p[0] - src.x, p[1] + 0.9 - (src.y + eye), p[2] - src.z, (float) centerYaw);
			double[] s = project(d[0], d[1], d[2], yaw, pitch, vfov, aspect);
			if (s == null || Math.abs(s[0]) > 1.05 || Math.abs(s[1]) > 1.1) {
				gone.add(nick);
			}
		}
		if (!gone.isEmpty()) {
			m.players.removeAll(gone);
			for (String nick : gone) {
				if (m.playerIds != null) m.playerIds.remove(nick);
				if (m.playerNames != null) m.playerNames.remove(nick);
				if (m.playerPos != null) m.playerPos.remove(nick);
				if (m.playerItems != null) m.playerItems.remove(nick);
				if (m.playerGear != null) m.playerGear.remove(nick);
			}
			m.tags.removeIf(t -> (t.startsWith("met:") || t.startsWith("fan:") || t.startsWith("balance:")) && gone.contains(t.substring(t.indexOf(':') + 1)));
		}
		return m;
	}

	private static double wrap(double deg) {
		deg %= 360;
		if (deg >= 180) {
			deg -= 360;
		}
		if (deg < -180) {
			deg += 360;
		}
		return deg;
	}

	/**
	 * Size of a view saved as a shot: the window's aspect, and as tall as the window was but not
	 * much taller than the panorama's own detail at that FOV (more would only be blur).
	 */
	public static int[] viewSize(Info i, int panoHeight, double vfov) {
		int wh = i != null && i.viewHeight > 0 ? i.viewHeight : 1080;
		double aspect = i != null && i.viewWidth > 0 && i.viewHeight > 0 ? i.viewWidth / (double) i.viewHeight : 16 / 9.0;
		int detail = (int) Math.round(vfov / 180 * panoHeight * 1.5);
		int h = Math.max(480, Math.min(Math.min(wh, 2160), detail));
		int w = (int) Math.round(h * aspect);
		return new int[]{w, h};
	}

	// ------------------------------------------------------------------ sampling

	private static int bilinearClamp(int[] px, int w, int h, double x, double y) {
		x = Math.max(0, Math.min(w - 1, x));
		y = Math.max(0, Math.min(h - 1, y));
		int x0 = (int) x;
		int y0 = (int) y;
		int x1 = Math.min(w - 1, x0 + 1);
		int y1 = Math.min(h - 1, y0 + 1);
		return mix(px[y0 * w + x0], px[y0 * w + x1], px[y1 * w + x0], px[y1 * w + x1], x - x0, y - y0);
	}

	private static int bilinearWrap(int[] px, int w, int h, double x, double y) {
		y = Math.max(0, Math.min(h - 1, y));
		int xf = (int) Math.floor(x);
		double tx = x - xf;
		int x0 = Math.floorMod(xf, w);
		int x1 = x0 + 1 == w ? 0 : x0 + 1;
		int y0 = (int) y;
		int y1 = Math.min(h - 1, y0 + 1);
		return mix(px[y0 * w + x0], px[y0 * w + x1], px[y1 * w + x0], px[y1 * w + x1], tx, y - y0);
	}

	private static int mix(int a, int b, int c, int d, double tx, double ty) {
		double wa = (1 - tx) * (1 - ty);
		double wb = tx * (1 - ty);
		double wc = (1 - tx) * ty;
		double wd = tx * ty;
		int r = (int) ((a & 0xFF) * wa + (b & 0xFF) * wb + (c & 0xFF) * wc + (d & 0xFF) * wd + 0.5);
		int g = (int) ((a >> 8 & 0xFF) * wa + (b >> 8 & 0xFF) * wb + (c >> 8 & 0xFF) * wc + (d >> 8 & 0xFF) * wd + 0.5);
		int bl = (int) ((a >> 16 & 0xFF) * wa + (b >> 16 & 0xFF) * wb + (c >> 16 & 0xFF) * wc + (d >> 16 & 0xFF) * wd + 0.5);
		return 0xFF000000 | bl << 16 | g << 8 | r;
	}

	// ------------------------------------------------------------------ file metadata

	/**
	 * XMP packet with Google's Photo Sphere (GPano) tags: image hosts and 360° viewers that read
	 * them (Google Photos, Facebook, most panorama viewers) show the file as a sphere.
	 */
	public static String xmp(int w, int h, float captureYaw) {
		// GPano heading: compass degrees, 0 = north, clockwise. Minecraft yaw 0 = south, 90 = west.
		double heading = ((captureYaw + 180) % 360 + 360) % 360;
		return "<?xpacket begin=\"﻿\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>"
			+ "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
			+ "<rdf:Description rdf:about=\"\" xmlns:GPano=\"http://ns.google.com/photos/1.0/panorama/\""
			+ " GPano:ProjectionType=\"equirectangular\" GPano:UsePanoramaViewer=\"True\""
			+ " GPano:CroppedAreaImageWidthPixels=\"" + w + "\" GPano:CroppedAreaImageHeightPixels=\"" + h + "\""
			+ " GPano:FullPanoWidthPixels=\"" + w + "\" GPano:FullPanoHeightPixels=\"" + h + "\""
			+ " GPano:CroppedAreaLeftPixels=\"0\" GPano:CroppedAreaTopPixels=\"0\""
			+ " GPano:PoseHeadingDegrees=\"" + String.format(Locale.ROOT, "%.1f", heading) + "\""
			+ " GPano:InitialViewHeadingDegrees=\"" + String.format(Locale.ROOT, "%.1f", heading) + "\""
			+ " GPano:SourcePhotosCount=\"6\"/></rdf:RDF></x:xmpmeta><?xpacket end=\"r\"?>";
	}

	/** Compass name key of a Minecraft yaw: {@code smartshots.compass.n} ... */
	public static String compassKey(double mcYaw) {
		double heading = ((mcYaw + 180) % 360 + 360) % 360;
		String[] k = {"n", "ne", "e", "se", "s", "sw", "w", "nw"};
		return "smartshots.compass." + k[(int) Math.round(heading / 45) % 8];
	}
}
