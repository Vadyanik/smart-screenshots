package dev.vadyanik.smartshots.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Edits of a 360° panorama. Each op is drawn in a perspective view of the sphere ({@link EditOp#v}),
 * exactly like on a normal shot, and then projected onto the sphere from its center: whatever
 * direction you look at it from later, it stays where it was drawn and straight lines stay straight.
 *
 * <p>Ops of one view ("layer") are applied together: the view is rendered out of the panorama,
 * the ops are drawn into it with {@link EditRenderer}, and every equirectangular pixel inside that
 * view whose rendered pixel changed takes the new color. Unchanged pixels keep their original
 * value, so the panorama doesn't get blurrier with every layer.
 */
public final class PanoramaEdits {
	/** Largest layer render, in pixels. */
	private static final int MAX_LAYER_PIXELS = 12_000_000;

	private PanoramaEdits() {
	}

	/** Applies {@code ops} (in list order, consecutive ops of the same view as one layer) to an equirect image. */
	public static void apply(int[] px, int w, int h, List<EditOp> ops) {
		List<EditOp> layer = new ArrayList<>();
		float[] view = null;
		for (EditOp op : ops) {
			if (op == null || !op.inView() || op.is(EditOp.CROP) || op.is(EditOp.FILTER) || op.is(EditOp.SPOTLIGHT)) {
				continue; // flat ops make no sense on the unwrapped sphere
			}
			if (view != null && !op.sameView(view)) {
				applyLayer(px, w, h, view, layer);
				layer = new ArrayList<>();
			}
			view = op.v;
			layer.add(op);
		}
		if (view != null && !layer.isEmpty()) {
			applyLayer(px, w, h, view, layer);
		}
	}

	/** Size a layer is rendered at: about the panorama's own detail at that FOV, a little more. */
	public static int[] layerSize(float[] v, int panoHeight) {
		double fov = v[2];
		double aspect = v[3] > 0.05 ? v[3] : 16 / 9.0;
		int lh = (int) Math.round(fov / 180 * panoHeight * 1.4);
		lh = Math.max(360, Math.min(4096, lh));
		int lw = (int) Math.round(lh * aspect);
		if ((long) lw * lh > MAX_LAYER_PIXELS) {
			double k = Math.sqrt(MAX_LAYER_PIXELS / ((double) lw * lh));
			lw = (int) (lw * k);
			lh = (int) (lh * k);
		}
		return new int[]{Math.max(16, lw), Math.max(16, lh)};
	}

	private static void applyLayer(int[] px, int w, int h, float[] v, List<EditOp> ops) {
		double yaw = v[0];
		double pitch = v[1];
		double fov = v[2];
		int[] size = layerSize(v, h);
		int vw = size[0];
		int vh = size[1];
		int[] before = Panorama.view(px, w, h, yaw, pitch, fov, vw, vh);
		int[] after = before.clone();
		EditRenderer.applyFlat(after, vw, vh, ops);
		float[] changed = new float[vw * vh];
		boolean any = false;
		for (int i = 0; i < changed.length; i++) {
			if (after[i] != before[i]) {
				changed[i] = 1;
				any = true;
			}
		}
		if (!any) {
			return;
		}
		project(px, w, h, yaw, pitch, fov, vw / (double) vh, after, changed, vw, vh);
	}

	/**
	 * Writes a perspective image ({@code img}, {@code iw x ih}, view {@code yaw / pitch / fov}) onto
	 * the equirect {@code px}, weighted by {@code weight} (0 = keep the panorama, 1 = take the image).
	 */
	static void project(int[] px, int w, int h, double yaw, double pitch, double fov, double aspect,
		int[] img, float[] weight, int iw, int ih) {
		double lam = Math.toRadians(yaw);
		double phi = Math.toRadians(-pitch);
		double sl = Math.sin(lam);
		double cl = Math.cos(lam);
		double sp = Math.sin(phi);
		double cp = Math.cos(phi);
		double fx = cp * sl, fy = sp, fz = cp * cl;
		double rx = cl, rz = -sl;
		double ux = -sp * sl, uy = cp, uz = -sp * cl;
		double tanV = Math.tan(Math.toRadians(fov) / 2);
		double tanH = tanV * aspect;
		// Directions further from the view's axis than its corners can't be in it.
		double minDot = Math.cos(Math.atan(Math.sqrt(tanH * tanH + tanV * tanV))) - 1e-3;
		double[] sinLon = new double[w];
		double[] cosLon = new double[w];
		for (int x = 0; x < w; x++) {
			double lon = ((x + 0.5) / w - 0.5) * 2 * Math.PI;
			sinLon[x] = Math.sin(lon);
			cosLon[x] = Math.cos(lon);
		}
		IntStream.range(0, h).parallel().forEach(y -> {
			double lat = (0.5 - (y + 0.5) / h) * Math.PI;
			double cLat = Math.cos(lat);
			double dy = Math.sin(lat);
			int row = y * w;
			for (int x = 0; x < w; x++) {
				double dx = cLat * sinLon[x];
				double dz = cLat * cosLon[x];
				double f = dx * fx + dy * fy + dz * fz;
				if (f < minDot) {
					continue;
				}
				double nx = (dx * rx + dz * rz) / f / tanH;
				double ny = (dx * ux + dy * uy + dz * uz) / f / tanV;
				if (nx <= -1 || nx >= 1 || ny <= -1 || ny >= 1) {
					continue;
				}
				double sx = (nx + 1) * 0.5 * iw - 0.5;
				double sy = (1 - ny) * 0.5 * ih - 0.5;
				int x0 = (int) Math.floor(sx);
				int y0 = (int) Math.floor(sy);
				double tx = sx - x0;
				double ty = sy - y0;
				int xa = Math.max(0, Math.min(iw - 1, x0));
				int xb = Math.max(0, Math.min(iw - 1, x0 + 1));
				int ya = Math.max(0, Math.min(ih - 1, y0));
				int yb = Math.max(0, Math.min(ih - 1, y0 + 1));
				int ia = ya * iw + xa;
				int ib = ya * iw + xb;
				int ic = yb * iw + xa;
				int id = yb * iw + xb;
				double a = weight[ia] * (1 - tx) * (1 - ty) + weight[ib] * tx * (1 - ty)
					+ weight[ic] * (1 - tx) * ty + weight[id] * tx * ty;
				if (a <= 0.002) {
					continue;
				}
				int c = mix(img[ia], img[ib], img[ic], img[id], tx, ty);
				px[row + x] = lerp(px[row + x], c, Math.min(1, a));
			}
		});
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

	private static int lerp(int a, int b, double t) {
		if (t >= 0.999) {
			return b;
		}
		double s = 1 - t;
		int r = (int) ((a & 0xFF) * s + (b & 0xFF) * t + 0.5);
		int g = (int) ((a >> 8 & 0xFF) * s + (b >> 8 & 0xFF) * t + 0.5);
		int bl = (int) ((a >> 16 & 0xFF) * s + (b >> 16 & 0xFF) * t + 0.5);
		return 0xFF000000 | bl << 16 | g << 8 | r;
	}
}
