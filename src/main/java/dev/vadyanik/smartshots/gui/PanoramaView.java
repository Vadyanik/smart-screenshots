package dev.vadyanik.smartshots.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.gui.ui.Theme;
import dev.vadyanik.smartshots.gui.ui.Ui;
import dev.vadyanik.smartshots.storage.EditOp;
import dev.vadyanik.smartshots.storage.EditRenderer;
import dev.vadyanik.smartshots.storage.ImageOps;
import dev.vadyanik.smartshots.storage.Outlines;
import dev.vadyanik.smartshots.storage.Panorama;
import dev.vadyanik.smartshots.storage.ShotMask;
import dev.vadyanik.smartshots.storage.ShotMeta;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.system.MemoryUtil;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Look around in a 360° shot: the equirectangular pixels are reprojected on the CPU (all cores)
 * into a texture the size of the view whenever the view changes. While the user drags, frames
 * are rendered at half resolution so it stays smooth, then once more sharp.
 *
 * <p>Overlays: a compass pill (where the view points in the world, FOV) and a mini map of the
 * whole panorama with the visible part framed; clicking the mini map jumps there.
 *
 * <p>Shows the pristine panorama with its edits drawn in; outlines ({@link Outlines} regions of
 * the panorama's mask) are composed while reprojecting, so toggling them is instant.
 *
 * <p>An attached panorama opens with a short "camera pulls back" animation from the photo
 * ({@link #intro}) and closes back into it ({@link #outro}).
 */
final class PanoramaView {
	private static final ExecutorService LOADER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "SmartShots Panorama");
		t.setDaemon(true);
		return t;
	});
	/** Largest view texture, in pixels; bigger windows are upscaled a little. */
	private static final int MAX_PIXELS = 2_600_000;
	private static final long DRAFT_MS = 140;

	private static final long INTRO_MS = 850;
	private static final long OUTRO_MS = 600;
	private static final long TURN_MS = 450;

	/** Decoded pixels of the last panorama with {@code edits} drawn in, shared so going back and forth doesn't decode again. */
	private record Source(Path file, List<EditOp> edits, int[] px, int w, int h, NativeImage mini) {
	}

	/** The last decoded pristine panorama (edits are redrawn from it). */
	private record Pristine(Path file, long mtime, int[] px, int w, int h) {
	}

	private static volatile Source source;
	private static volatile Pristine pristine;
	private static Path loadingFile;
	private static List<EditOp> loadingEdits;
	private static volatile Path failedFile;

	private final Path file;
	private final ShotMeta meta;
	double yaw;
	double pitch;
	double fov;

	private DynamicTexture viewTex;
	private int texW;
	private int texH;
	private DynamicTexture miniTex;
	private int[] buffer;
	private boolean dirty = true;
	private boolean draftShown;
	private long lastInteract;
	/** Mini map rect from the last draw {x, y, w, h}; null when not drawn. */
	private int[] miniRect;
	/** Compass pill rect (click: original view). */
	private int[] compassRect;
	/** Where the view was drawn last {x, y, w, h} (GUI), for picking; null before the first draw. */
	private double[] box;
	/** Edits drawn into the panorama (identity matters: a new list = reload). */
	private List<EditOp> edits;
	/** The source on screen (may be an older edit state while the new one loads). */
	private Source shown;
	private Source rendered;
	private List<Outlines.Region> overlays = List.of();

	// Animations: 1 intro (photo -> sphere), -1 outro (sphere -> photo), 2 turn (look at something).
	private int anim;
	private long animStart;
	/** The photo's rect {x, y, w, h} in GUI coordinates (intro / outro). */
	private double[] animPhoto;
	private double fromYaw;
	private double fromPitch;
	private double fromFov;
	private double toYaw;
	private double toPitch;
	private double toFov;
	private Runnable animDone;

	/** The panorama's own description (fov / view size of the normal view, capture yaw). */
	private final Panorama.Info info;
	/** Attached to a normal shot: the shot's view is framed. */
	private final boolean attached;
	/** Minecraft yaw the panorama's center points to. */
	private final double centerYaw;
	/** Direction of the normal view (the photo) in this panorama, relative to its center. */
	private final double homeYaw;
	private final double homePitch;
	/** Aspect of the normal shot's image. */
	private final double photoAspect;
	/** Draw the frame of the photo's field of view. */
	static boolean showFrame = true;

	/** A panorama shot. */
	PanoramaView(Path file, ShotMeta meta) {
		this(file, meta, meta.panorama, false, meta.edits);
	}

	/**
	 * @param attached the panorama belongs to the normal shot {@code meta} (its field of view is framed)
	 * @param edits    edits drawn into it ({@link EditOp#v} views)
	 */
	PanoramaView(Path file, ShotMeta meta, Panorama.Info info, boolean attached, List<EditOp> edits) {
		this.file = file;
		this.meta = meta;
		this.info = info != null ? info : new Panorama.Info();
		this.attached = attached;
		this.centerYaw = this.info.yaw != null ? this.info.yaw : meta.yaw;
		this.homeYaw = Mth.wrapDegrees(meta.yaw - centerYaw);
		this.homePitch = meta.pitch;
		this.photoAspect = meta.width > 0 && meta.height > 0 ? meta.width / (double) meta.height : viewAspect();
		this.edits = edits;
		reset();
		load(file, edits);
	}

	/** The edit list changed (a new list instance): the panorama is redrawn in the background. */
	void setEdits(List<EditOp> next) {
		if (next != edits) {
			edits = next;
			load(file, next);
		}
	}

	/** Outlines to draw (recomputed only when the regions themselves change). */
	void setOverlays(List<Outlines.Region> next) {
		List<Outlines.Region> cur = overlays;
		boolean same = cur.size() == next.size();
		for (int i = 0; same && i < cur.size(); i++) {
			same = cur.get(i) == next.get(i);
		}
		if (!same) {
			overlays = List.copyOf(next);
			dirty = true;
		}
	}

	boolean attached() {
		return attached;
	}

	Panorama.Info info() {
		return info;
	}

	/** Minecraft yaw of the panorama center (saved views are relative to it). */
	double centerYaw() {
		return centerYaw;
	}

	Path file() {
		return file;
	}

	/** The view the player had when the shot was taken. */
	void reset() {
		yaw = homeYaw;
		pitch = homePitch;
		fov = startFov();
		dirty = true;
	}

	/** With a photo to frame, start a bit wider so the frame and what was around it are visible. */
	private double startFov() {
		float f = attached ? info.fov * 1.6f : info.fov;
		return Mth.clamp(f, Panorama.MIN_FOV, Panorama.MAX_FOV);
	}

	boolean ready() {
		return current() != null;
	}

	/** The source to show: the latest of this file (older edits while the new ones load). */
	private Source current() {
		Source s = source;
		if (s != null && s.file.equals(file) && (s.edits == edits || shown == null || shown.edits != edits)) {
			shown = s;
		}
		return shown;
	}

	// ------------------------------------------------------------------ animations

	/** Starts the "camera pulls back from the photo" animation; {@code photo} is where the photo is drawn {x, y, w, h}. */
	void intro(double[] photo) {
		anim = 1;
		animStart = System.currentTimeMillis();
		animPhoto = photo;
		yaw = homeYaw;
		pitch = homePitch;
		fromFov = Mth.clamp(info.fov, Panorama.MIN_FOV, Panorama.MAX_FOV);
		toFov = startFov();
		fov = fromFov;
		touched();
	}

	/** Flies back into the photo, then runs {@code done}. */
	void outro(double[] photo, Runnable done) {
		anim = -1;
		animStart = System.currentTimeMillis();
		animPhoto = photo;
		fromYaw = yaw;
		fromPitch = pitch;
		fromFov = fov;
		toFov = Mth.clamp(info.fov, Panorama.MIN_FOV, Panorama.MAX_FOV);
		animDone = done;
		touched();
	}

	/** Turns smoothly to look at equirect position {@code u, v} (0..1). */
	void turnTo(double u, double v) {
		double[] look = Panorama.lookAt(u, v);
		anim = 2;
		animStart = System.currentTimeMillis();
		fromYaw = yaw;
		fromPitch = pitch;
		toYaw = look[0];
		toPitch = Mth.clamp(look[1], -85, 85);
		touched();
	}

	boolean animating() {
		return anim != 0;
	}

	/** The intro / outro is on (the overlays and picking wait). */
	boolean transitioning() {
		return anim == 1 || anim == -1;
	}

	private static double ease(double t) {
		return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
	}

	/** Advances the animation; returns the box to draw in (GUI) given the full area. */
	private double[] animate(int x, int y, int w, int h) {
		double[] area = {x, y, w, h};
		if (anim == 0) {
			return area;
		}
		long dur = anim == 1 ? INTRO_MS : anim == -1 ? OUTRO_MS : TURN_MS;
		double t = Math.min(1, (System.currentTimeMillis() - animStart) / (double) dur);
		double e = ease(t);
		touched();
		double[] out = area;
		switch (anim) {
			case 1 -> {
				out = lerp(animPhoto, area, e);
				fov = fromFov + (toFov - fromFov) * e;
			}
			case -1 -> {
				out = lerp(area, animPhoto, e);
				yaw = Mth.wrapDegrees(fromYaw + Mth.wrapDegrees(homeYaw - fromYaw) * e);
				pitch = fromPitch + (homePitch - fromPitch) * e;
				fov = fromFov + (toFov - fromFov) * e;
			}
			default -> {
				yaw = Mth.wrapDegrees(fromYaw + Mth.wrapDegrees(toYaw - fromYaw) * e);
				pitch = fromPitch + (toPitch - fromPitch) * e;
			}
		}
		if (t >= 1) {
			int done = anim;
			anim = 0;
			if (done == -1 && animDone != null) {
				Runnable r = animDone;
				animDone = null;
				r.run();
			}
		}
		return out;
	}

	private static double[] lerp(double[] a, double[] b, double t) {
		if (a == null) {
			return b;
		}
		return new double[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t, a[3] + (b[3] - a[3]) * t};
	}

	// ------------------------------------------------------------------ picking

	/** Equirect position (0..1) under a GUI point, or null when it is not on the view. */
	double[] equirectAt(double mx, double my) {
		double[] b = box;
		if (b == null || anim == 1 || anim == -1 || mx < b[0] || my < b[1] || mx >= b[0] + b[2] || my >= b[1] + b[3]) {
			return null;
		}
		double nx = (mx - b[0]) / b[2] * 2 - 1;
		double ny = 1 - (my - b[1]) / b[3] * 2;
		return Panorama.equirectAt(yaw, pitch, fov, b[2] / b[3], nx, ny);
	}

	/**
	 * Center of the pixels of {@code key} on the sphere as an equirect position (0..1), or null.
	 * Longitudes are averaged as angles, so a thing across the image's left/right edge works.
	 */
	static double[] center(ShotMask m, String key) {
		boolean[] sel = m.selector(key);
		double sx = 0;
		double sz = 0;
		double sy = 0;
		double n = 0;
		int step = m.width > 4096 ? 2 : 1;
		for (int y = 0; y < m.height; y += step) {
			double lat = (0.5 - (y + 0.5) / m.height) * Math.PI;
			double cl = Math.cos(lat);
			int row = y * m.width;
			for (int x = 0; x < m.width; x += step) {
				if (sel[m.pixels[row + x]]) {
					double lon = ((x + 0.5) / m.width - 0.5) * 2 * Math.PI;
					sx += Math.sin(lon) * cl;
					sz += Math.cos(lon) * cl;
					sy += lat * cl;
					n += cl;
				}
			}
		}
		if (n <= 0) {
			return null;
		}
		double lon = Math.atan2(sx, sz);
		double lat = sy / n;
		return new double[]{lon / (2 * Math.PI) + 0.5, 0.5 - lat / Math.PI};
	}

	/** Whether equirect position {@code u, v} is comfortably inside the current view. */
	boolean inView(double u, double v) {
		double[] b = box;
		double aspect = b != null ? b[2] / b[3] : viewAspect();
		double lon = (u - 0.5) * 2 * Math.PI;
		double lat = (0.5 - v) * Math.PI;
		double[] s = Panorama.project(Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon), yaw, pitch, fov, aspect);
		return s != null && Math.abs(s[0]) < 0.8 && Math.abs(s[1]) < 0.8;
	}

	boolean failed() {
		return file.equals(failedFile);
	}

	/** {@code px, w, h} of the panorama (edits drawn in), or null when not loaded. */
	Object[] pixels() {
		Source s = current();
		return s != null ? new Object[]{s.px, s.w, s.h} : null;
	}

	/** Aspect of the "normal" view (the window the shot was taken in). */
	double viewAspect() {
		Panorama.Info i = info;
		return i != null && i.viewWidth > 0 && i.viewHeight > 0 ? i.viewWidth / (double) i.viewHeight : 16 / 9.0;
	}

	// ------------------------------------------------------------------ loading

	private static synchronized void load(Path file, List<EditOp> edits) {
		Source s = source;
		if (s != null && s.file.equals(file) && s.edits == edits || file.equals(loadingFile) && loadingEdits == edits) {
			return;
		}
		loadingFile = file;
		loadingEdits = edits;
		List<EditOp> ops = edits == null ? List.of() : List.copyOf(edits);
		LOADER.execute(() -> {
			try {
				Pristine p = pristine(file);
				int[] px = p.px;
				if (!ops.isEmpty()) {
					px = px.clone();
					EditRenderer.apply(px, p.w, p.h, ops);
				}
				int mw = 512;
				int mh = 256;
				int[] small = ImageOps.downscale(px, p.w, p.h, mw, mh);
				NativeImage mini = new NativeImage(mw, mh, false);
				MemoryUtil.memIntBuffer(mini.getPointer(), small.length).put(small);
				Source old = source;
				source = new Source(file, edits, px, p.w, p.h, mini);
				if (old != null && old.mini != null) {
					Minecraft.getInstance().execute(old.mini::close);
				}
			} catch (Throwable e) {
				SmartShots.LOGGER.warn("Couldn't load panorama {}", file, e);
				failedFile = file;
			} finally {
				synchronized (PanoramaView.class) {
					if (file.equals(loadingFile) && loadingEdits == edits) {
						loadingFile = null;
						loadingEdits = null;
					}
				}
			}
		});
	}

	/** The panorama without baked outlines and edits ({@link ShotMask#pristine}), decoded once. */
	private static Pristine pristine(Path file) throws Exception {
		Path src = ShotMask.pristine(file);
		long mtime = Files.getLastModifiedTime(src).toMillis();
		Pristine p = pristine;
		if (p != null && p.file.equals(src) && p.mtime == mtime) {
			return p;
		}
		NativeImage img;
		try (InputStream in = Files.newInputStream(src)) {
			img = NativeImage.read(in);
		}
		try (img) {
			p = new Pristine(src, mtime, img.getPixelsABGR(), img.getWidth(), img.getHeight());
		}
		pristine = p;
		return p;
	}

	/** The decoded pristine pixels of {@code file} when they are cached, else null (editor reuse). */
	static Object[] cachedPristine(Path file) {
		Pristine p = pristine;
		return p != null && p.file.equals(ShotMask.pristine(file)) ? new Object[]{p.px, p.w, p.h} : null;
	}

	// ------------------------------------------------------------------ interaction

	/** Drag by {@code dx, dy} GUI pixels in a view {@code h} pixels tall: the scene follows the mouse. */
	void drag(double dx, double dy, int h) {
		if (transitioning()) {
			return;
		}
		anim = 0;
		double perPixel = fov / Math.max(1, h);
		yaw = Mth.wrapDegrees(yaw - dx * perPixel);
		pitch = Mth.clamp(pitch - dy * perPixel, -90, 90);
		touched();
	}

	void zoom(double scroll) {
		if (transitioning()) {
			return;
		}
		anim = 0;
		fov = Mth.clamp(fov * Math.pow(0.9, scroll), Panorama.MIN_FOV, Panorama.MAX_FOV);
		touched();
	}

	void look(double newYaw, double newPitch) {
		anim = 0;
		yaw = Mth.wrapDegrees(newYaw);
		pitch = Mth.clamp(newPitch, -90, 90);
		touched();
	}

	private void touched() {
		dirty = true;
		lastInteract = System.currentTimeMillis();
	}

	/** Mini map hit: jumps the view there and returns true. */
	boolean clickMini(double mx, double my) {
		int[] r = miniRect;
		if (r == null || mx < r[0] || my < r[1] || mx >= r[0] + r[2] || my >= r[1] + r[3]) {
			return false;
		}
		double u = (mx - r[0]) / r[2];
		double v = (my - r[1]) / r[3];
		look((u - 0.5) * 360, (v - 0.5) * 180);
		return true;
	}

	boolean clickCompass(double mx, double my) {
		int[] r = compassRect;
		return r != null && mx >= r[0] && my >= r[1] && mx < r[0] + r[2] && my < r[1] + r[3];
	}

	boolean overMini(double mx, double my) {
		int[] r = miniRect;
		return r != null && mx >= r[0] && my >= r[1] && mx < r[0] + r[2] && my < r[1] + r[3];
	}

	// ------------------------------------------------------------------ drawing

	/** Draws the view into the box (GUI coordinates) with its overlays. */
	void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
		Source s = current();
		miniRect = null;
		compassRect = null;
		if (s == null || w <= 0 || h <= 0) {
			return;
		}
		double[] b = animate(x, y, w, h);
		box = b;
		if (b[2] < 2 || b[3] < 2) {
			return;
		}
		if (s != rendered) {
			dirty = true;
			if (miniTex != null && rendered != null) {
				miniTex.close();
				miniTex = null;
			}
		}
		// The texture is sized for the whole area and stretched into the (animated) box.
		int scale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
		boolean draft = System.currentTimeMillis() - lastInteract < DRAFT_MS;
		double k = scale;
		if ((double) w * h * k * k > MAX_PIXELS) {
			k = Math.sqrt(MAX_PIXELS / ((double) w * h));
		}
		if (draft) {
			k /= 2;
		}
		int ow = Math.max(16, (int) Math.round(w * k));
		int oh = Math.max(16, (int) Math.round(h * k));
		if (viewTex == null || ow != texW || oh != texH) {
			releaseView();
			viewTex = new DynamicTexture(() -> "smartshots panorama view", ow, oh, false);
			texW = ow;
			texH = oh;
			buffer = new int[ow * oh];
			dirty = true;
		}
		if (dirty || draftShown && !draft) {
			Panorama.view(s.px, s.w, s.h, yaw, pitch, fov, b[2] / b[3], buffer, ow, oh, transitioning() ? null : overlays);
			NativeImage img = viewTex.getPixels();
			if (img != null) {
				MemoryUtil.memIntBuffer(img.getPointer(), buffer.length).put(buffer);
				viewTex.upload();
			}
			dirty = false;
			draftShown = draft;
			rendered = s;
		}
		int bx0 = (int) Math.round(b[0]);
		int by0 = (int) Math.round(b[1]);
		int bx1 = (int) Math.round(b[0] + b[2]);
		int by1 = (int) Math.round(b[1] + b[3]);
		g.blit(viewTex.getTextureView(), Textures.sampler(), bx0, by0, bx1, by1, 0, 1, 0, 1);

		if (attached && (showFrame || transitioning())) {
			g.enableScissor(bx0, by0, bx1, by1);
			drawPhotoFrame(g, b[0], b[1], b[2], b[3]);
			g.disableScissor();
		}
		if (transitioning()) {
			return;
		}
		drawCompass(g, font, x, y, w);
		if (clickCompass(mouseX, mouseY)) {
			g.setTooltipForNextFrame(font, Component.translatable("smartshots.pano.compass.tooltip"), mouseX, mouseY);
		}
		drawMini(g, s, x, y, w, h, mouseX, mouseY);
	}

	private void drawCompass(GuiGraphicsExtractor g, Font font, int x, int y, int w) {
		double worldYaw = centerYaw + yaw;
		double heading = ((worldYaw + 180) % 360 + 360) % 360;
		String text = Component.translatable(Panorama.compassKey(worldYaw)).getString()
			+ "  " + Math.round(heading) % 360 + "°   "
			+ Component.translatable("smartshots.pano.fov", Math.round(fov)).getString();
		int tw = font.width(text) + 12;
		int px = x + (w - tw) / 2;
		compassRect = new int[]{px, y + 6, tw, 14};
		Ui.rect(g, px, y + 6, tw, 14, 0xB0000000);
		g.text(font, text, px + 6, y + 9, Theme.TEXT, false);
	}

	private void drawMini(GuiGraphicsExtractor g, Source s, int x, int y, int w, int h, int mouseX, int mouseY) {
		if (s.mini == null || w < 160 || h < 120) {
			return;
		}
		if (miniTex == null) {
			// The texture takes the image; keep the source's copy for the next view of this panorama.
			NativeImage copy = new NativeImage(s.mini.getWidth(), s.mini.getHeight(), false);
			try {
				copy.copyFrom(s.mini);
			} catch (RuntimeException e) {
				copy.close(); // that source was just replaced: next frame
				return;
			}
			miniTex = new DynamicTexture(() -> "smartshots panorama mini", copy);
		}
		int mw = Mth.clamp(w / 4, 96, 200);
		int mh = mw / 2;
		int mx = x + w - mw - 8;
		int my = y + h - mh - 8;
		miniRect = new int[]{mx, my, mw, mh};
		boolean hover = overMini(mouseX, mouseY);
		Ui.rect(g, mx - 2, my - 2, mw + 4, mh + 4, hover ? 0xE0000000 : 0xA0000000);
		g.blit(miniTex.getTextureView(), Textures.sampler(), mx, my, mx + mw, my + mh, 0, 1, 0, 1);
		if (!hover) {
			g.fill(mx, my, mx + mw, my + mh, 0x30000000);
		}
		// Visible part (approximate: a box of the view's angular size around its center).
		double hfov = Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(fov) / 2) * w / (double) h));
		double halfW = Math.min(180, hfov / 2 / Math.max(0.2, Math.cos(Math.toRadians(Math.min(80, Math.abs(pitch))))));
		double cx = (yaw / 360 + 0.5) * mw;
		double top = Mth.clamp((pitch - fov / 2) / 180 + 0.5, 0, 1) * mh;
		double bottom = Mth.clamp((pitch + fov / 2) / 180 + 0.5, 0, 1) * mh;
		int color = Theme.ACCENT | 0xFF000000;
		frame(g, mx, my, mw, cx - halfW / 360 * mw, cx + halfW / 360 * mw, (int) top, (int) bottom, color);
		// Where the player looked when the shot was taken: the photo's outline, or a dot.
		if (attached && showFrame) {
			outline((dx, dy, dz) -> {
				double lon = Math.atan2(dx, dz);
				double lat = Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
				return new double[]{mx + (lon / (2 * Math.PI) + 0.5) * mw, my + (0.5 - lat / Math.PI) * mh};
			}, g, FRAME_COLOR, mw / 2.0, 1);
		} else {
			int ox = mx + (int) Math.round((homeYaw / 360 + 0.5) * mw);
			int oy = my + (int) Math.round((homePitch / 180 + 0.5) * mh);
			g.fill(ox - 1, oy - 1, ox + 2, oy + 2, 0xFFFFFFFF);
		}
	}

	private static final int FRAME_COLOR = 0xFFFFD34E;

	private interface Mapper {
		/** Screen point of a panorama-frame direction, or null when it can't be shown. */
		double[] map(double dx, double dy, double dz);
	}

	/** The photo's field of view as a frame in the current view (straight lines stay straight). */
	private void drawPhotoFrame(GuiGraphicsExtractor g, double x, double y, double w, double h) {
		double aspect = w / h;
		outline((dx, dy, dz) -> {
			double[] s = Panorama.project(dx, dy, dz, yaw, pitch, fov, aspect);
			if (s == null || Math.abs(s[0]) > 4 || Math.abs(s[1]) > 4) {
				return null;
			}
			return new double[]{x + (s[0] + 1) / 2 * w, y + (1 - s[1]) / 2 * h};
		}, g, FRAME_COLOR, Math.max(w, h), transitioning() ? 1 : 2);
	}

	/**
	 * Walks the four edges of the photo's view, maps each point and joins neighbours with small
	 * squares; segments longer than {@code maxJump} (wrap-around on the mini map) are skipped.
	 */
	private void outline(Mapper mapper, GuiGraphicsExtractor g, int color, double maxJump, int thick) {
		int steps = 48;
		double[][] corners = {{-1, 1}, {1, 1}, {1, -1}, {-1, -1}};
		for (int e = 0; e < 4; e++) {
			double[] a = corners[e];
			double[] b = corners[(e + 1) % 4];
			double[] prev = null;
			for (int i = 0; i <= steps; i++) {
				double t = i / (double) steps;
				double[] d = Panorama.viewDir(homeYaw, homePitch, info.fov, photoAspect,
					a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t);
				double[] p = mapper.map(d[0], d[1], d[2]);
				if (p != null && prev != null && Math.hypot(p[0] - prev[0], p[1] - prev[1]) < maxJump) {
					line(g, prev[0], prev[1], p[0], p[1], color, thick);
				}
				prev = p;
			}
		}
	}

	private static void line(GuiGraphicsExtractor g, double x0, double y0, double x1, double y1, int color, int thick) {
		int n = (int) Math.ceil(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
		for (int i = 0; i <= n; i++) {
			double t = n == 0 ? 0 : i / (double) n;
			int px = (int) Math.round(x0 + (x1 - x0) * t);
			int py = (int) Math.round(y0 + (y1 - y0) * t);
			g.fill(px, py, px + thick, py + thick, color);
		}
	}

	/** Frame from {@code x0} to {@code x1} (may wrap around the mini map's edges). */
	private static void frame(GuiGraphicsExtractor g, int mx, int my, int mw, double x0, double x1, int top, int bottom, int color) {
		if (x1 - x0 >= mw - 1) {
			x0 = 0;
			x1 = mw;
		}
		double a = Math.floorMod((int) Math.floor(x0), mw);
		double b = a + (x1 - x0);
		int t = my + top;
		int bt = my + Math.max(top + 1, bottom);
		if (b <= mw) {
			box(g, mx + (int) a, t, mx + (int) b, bt, color, true, true);
		} else {
			box(g, mx + (int) a, t, mx + mw, bt, color, true, false);
			box(g, mx, t, mx + (int) (b - mw), bt, color, false, true);
		}
	}

	private static void box(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color, boolean left, boolean right) {
		g.fill(x0, y0, x1, y0 + 1, color);
		g.fill(x0, y1 - 1, x1, y1, color);
		if (left) {
			g.fill(x0, y0, x0 + 1, y1, color);
		}
		if (right) {
			g.fill(x1 - 1, y0, x1, y1, color);
		}
	}

	private void releaseView() {
		if (viewTex != null) {
			viewTex.close();
			viewTex = null;
		}
	}

	/** Render thread: frees the GPU textures (the decoded source stays cached). */
	void release() {
		releaseView();
		if (miniTex != null) {
			miniTex.close();
			miniTex = null;
		}
		buffer = null;
	}
}
