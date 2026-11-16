package dev.vadyanik.smartshots.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.vadyanik.smartshots.gui.ui.FlatButton;
import dev.vadyanik.smartshots.gui.ui.Theme;
import dev.vadyanik.smartshots.gui.ui.Ui;
import dev.vadyanik.smartshots.storage.Library;
import dev.vadyanik.smartshots.storage.ScreenshotStore;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shots taken from about the same place and direction, any number of them at once: the image is
 * cut into one vertical slice per shot (oldest on the left) with draggable dividers between the
 * slices. Below is a timeline of all of them: click a thumbnail to add it to / remove it from
 * the comparison.
 */
public final class CompareScreen extends Screen {
	private static final int TOP_H = 32;
	private static final int STRIP_H = 74;
	private static final int THUMB_W = 88;
	private static final int THUMB_H = 50;
	/** Slices narrower than this are drawn from the small thumbnail: keeps few full images in memory. */
	private static final int FULL_MIN_W = 160;
	private static final float MIN_GAP = 0.01f;

	private final Screen parent;
	private final List<Library.Shot> shots;
	private final boolean[] on;
	/** Active shot indices, oldest first. */
	private final List<Integer> active = new ArrayList<>();
	/** Dividers between consecutive active shots, 0..1 across the image; size = active - 1. */
	private float[] cuts = new float[0];
	private int dragging = -1;
	private int stripScroll;
	private final Map<Path, Textures.Tex> full = new HashMap<>();

	/** {@code shots} oldest first. */
	public CompareScreen(Screen parent, List<Library.Shot> shots, Library.Shot current) {
		super(Component.translatable("smartshots.compare.title"));
		this.parent = parent;
		this.shots = shots;
		this.on = new boolean[shots.size()];
		java.util.Arrays.fill(on, true);
		rebuildActive();
		int idx = shots.indexOf(current);
		if (idx >= 0) {
			stripScroll = Math.max(0, idx * (THUMB_W + 6) - 200);
		}
	}

	private void rebuildActive() {
		active.clear();
		for (int i = 0; i < on.length; i++) {
			if (on[i]) {
				active.add(i);
			}
		}
		cuts = new float[Math.max(0, active.size() - 1)];
		for (int i = 0; i < cuts.length; i++) {
			cuts[i] = (i + 1) / (float) active.size();
		}
	}

	@Override
	protected void init() {
		addRenderableWidget(new FlatButton(8, 6, 20, 20, Component.translatable("smartshots.viewer.back"), Ui.ARROW_LEFT,
			FlatButton.Style.GHOST, false, btn -> onClose()));
	}

	@Override
	public void onClose() {
		for (Textures.Tex t : full.values()) {
			t.release();
		}
		full.clear();
		minecraft.gui.setScreen(parent);
	}

	private Textures.Tex fullImage(Library.Shot s) {
		Textures.Tex t = full.get(s.file);
		if (t == null) {
			t = new Textures.Tex();
			full.put(s.file, t);
			Textures.Tex target = t;
			Path file = s.file;
			ScreenshotStore.IO.execute(() -> {
				try (InputStream in = Files.newInputStream(file)) {
					Textures.upload(NativeImage.read(in), target, "compare " + file.getFileName());
				} catch (Exception e) {
					target.failedLoad();
				}
			});
		}
		return t;
	}

	/** Left edge (0..1) of slice k. */
	private float edge(int k) {
		return k <= 0 ? 0f : k > cuts.length ? 1f : cuts[k - 1];
	}

	// ------------------------------------------------------------------ layout

	private int areaX() {
		return 10;
	}

	private int areaY() {
		return TOP_H + 4;
	}

	private int areaW() {
		return width - 20;
	}

	private int areaH() {
		return height - areaY() - STRIP_H - 10;
	}

	/** {x, y, w, h} of the image, fitted into the area by the aspect of the first shot. */
	private int[] imageRect() {
		Library.Shot first = shots.get(active.get(0));
		float aspect = first.meta.width > 0 && first.meta.height > 0 ? first.meta.width / (float) first.meta.height : 16f / 9f;
		int w = areaW();
		int h = Math.round(w / aspect);
		if (h > areaH()) {
			h = areaH();
			w = Math.round(h * aspect);
		}
		return new int[]{areaX() + (areaW() - w) / 2, areaY() + (areaH() - h) / 2, w, h};
	}

