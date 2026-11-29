package dev.vadyanik.smartshots.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.gui.ui.Theme;
import dev.vadyanik.smartshots.gui.ui.Ui;
import dev.vadyanik.smartshots.storage.ImageOps;
import dev.vadyanik.smartshots.storage.Panorama;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Look around in a 360° shot: the equirectangular pixels are reprojected on the CPU (all cores)
 * into a texture the size of the view whenever the view changes. While the user drags, frames
 * are rendered at half resolution so it stays smooth, then once more sharp.
 *
 * <p>Overlays: a compass pill (where the view points in the world, FOV) and a mini map of the
 * whole panorama with the visible part framed; clicking the mini map jumps there.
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

	/** Decoded pixels of the last panorama, shared so going back and forth doesn't decode again. */
	private record Source(Path file, int[] px, int w, int h, NativeImage mini) {
	}

	private static volatile Source source;
	private static Path loadingFile;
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

	PanoramaView(Path file, ShotMeta meta) {
		this.file = file;
		this.meta = meta;
		reset();
		load(file);
	}

	Path file() {
		return file;
	}

	/** The view the player had when the shot was taken. */
	void reset() {
		yaw = 0;
		pitch = meta.pitch;
		fov = Mth.clamp(meta.panorama != null ? meta.panorama.fov : 70, Panorama.MIN_FOV, Panorama.MAX_FOV);
		dirty = true;
	}

	boolean ready() {
		Source s = source;
		return s != null && s.file.equals(file);
	}

	boolean failed() {
		return file.equals(failedFile);
	}

	/** {@code px, w, h} of the panorama, or null when not loaded. */
	Object[] pixels() {
		Source s = source;
		return s != null && s.file.equals(file) ? new Object[]{s.px, s.w, s.h} : null;
	}

	/** Aspect of the "normal" view (the window the shot was taken in). */
	double viewAspect() {
		Panorama.Info i = meta.panorama;
		return i != null && i.viewWidth > 0 && i.viewHeight > 0 ? i.viewWidth / (double) i.viewHeight : 16 / 9.0;
	}

	// ------------------------------------------------------------------ loading

	private static synchronized void load(Path file) {
		Source s = source;
		if (s != null && s.file.equals(file) || file.equals(loadingFile)) {
			return;
		}
		loadingFile = file;
		LOADER.execute(() -> {
			try {
				NativeImage img;
				try (InputStream in = Files.newInputStream(file)) {
					img = NativeImage.read(in);
				}
				int w;
				int h;
				int[] px;
				try (img) {
					w = img.getWidth();
					h = img.getHeight();
					px = img.getPixelsABGR();
				}
				int mw = 512;
				int mh = 256;
				int[] small = ImageOps.downscale(px, w, h, mw, mh);
				NativeImage mini = new NativeImage(mw, mh, false);
				MemoryUtil.memIntBuffer(mini.getPointer(), small.length).put(small);
				Source old = source;
				source = new Source(file, px, w, h, mini);
				if (old != null && old.mini != null) {
					Minecraft.getInstance().execute(old.mini::close);
				}
			} catch (Throwable e) {
				SmartShots.LOGGER.warn("Couldn't load panorama {}", file, e);
				failedFile = file;
			} finally {
				synchronized (PanoramaView.class) {
					if (file.equals(loadingFile)) {
						loadingFile = null;
					}
				}
			}
		});
	}

	// ------------------------------------------------------------------ interaction

	/** Drag by {@code dx, dy} GUI pixels in a view {@code h} pixels tall: the scene follows the mouse. */
	void drag(double dx, double dy, int h) {
		double perPixel = fov / Math.max(1, h);
		yaw = Mth.wrapDegrees(yaw - dx * perPixel);
		pitch = Mth.clamp(pitch - dy * perPixel, -90, 90);
		touched();
	}

	void zoom(double scroll) {
		fov = Mth.clamp(fov * Math.pow(0.9, scroll), Panorama.MIN_FOV, Panorama.MAX_FOV);
		touched();
	}

	void look(double newYaw, double newPitch) {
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
		Source s = source;
		miniRect = null;
		if (s == null || !s.file.equals(file) || w <= 0 || h <= 0) {
			return;
		}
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
			Panorama.view(s.px, s.w, s.h, yaw, pitch, fov, buffer, ow, oh);
			NativeImage img = viewTex.getPixels();
			if (img != null) {
				MemoryUtil.memIntBuffer(img.getPointer(), buffer.length).put(buffer);
				viewTex.upload();
			}
			dirty = false;
			draftShown = draft;
		}
		g.blit(viewTex.getTextureView(), Textures.sampler(), x, y, x + w, y + h, 0, 1, 0, 1);

		drawCompass(g, font, x, y, w);
		if (clickCompass(mouseX, mouseY)) {
			g.setTooltipForNextFrame(font, Component.translatable("smartshots.pano.compass.tooltip"), mouseX, mouseY);
		}
		drawMini(g, s, x, y, w, h, mouseX, mouseY);
	}

	private void drawCompass(GuiGraphicsExtractor g, Font font, int x, int y, int w) {
		double worldYaw = meta.yaw + yaw;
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
			copy.copyFrom(s.mini);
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
		// Where the player looked when the shot was taken.
		int ox = mx + mw / 2;
		int oy = my + (int) Math.round((meta.pitch / 180 + 0.5) * mh);
		g.fill(ox - 1, oy - 1, ox + 2, oy + 2, 0xFFFFFFFF);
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
