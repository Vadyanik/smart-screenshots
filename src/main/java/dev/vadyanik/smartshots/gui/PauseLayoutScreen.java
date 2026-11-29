package dev.vadyanik.smartshots.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vadyanik.smartshots.config.SmartShotsConfig;
import dev.vadyanik.smartshots.config.SmartShotsConfig.PauseStyle;
import dev.vadyanik.smartshots.gui.ui.FlatButton;
import dev.vadyanik.smartshots.gui.ui.FlatSlider;
import dev.vadyanik.smartshots.gui.ui.Theme;
import dev.vadyanik.smartshots.gui.ui.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;

/**
 * Places the pause menu gallery button: drag it, wheel over it for size, pick the look. In a world
 * the real pause menu (with other mods' buttons) is drawn behind, so it's clear what is free.
 */
public final class PauseLayoutScreen extends Screen {
	private static final int SNAP = 8;
	private static final int BAR_H = 22;

	private final Screen parent;
	private final boolean title;
	private Screen ghost;
	private boolean dragging;
	private double offX;
	private double offY;

	public PauseLayoutScreen(Screen parent) {
		this(parent, false);
	}

	/** {@code title}: places the main menu button instead (a plain icon button, no size / look / panorama). */
	public PauseLayoutScreen(Screen parent, boolean title) {
		super(Component.translatable(title ? "smartshots.title_editor.title" : "smartshots.pause_editor.title"));
		this.parent = parent;
		this.title = title;
	}

	private float posX() {
		return title ? cfg().titleButtonX : cfg().pauseButtonX;
	}

	private float posY() {
		return title ? cfg().titleButtonY : cfg().pauseButtonY;
	}

	private void setPos(float x, float y) {
		if (title) {
			cfg().titleButtonX = x;
			cfg().titleButtonY = y;
			cfg().titleButtonFree = true;
		} else {
			cfg().pauseButtonX = x;
			cfg().pauseButtonY = y;
		}
	}

	private PauseButtons.Layout layout() {
		return title ? PauseButtons.titleLayout(width, height, cfg()) : PauseButtons.layout(width, height, cfg());
	}

	private static SmartShotsConfig cfg() {
		return SmartShotsConfig.get();
	}

	@Override
	protected void init() {
		ghost = null;
		if (title || minecraft.level != null) {
			PauseButtons.suppress = true;
			try {
				ghost = title ? new net.minecraft.client.gui.screens.TitleScreen() : new PauseScreen(true);
				ghost.init(width, height);
				if (title && !cfg().titleButtonFree) {
					startFromAnchor();
				}
			} catch (Exception e) {
				ghost = null; // just no backdrop
			} finally {
				PauseButtons.suppress = false;
			}
		}
		SmartShotsConfig c = cfg();
		if (title) {
			Component treset = Component.translatable("smartshots.pause_editor.reset");
			Component tdone = Component.translatable("smartshots.pause_editor.done");
			int trw = font.width(treset) + 16;
			int tdw = font.width(tdone) + 20;
			int tx = Math.max(4, (width - (trw + 4 + tdw)) / 2);
			addRenderableWidget(FlatButton.text(tx, barY() + 1, trw, treset, FlatButton.Style.GHOST, b -> {
				cfg().titleButtonFree = false;
				rebuildWidgets();
			}));
			addRenderableWidget(FlatButton.text(tx + trw + 4, barY() + 1, tdw, tdone, FlatButton.Style.ACCENT, b -> onClose()));
			return;
		}
		boolean preview = c.pauseButtonStyle == PauseStyle.PREVIEW;
		int sliderW = 150;
		int styleW = 0;
		Component[] styleNames = {Component.translatable("smartshots.pause_editor.style.preview"), Component.translatable("smartshots.pause_editor.style.icon")};
		for (Component n : styleNames) {
			styleW = Math.max(styleW, font.width(n) + 16);
		}
		Component reset = Component.translatable("smartshots.pause_editor.reset");
		Component done = Component.translatable("smartshots.pause_editor.done");
		int resetW = font.width(reset) + 16;
		int doneW = font.width(done) + 20;
		int gap = 4;
		int total = styleW * 2 + gap + 8 + sliderW + 8 + 20 + 8 + resetW + gap + doneW;
		int x = Math.max(4, (width - total) / 2);
		int y = barY();

		for (int i = 0; i < 2; i++) {
			PauseStyle s = PauseStyle.values()[i];
			addRenderableWidget(FlatButton.text(x, y + 1, styleW, styleNames[i], FlatButton.Style.GHOST, b -> {
				cfg().pauseButtonStyle = s;
				rebuildWidgets();
			}).setSelected(c.pauseButtonStyle == s));
			x += styleW + (i == 0 ? gap : 8);
		}
		FlatSlider size = new FlatSlider(x, y - 4, sliderW, Component.translatable("smartshots.pause_editor.size"),
			preview ? (c.pauseButtonPreviewW - 48) / 192.0 : (c.pauseButtonIconSize - 14) / 34.0,
			v -> (preview ? 48 + Math.round(v * 192) : 14 + Math.round(v * 34)) + "px",
			v -> {
				if (cfg().pauseButtonStyle == PauseStyle.PREVIEW) {
					cfg().pauseButtonPreviewW = 48 + (int) Math.round(v * 192);
				} else {
					cfg().pauseButtonIconSize = 14 + (int) Math.round(v * 34);
				}
			});
		addRenderableWidget(size);
		x += sliderW + 8;
		FlatButton pano = FlatButton.icon(x, y + 1, Icons.GLOBE, Component.translatable("smartshots.settings.pause_panorama"), b -> {
			cfg().pauseButtonPanorama = !cfg().pauseButtonPanorama;
			rebuildWidgets();
		});
		pano.setSelected(c.pauseButtonPanorama);
		pano.setTooltip(Tooltip.create(Component.translatable("smartshots.settings.pause_panorama.tooltip")));
		addRenderableWidget(pano);
		x += 20 + 8;
		addRenderableWidget(FlatButton.text(x, y + 1, resetW, reset, FlatButton.Style.GHOST, b -> {
			SmartShotsConfig d = new SmartShotsConfig();
			cfg().pauseButtonStyle = d.pauseButtonStyle;
			cfg().pauseButtonX = d.pauseButtonX;
			cfg().pauseButtonY = d.pauseButtonY;
			cfg().pauseButtonPreviewW = d.pauseButtonPreviewW;
			cfg().pauseButtonIconSize = d.pauseButtonIconSize;
			cfg().pauseButtonPanorama = d.pauseButtonPanorama;
			rebuildWidgets();
		}));
		x += resetW + gap;
		addRenderableWidget(FlatButton.text(x, y + 1, doneW, done, FlatButton.Style.ACCENT, b -> onClose()));
		PauseButtons.LatestShot.refresh();
	}