	// ------------------------------------------------------------------ rendering

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float t) {
		g.fill(0, 0, width, height, 0xFF0A0B0E);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float t) {
		super.extractRenderState(g, mouseX, mouseY, t);
		g.text(font, Component.translatable("smartshots.compare.title"), 36, 12, Theme.TEXT, false);
		String hint = Component.translatable("smartshots.compare.hint").getString();
		g.text(font, hint, width - 10 - font.width(hint), 12, Theme.TEXT_FAINT, false);

		int[] r = imageRect();
		Ui.rect(g, r[0], r[1], r[2], r[3], Theme.SURFACE_2);
		java.util.Set<Path> needed = new java.util.HashSet<>();
		for (int k = 0; k < active.size(); k++) {
			int x0 = r[0] + Math.round(r[2] * edge(k));
			int x1 = r[0] + Math.round(r[2] * edge(k + 1));
			Library.Shot sh = shots.get(active.get(k));
			Textures.Tex tex = null;
			if (x1 - x0 >= FULL_MIN_W || active.size() == 1) {
				needed.add(sh.file);
				Textures.Tex f = fullImage(sh);
				if (f.ready()) {
					tex = f;
				}
			}
			if (tex == null) {
				Textures.Tex th = Textures.thumb(sh.file);
				tex = th.ready() ? th : null;
			}
			if (tex != null && x1 > x0) {
				g.blit(tex.texture.getTextureView(), Textures.sampler(), x0, r[1], x1, r[1] + r[3], edge(k), edge(k + 1), 0, 1);
			}
			String date = ShotInfo.dateTime(sh.meta.time);
			if (x1 - x0 >= font.width(date) + 14) {
				label(g, x0 + 4, r[1] + 6, date, Theme.TEXT);
			} else if (mouseX >= x0 && mouseX < x1 && mouseY >= r[1] && mouseY < r[1] + r[3]) {
				label(g, Mth.clamp(x0 + 4, r[0], r[0] + r[2] - font.width(date) - 8), r[1] + 6, date, Theme.GOLD);
			}
		}
		full.entrySet().removeIf(e -> {
			if (!needed.contains(e.getKey())) {
				e.getValue().release();
				return true;
			}
			return false;
		});
		int near = dragging >= 0 ? dragging : dividerAt(mouseX, mouseY, r);
		for (int i = 0; i < cuts.length; i++) {
			int sx = r[0] + Math.round(r[2] * cuts[i]);
			boolean hot = i == near;
			g.fill(sx - 1, r[1], sx + 1, r[1] + r[3], hot ? Theme.ACCENT : 0xCCFFFFFF);
			int hy = r[1] + r[3] / 2;
			Ui.rect(g, sx - 5, hy - 9, 10, 18, hot ? Theme.ACCENT : 0xFFE9EBF0);
		}

		renderStrip(g, mouseX, mouseY);
	}

	private void label(GuiGraphicsExtractor g, int x, int y, String text, int color) {
		Ui.rect(g, x, y, font.width(text) + 8, 14, 0xB00A0B0E);
		g.text(font, text, x + 4, y + 3, color, false);
	}

	private int stripY() {
		return height - STRIP_H - 4;
	}

	private int thumbX(int i) {
		return 10 + i * (THUMB_W + 6) - stripScroll;
	}

	private void renderStrip(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		int y = stripY();
		g.enableScissor(0, y, width, y + STRIP_H);
		Ui.rect(g, 10, y + THUMB_H / 2 + 2, width - 20, 1, Theme.BORDER_STRONG);
		for (int i = 0; i < shots.size(); i++) {
			int x = thumbX(i);
			if (x + THUMB_W < 0 || x > width) {
				continue;
			}
			Library.Shot s = shots.get(i);
			int border = on[i] ? Theme.ACCENT : 0;
			if (border != 0) {
				Ui.rect(g, x - 2, y - 2, THUMB_W + 4, THUMB_H + 4, border);
			}
			Ui.rect(g, x, y, THUMB_W, THUMB_H, Theme.SURFACE_2);
			Textures.Tex th = Textures.thumb(s.file);
			if (th.ready()) {
				Textures.drawCover(g, th, x, y, THUMB_W, THUMB_H);
			}
			if (mouseX >= x && mouseX < x + THUMB_W && mouseY >= y && mouseY < y + THUMB_H) {
				g.fill(x, y, x + THUMB_W, y + THUMB_H, Theme.HOVER);
			}
			String d = ShotInfo.dateTime(s.meta.time);
			g.text(font, Ui.ellipsize(font, d, THUMB_W), x, y + THUMB_H + 5, on[i] ? Theme.TEXT : Theme.TEXT_FAINT, false);
			if (!on[i]) {
				g.fill(x, y, x + THUMB_W, y + THUMB_H, 0x99000000);
			}
		}
		g.disableScissor();
	}

	// ------------------------------------------------------------------ input

	private int thumbAt(double mx, double my) {
		int y = stripY();
		if (my < y || my >= y + THUMB_H) {
			return -1;
		}
		for (int i = 0; i < shots.size(); i++) {
			int x = thumbX(i);
			if (mx >= x && mx < x + THUMB_W) {
				return i;
			}
		}
		return -1;
	}

	/** Index of the divider under the mouse, or -1. */
	private int dividerAt(double mx, double my, int[] r) {
		if (my < r[1] || my >= r[1] + r[3]) {
			return -1;
		}
		int best = -1;
		double bestD = 8;
		for (int i = 0; i < cuts.length; i++) {
			double d = Math.abs(mx - (r[0] + r[2] * cuts[i]));
			if (d < bestD) {
				bestD = d;
				best = i;
			}
		}
		return best;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		double mx = event.x();
		double my = event.y();
		int i = thumbAt(mx, my);
		if (i >= 0) {
			if (on[i] && active.size() <= 2) {
				return true; // a comparison needs at least two
			}
			on[i] = !on[i];
			rebuildActive();
			return true;
		}
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			int d = dividerAt(mx, my, imageRect());
			if (d >= 0) {
				dragging = d;
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (dragging >= 0) {
			int[] r = imageRect();
			float lo = (dragging == 0 ? 0f : cuts[dragging - 1]) + MIN_GAP;
			float hi = (dragging == cuts.length - 1 ? 1f : cuts[dragging + 1]) - MIN_GAP;
			cuts[dragging] = Mth.clamp((float) ((event.x() - r[0]) / r[2]), lo, hi);
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		dragging = -1;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		int max = Math.max(0, shots.size() * (THUMB_W + 6) + 14 - width);
		stripScroll = Mth.clamp(stripScroll - (int) ((sy != 0 ? sy : sx) * 40), 0, max);
		return true;
	}
}
