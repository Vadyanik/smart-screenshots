package dev.vadyanik.smartshots.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.storage.EditOp;
import dev.vadyanik.smartshots.storage.EditRenderer;
import dev.vadyanik.smartshots.storage.Outlines;
import dev.vadyanik.smartshots.storage.Panorama;
import dev.vadyanik.smartshots.storage.ShotMask;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.system.MemoryUtil;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the editor draws on when it edits a 360° panorama: the view the user is looking at,
 * rendered out of the sphere as a flat image, so every tool works exactly as on a normal shot.
 *
 * <ul>
 *   <li>base: the pristine panorama with its outlines;</li>
 *   <li>baked: the base with the edits of every <i>other</i> view drawn in ({@link EditRenderer#apply});</li>
 *   <li>the view image: the current view of "baked" plus the ops of this view, drawn flat.</li>
 * </ul>
 * All of it is built in the background; while the user looks around, a quick low-resolution
 * view of "baked" is shown instead.
 */
final class PanoramaCanvas {
	private static final AtomicInteger THREAD_ID = new AtomicInteger();
	private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "SmartShots Panorama Editor-" + THREAD_ID.incrementAndGet());
		t.setDaemon(true);
		return t;
	});
	/** Largest view image (pixels). */
	private static final int MAX_PIXELS = 3_000_000;

	private final Path file;
	private final List<String> highlights;

	private volatile int[] base;
	private volatile int bw;
	private volatile int bh;
	private volatile boolean failed;

	/** Base + other views' edits, and the edits it was built for. */
	private volatile int[] baked;
	private volatile List<EditOp> bakedFor;
	private List<EditOp> bakingFor;

	/** View image and what it shows. */
	private Textures.Tex tex;
	private float[] texView;
	private int[] texBaked;
	private Textures.Tex pending;
	private float[] pendingView;
	private int[] pendingBaked;
	private final AtomicInteger gen = new AtomicInteger();

	// Live look-around view.
	private DynamicTexture live;
	private int liveW;
	private int liveH;
	private int[] liveBuf;
	private float[] liveView;
	private int[] liveBaked;
	private double liveAspect;

	PanoramaCanvas(Path file, List<String> highlights) {
		this.file = file;
		this.highlights = highlights == null ? List.of() : List.copyOf(highlights);
		EXEC.execute(this::loadBase);
	}

	private void loadBase() {
		try {
			int[] px;
			int w;
			int h;
			Object[] cached = PanoramaView.cachedPristine(file);
			if (cached != null) {
				px = (int[]) cached[0];
				w = (int) cached[1];
				h = (int) cached[2];
			} else {
				NativeImage img;
				try (InputStream in = Files.newInputStream(ShotMask.pristine(file))) {
					img = NativeImage.read(in);
				}
				try (img) {
					px = img.getPixelsABGR();
					w = img.getWidth();
					h = img.getHeight();
				}
			}
			if (!highlights.isEmpty()) {
				ShotMask m = ShotMask.readFor(file);
				if (m != null && m.width == w && m.height == h) {
					px = px.clone();
					Outlines.bake(px, m, highlights);
				}
			}
			bw = w;
			bh = h;
			base = px;
		} catch (Throwable e) {
			SmartShots.LOGGER.warn("Couldn't load panorama {} for editing", file, e);
			failed = true;
		}
	}

	boolean failed() {
		return failed;
	}

	/** Panorama height in pixels (0 while loading). */
	int height() {
		return bh;
	}

	// ------------------------------------------------------------------ baked

	/** Asks for the edits of the other views to be drawn in (when they changed). */
	private void bake(List<EditOp> others) {
		int[] b = base;
		if (b == null || sameOps(others, bakedFor) || sameOps(others, bakingFor)) {
			return;
		}
		List<EditOp> ops = List.copyOf(others);
		bakingFor = ops;
		EXEC.execute(() -> {
			if (bakingFor != ops) {
				return; // a newer request is queued
			}
			try {
				int[] px = b;
				if (!ops.isEmpty()) {
					px = b.clone();
					EditRenderer.apply(px, bw, bh, ops);
				}
				baked = px;
				bakedFor = ops;
			} catch (Throwable e) {
				SmartShots.LOGGER.warn("Couldn't draw the panorama edits", e);
				baked = b;
				bakedFor = ops;
			}
		});
	}

	private static boolean sameOps(List<EditOp> a, List<EditOp> b) {
		if (a == null || b == null || a.size() != b.size()) {
			return false;
		}
		for (int i = 0; i < a.size(); i++) {
			if (a.get(i) != b.get(i)) {
				return false;
			}
		}
		return true;
	}

	// ------------------------------------------------------------------ view image

	/**
	 * The view image of {@code view} ({yaw, pitch, fov, aspect}) with {@code ops} drawn in, at a
	 * size fitting {@code areaW x areaH} GUI pixels. Returns the newest ready image of this very
	 * view (possibly with older ops; {@link Textures.Tex#ops} says which), or null when there is
	 * none yet.
	 */
	Textures.Tex tex(float[] view, List<EditOp> ops, List<EditOp> others, int areaW, int areaH) {
		bake(others);
		int[] b = baked; // may still have older edits of other views: fine to show meanwhile
		if (b != null) {
			boolean have = tex != null && Arrays.equals(texView, view) && texBaked == b && tex.ops == ops;
			boolean coming = pending != null && Arrays.equals(pendingView, view) && pendingBaked == b && pending.ops == ops;
			if (!have && !coming) {
				request(view, ops, b, areaW, areaH);
			}
		}
		if (pending != null && pending.ready()) {
			if (tex != null) {
				tex.release();
			}
			tex = pending;
			texView = pendingView;
			texBaked = pendingBaked;
			pending = null;
		} else if (pending != null && pending.failed()) {
			pending.release();
			pending = null;
		}
		return tex != null && tex.ready() && Arrays.equals(texView, view) ? tex : null;
	}

	private void request(float[] view, List<EditOp> ops, int[] src, int areaW, int areaH) {
		if (pending != null) {
			pending.release();
		}
		int scale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
		double aspect = view[3];
		double h = areaH * scale;
		double w = h * aspect;
		if (w * h > MAX_PIXELS) {
			double k = Math.sqrt(MAX_PIXELS / (w * h));
			w *= k;
			h *= k;
		}
		int ow = Math.max(16, (int) Math.round(w));
		int oh = Math.max(16, (int) Math.round(h));
		Textures.Tex t = new Textures.Tex();
		t.ops = ops;
		t.fullSize = true;
		pending = t;
		pendingView = view.clone();
		pendingBaked = src;
		int g = gen.incrementAndGet();
		List<EditOp> snapshot = new ArrayList<>(ops);
		int sw = bw;
		int sh = bh;
		EXEC.execute(() -> {
			if (g != gen.get() || t.released) {
				return;
			}
			NativeImage img = null;
			try {
				int[] out = Panorama.view(src, sw, sh, view[0], view[1], view[2], ow, oh);
				EditRenderer.applyFlat(out, ow, oh, snapshot);
				img = new NativeImage(ow, oh, false);
				MemoryUtil.memIntBuffer(img.getPointer(), out.length).put(out);
				Textures.upload(img, t, "panorama edit view");
			} catch (Throwable e) {
				if (img != null) {
					img.close();
				}
				t.failed = true;
				SmartShots.LOGGER.warn("Couldn't render the panorama view", e);
			}
		});
	}

	// ------------------------------------------------------------------ live view

	/**
	 * Draws a quick view of the panorama (other views' edits included) into the box: shown
	 * while looking around and until the sharp view image is ready. False while loading.
	 */
	boolean drawLive(GuiGraphicsExtractor g, float[] view, int x, int y, int w, int h) {
		int[] src = baked != null ? baked : base;
		if (src == null || w <= 0 || h <= 0) {
			return false;
		}
		int scale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
		int ow = Math.max(16, w * scale / 2);
		int oh = Math.max(16, h * scale / 2);
		if (live == null || ow != liveW || oh != liveH) {
			releaseLive();
			live = new DynamicTexture(() -> "smartshots panorama edit live", ow, oh, false);
			liveW = ow;
			liveH = oh;
			liveBuf = new int[ow * oh];
			liveView = null;
		}
		double aspect = w / (double) h;
		if (!Arrays.equals(liveView, view) || liveBaked != src || liveAspect != aspect) {
			Panorama.view(src, bw, bh, view[0], view[1], view[2], aspect, liveBuf, ow, oh, null);
			NativeImage img = live.getPixels();
			if (img != null) {
				MemoryUtil.memIntBuffer(img.getPointer(), liveBuf.length).put(liveBuf);
				live.upload();
			}
			liveView = view.clone();
			liveBaked = src;
			liveAspect = aspect;
		}
		g.blit(live.getTextureView(), Textures.sampler(), x, y, x + w, y + h, 0, 1, 0, 1);
		return true;
	}

	private void releaseLive() {
		if (live != null) {
			live.close();
			live = null;
		}
	}

	/** Render thread: frees the textures. */
	void release() {
		gen.incrementAndGet();
		releaseLive();
		if (tex != null) {
			tex.release();
			tex = null;
		}
		if (pending != null) {
			pending.release();
			pending = null;
		}
		base = null;
		baked = null;
	}
}