	/** Not placed yet: start where the button sits in the icon row, next to the accessibility button. */
	private void startFromAnchor() {
		Component accessibility = Component.translatable("options.accessibility");
		for (net.minecraft.client.gui.components.events.GuiEventListener child : ghost.children()) {
			if (child instanceof net.minecraft.client.gui.components.SpriteIconButton b && b.getMessage().equals(accessibility)) {
				int s = PauseButtons.TITLE_SIZE;
				int rx = width - 2 * PauseButtons.MARGIN - s;
				int ry = height - 2 * PauseButtons.MARGIN - s;
				int x = b.getX() + b.getWidth() + 4;
				cfg().titleButtonX = rx <= 0 ? 0.5f : Math.clamp((x - PauseButtons.MARGIN) / (float) rx, 0f, 1f);
				cfg().titleButtonY = ry <= 0 ? 0.5f : Math.clamp((b.getY() - PauseButtons.MARGIN) / (float) ry, 0f, 1f);
				return;
			}
		}
	}

	/** The toolbar goes to the half of the screen the button isn't in. */
	private int barY() {
		return posY() > 0.5f ? 22 : height - BAR_H - 10;
	}

	@Override
	public void onClose() {
		SmartShotsConfig.save();
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return true;
	}

	// ------------------------------------------------------------------ drawing

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		if (ghost != null) {
			ghost.extractRenderState(g, -1, -1, a); // no hover effects on the backdrop
		}
		g.fill(0, 0, width, height, 0x60000000);
		PauseButtons.Layout l = layout();
		boolean hot = dragging || inside(l, mouseX, mouseY);

		// Free area and the snap guides while dragging.
		if (dragging) {
			Ui.rect(g, width / 2, 0, 1, height, 0x30FFFFFF);
			Ui.rect(g, 0, height / 2, width, 1, 0x30FFFFFF);
		}
		if (title) {
			drawIcon(g, l.gx(), l.gy(), l.gw(), Icons.CAMERA, hot);
		} else if (cfg().pauseButtonStyle == PauseStyle.PREVIEW) {
			PauseButtons.drawPreview(g, l.gx(), l.gy(), l.gw(), l.gh(), hot);
		} else {
			drawIcon(g, l.gx(), l.gy(), l.gw(), Icons.CAMERA, hot);
		}
		if (l.panorama()) {
			drawIcon(g, l.px(), l.py(), l.ps(), Icons.GLOBE, hot);
		}
		int oc = hot ? Theme.ACCENT : 0x80FFFFFF;
		Ui.rect(g, l.x() - 3, l.y() - 3, l.w() + 6, 1, oc);
		Ui.rect(g, l.x() - 3, l.y() + l.h() + 2, l.w() + 6, 1, oc);
		Ui.rect(g, l.x() - 3, l.y() - 3, 1, l.h() + 6, oc);
		Ui.rect(g, l.x() + l.w() + 2, l.y() - 3, 1, l.h() + 6, oc);

