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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shots taken from about the same place and direction, side by side: a draggable divider shows
 * the "before" image (A) on the left and the "after" image (B) on the right. Below is a timeline
 * of all of them: click sets B, right click (or shift+click) sets A.
 */
public final class CompareScreen extends Screen {
	private static final int TOP_H = 32;
	private static final int STRIP_H = 74;
	private static final int THUMB_W = 88;
	private static final int THUMB_H = 50;

	private final Screen parent;
	private final List<Library.Shot> shots;
	private int a;
	private int b;
	private float split = 0.5f;
	private boolean draggingSplit;
	private int stripScroll;
	private final Map<Path, Textures.Tex> full = new HashMap<>();

	/** {@code shots} oldest first, {@code current} is the one the viewer was on. */
	public CompareScreen(Screen parent, List<Library.Shot> shots, Library.Shot current) {
		super(Component.translatable("smartshots.compare.title"));
		this.parent = parent;
		this.shots = shots;
		int idx = Math.max(0, shots.indexOf(current));
		// Current vs. its neighbour in time: the latest other shot if current is the oldest.
		if (idx == shots.size() - 1) {
			a = Math.max(0, idx - 1);
			b = idx;
		} else {
			a = idx;
			b = shots.size() - 1;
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

	private Textures.Tex image(Library.Shot s) {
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
			// Keep memory bounded: only the two on screen stay loaded.
			full.entrySet().removeIf(e -> {
				if (e.getValue() != target && !e.getKey().equals(shots.get(a).file) && !e.getKey().equals(shots.get(b).file)) {
					e.getValue().release();
					return true;
				}
				return false;
			});
		}
		return t;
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

	/** {x, y, w, h} of the image, fitted into the area by the aspect of shot A. */
	private int[] imageRect(Textures.Tex ta) {
		float aspect = ta.width > 0 && ta.height > 0 ? ta.width / (float) ta.height : 16f / 9f;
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

		Library.Shot sa = shots.get(a);
		Library.Shot sb = shots.get(b);
		Textures.Tex ta = image(sa);
		Textures.Tex tb = image(sb);
		int[] r = imageRect(ta);
		Ui.rect(g, r[0], r[1], r[2], r[3], Theme.SURFACE_2);
		int sx = r[0] + Math.round(r[2] * split);
		if (ta.ready()) {
			g.blit(ta.texture.getTextureView(), Textures.sampler(), r[0], r[1], sx, r[1] + r[3], 0, split, 0, 1);
		}
		if (tb.ready()) {
			g.blit(tb.texture.getTextureView(), Textures.sampler(), sx, r[1], r[0] + r[2], r[1] + r[3], split, 1, 0, 1);
		}
		boolean hot = draggingSplit || Math.abs(mouseX - sx) < 6 && mouseY >= r[1] && mouseY < r[1] + r[3];
		g.fill(sx - 1, r[1], sx + 1, r[1] + r[3], hot ? Theme.ACCENT : 0xCCFFFFFF);
		int hy = r[1] + r[3] / 2;
		Ui.rect(g, sx - 7, hy - 9, 14, 18, hot ? Theme.ACCENT : 0xFFE9EBF0);
		g.text(font, "↔", sx - 3, hy - 4, 0xFF15171C, false);
		label(g, r[0] + 6, r[1] + 6, "A  " + ShotInfo.dateTime(sa.meta.time), Theme.CYAN);
		String rb = "B  " + ShotInfo.dateTime(sb.meta.time);
		label(g, r[0] + r[2] - 6 - font.width(rb) - 8, r[1] + 6, rb, Theme.GOLD);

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
			int border = i == a ? Theme.CYAN : i == b ? Theme.GOLD : 0;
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
			g.text(font, Ui.ellipsize(font, d, THUMB_W), x, y + THUMB_H + 5, i == a ? Theme.CYAN : i == b ? Theme.GOLD : Theme.TEXT_DIM, false);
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

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		double mx = event.x();
		double my = event.y();
		int i = thumbAt(mx, my);
		if (i >= 0) {
			boolean setA = event.button() == InputConstants.MOUSE_BUTTON_RIGHT || event.hasShiftDown();
			if (setA) {
				a = i;
			} else {
				b = i;
			}
			return true;
		}
		int[] r = imageRect(image(shots.get(a)));
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && my >= r[1] && my < r[1] + r[3] && mx >= r[0] - 6 && mx < r[0] + r[2] + 6) {
			draggingSplit = true;
			setSplit(mx, r);
			return true;
		}
		return false;
	}

	private void setSplit(double mx, int[] r) {
		split = Mth.clamp((float) ((mx - r[0]) / r[2]), 0f, 1f);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (draggingSplit) {
			setSplit(event.x(), imageRect(image(shots.get(a))));
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		draggingSplit = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		int max = Math.max(0, shots.size() * (THUMB_W + 6) + 14 - width);
		stripScroll = Mth.clamp(stripScroll - (int) ((sy != 0 ? sy : sx) * 40), 0, max);
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.isLeft()) {
			b = Math.max(0, b - 1);
			return true;
		}
		if (event.isRight()) {
			b = Math.min(shots.size() - 1, b + 1);
			return true;
		}
		if (event.key() == InputConstants.KEY_S) {
			int t = a;
			a = b;
			b = t;
			return true;
		}
		return super.keyPressed(event);
	}
}