		// Toolbar panel.
		int by = barY();
		Ui.rect(g, 0, by - 8, width, BAR_H + 12, 0xD0101216);
		Component hint = Component.translatable("smartshots.pause_editor.hint");
		int hy = posY() > 0.5f ? by + BAR_H + 8 : by - 20;
		Ui.rect(g, (width - font.width(hint)) / 2 - 6, hy - 3, font.width(hint) + 12, 14, 0xB0000000);
		g.text(font, hint, (width - font.width(hint)) / 2, hy, Theme.TEXT_DIM, false);
		super.extractRenderState(g, mouseX, mouseY, a);
	}

	/** Vanilla button look with an icon, as in the pause menu. */
	private void drawIcon(GuiGraphicsExtractor g, int x, int y, int s, net.minecraft.resources.Identifier icon, boolean hot) {
		g.blitSprite(RenderPipelines.GUI_TEXTURED, hot ? BUTTON_HOT : BUTTON, x, y, s, s);
		int i = Math.max(8, Math.round(s * 0.75f));
		g.blitSprite(RenderPipelines.GUI_TEXTURED, icon, x + (s - i) / 2, y + (s - i) / 2, i, i);
	}

	private static final net.minecraft.resources.Identifier BUTTON = net.minecraft.resources.Identifier.withDefaultNamespace("widget/button");
	private static final net.minecraft.resources.Identifier BUTTON_HOT = net.minecraft.resources.Identifier.withDefaultNamespace("widget/button_highlighted");

	// ------------------------------------------------------------------ input

	private static boolean inside(PauseButtons.Layout l, double mx, double my) {
		return mx >= l.x() - 3 && mx < l.x() + l.w() + 3 && my >= l.y() - 3 && my < l.y() + l.h() + 3;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		PauseButtons.Layout l = layout();
		if (event.button() == 0 && inside(l, event.x(), event.y())) {
			dragging = true;
			offX = event.x() - l.x();
			offY = event.y() - l.y();
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (!dragging) {
			return super.mouseDragged(event, dx, dy);
		}
		PauseButtons.Layout l = layout();
		boolean snap = !event.hasShiftDown();
		setPos(fraction(event.x() - offX, width, l.w(), snap), fraction(event.y() - offY, height, l.h(), snap));
		return true;
	}

	/** Left edge of the box → 0..1 inside the free range; snaps to the edges and the middle. */
	private static float fraction(double pos, int screen, int size, boolean snap) {
		int range = screen - 2 * PauseButtons.MARGIN - size;
		if (range <= 0) {
			return 0.5f;
		}
		double px = Math.clamp(pos - PauseButtons.MARGIN, 0, range);
		if (snap) {
			for (double s : new double[]{0, range / 2.0, range}) {
				if (Math.abs(px - s) <= SNAP) {
					px = s;
				}
			}
		}
		return (float) (px / range);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (dragging) {
			dragging = false;
			rebuildWidgets(); // the toolbar may have to change sides
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		PauseButtons.Layout l = layout();
		if (!title && sy != 0 && inside(l, mx, my)) {
			SmartShotsConfig c = cfg();
			int step = (int) Math.signum(sy);
			if (c.pauseButtonStyle == PauseStyle.PREVIEW) {
				c.pauseButtonPreviewW = Math.clamp(c.pauseButtonPreviewW + step * 8, 48, 240);
			} else {
				c.pauseButtonIconSize = Math.clamp(c.pauseButtonIconSize + step * 2, 14, 48);
			}
			rebuildWidgets();
			return true;
		}
		return super.mouseScrolled(mx, my, sx, sy);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		int dx = switch (event.key()) {
			case InputConstants.KEY_LEFT -> -1;
			case InputConstants.KEY_RIGHT -> 1;
			default -> 0;
		};
		int dy = switch (event.key()) {
			case InputConstants.KEY_UP -> -1;
			case InputConstants.KEY_DOWN -> 1;
			default -> 0;
		};
		if ((dx != 0 || dy != 0) && !(getFocused() instanceof FlatSlider)) {
			int step = event.hasShiftDown() ? 10 : 1;
			PauseButtons.Layout l = layout();
			setPos(fraction(l.x() + dx * step, width, l.w(), false), fraction(l.y() + dy * step, height, l.h(), false));
			return true;
		}
		return super.keyPressed(event);
	}
}
