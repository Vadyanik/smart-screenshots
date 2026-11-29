package dev.vadyanik.smartshots.gui;

import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.capture.CaptureScheduler;
import dev.vadyanik.smartshots.capture.CaptureService;
import dev.vadyanik.smartshots.config.SmartShotsConfig;
import dev.vadyanik.smartshots.gui.ui.Theme;
import dev.vadyanik.smartshots.gui.ui.Ui;
import dev.vadyanik.smartshots.storage.ScreenshotStore;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Gallery and panorama buttons in the pause menu, where the player put them
 * ({@link PauseLayoutScreen}); top right by default. The gallery button is either a preview of the
 * latest shot or a plain icon button.
 */
public final class PauseButtons {
	public static final int MARGIN = 6;
	public static final int GAP = 3;
	public static final int PANO = 20;
	/** Set while the layout editor builds the pause screen it shows behind itself. */
	public static boolean suppress;

	private PauseButtons() {
	}

	public static void register() {
		ScreenEvents.AFTER_INIT.register(PauseButtons::afterInit);
	}

	private static void afterInit(Minecraft mc, Screen screen, int width, int height) {
		if (suppress || !(screen instanceof PauseScreen pause) || !pause.showsPauseMenu() || !SmartShotsConfig.get().pauseMenuButton) {
			return;
		}
		SmartShotsConfig c = SmartShotsConfig.get();
		Layout l = layout(width, height, c);
		Screens.getWidgets(screen).add(new GalleryButton(l.gx, l.gy, l.gw, l.gh, c.pauseButtonStyle,
			b -> mc.gui.setScreen(new GalleryScreen(screen))));
		if (l.panorama) {
			Screens.getWidgets(screen).add(new IconButton(l.px, l.py, l.ps, Icons.GLOBE,
				Component.translatable("smartshots.button.panorama").append(keyHint(SmartShots.panoramaKey)), b -> {
				if (CaptureService.canCapture(mc)) {
					CaptureScheduler.requestPanorama(mc);
				}
			}));
		}
		LatestShot.refresh();
	}

	static Component keyHint(net.minecraft.client.KeyMapping km) {
		return km == null || km.isUnbound() ? Component.empty() : Component.literal(" (").append(km.getTranslatedKeyMessage()).append(")");
	}

	// ------------------------------------------------------------------ layout

	/** Gallery button rect, panorama button square, and the box around both. */
	record Layout(int gx, int gy, int gw, int gh, boolean panorama, int px, int py, int ps, int x, int y, int w, int h) {
	}

	static int[] gallerySize(SmartShotsConfig c) {
		return c.pauseButtonStyle == SmartShotsConfig.PauseStyle.PREVIEW
			? new int[]{c.pauseButtonPreviewW, Math.round(c.pauseButtonPreviewW * 9 / 16f)}
			: new int[]{c.pauseButtonIconSize, c.pauseButtonIconSize};
	}

	/** The main menu button: a plain 20 px icon button at the free position. */
	public static final int TITLE_SIZE = 20;

	static Layout titleLayout(int sw, int sh, SmartShotsConfig c) {
		int s = TITLE_SIZE;
		int x = MARGIN + Math.round(c.titleButtonX * Math.max(0, sw - 2 * MARGIN - s));
		int y = MARGIN + Math.round(c.titleButtonY * Math.max(0, sh - 2 * MARGIN - s));
		return new Layout(x, y, s, s, false, 0, 0, 0, x, y, s, s);
	}

	public static int[] titlePos(int sw, int sh, SmartShotsConfig c) {
		Layout l = titleLayout(sw, sh, c);
		return new int[]{l.x(), l.y()};
	}

	static Layout layout(int sw, int sh, SmartShotsConfig c) {
		int[] g = gallerySize(c);
		boolean pano = c.pauseButtonPanorama;
		int ps = c.pauseButtonStyle == SmartShotsConfig.PauseStyle.ICON ? g[1] : PANO;
		int w = g[0] + (pano ? GAP + ps : 0);
		int h = Math.max(g[1], pano ? ps : 0);
		int x = MARGIN + Math.round(c.pauseButtonX * Math.max(0, sw - 2 * MARGIN - w));
		int y = MARGIN + Math.round(c.pauseButtonY * Math.max(0, sh - 2 * MARGIN - h));
		// The panorama button sits on the side facing the middle of the screen.
		boolean panoLeft = c.pauseButtonX >= 0.5f;
		int gx = pano && panoLeft ? x + ps + GAP : x;
		int px = panoLeft ? x : x + g[0] + GAP;
		return new Layout(gx, y, g[0], g[1], pano, px, y, ps, x, y, w, h);
	}

	// ------------------------------------------------------------------ widgets

	/** A vanilla-looking button with a scaled icon. */
	static final class IconButton extends Button {
		private final Identifier icon;

		IconButton(int x, int y, int size, Identifier icon, Component tooltip, OnPress onPress) {
			super(x, y, size, size, tooltip, onPress, DEFAULT_NARRATION);
			this.icon = icon;
			setTooltip(Tooltip.create(tooltip));
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			extractDefaultSprite(g);
			int s = Math.max(8, Math.round(getWidth() * 0.75f));
			g.blitSprite(RenderPipelines.GUI_TEXTURED, icon, getX() + (getWidth() - s) / 2, getY() + (getHeight() - s) / 2, s, s);
		}
	}

	/** The gallery button: the latest shot, or an icon button. */
	static final class GalleryButton extends Button {
		private final SmartShotsConfig.PauseStyle style;

		GalleryButton(int x, int y, int w, int h, SmartShotsConfig.PauseStyle style, OnPress onPress) {
			super(x, y, w, h, Component.translatable("smartshots.button.gallery").append(keyHint(SmartShots.openGalleryKey)),
				onPress, DEFAULT_NARRATION);
			this.style = style;
			setTooltip(Tooltip.create(getMessage()));
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			if (style == SmartShotsConfig.PauseStyle.ICON) {
				extractDefaultSprite(g);
				int s = Math.max(8, Math.round(getWidth() * 0.75f));
				g.blitSprite(RenderPipelines.GUI_TEXTURED, Icons.CAMERA, getX() + (getWidth() - s) / 2, getY() + (getHeight() - s) / 2, s, s);
				return;
			}
			drawPreview(g, getX(), getY(), getWidth(), getHeight(), isHoveredOrFocused());
		}
	}

	/** The preview look; also used by the layout editor. */
	static void drawPreview(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hot) {
		Ui.rect(g, x - 1, y - 1, w + 2, h + 2, hot ? 0xFFFFFFFF : 0xFF000000);
		Ui.rect(g, x, y, w, h, Theme.SURFACE_2);
		Path latest = LatestShot.get();
		Textures.Tex tex = latest == null ? null : Textures.thumb(latest);
		if (tex != null && tex.ready()) {
			Textures.drawCover(g, tex, x, y, w, h);
		} else {
			int s = Math.min(24, h - 4);
			g.blitSprite(RenderPipelines.GUI_TEXTURED, Icons.CAMERA, x + (w - s) / 2, y + (h - s) / 2, s, s, 0x80FFFFFF);
		}
		if (hot) {
			Ui.rect(g, x, y, w, h, 0x30FFFFFF);
		}
		// Little camera badge in the corner, so it reads as "the gallery", not a random picture.
		int b = Math.max(10, Math.min(15, h / 4));
		Ui.rect(g, x + w - b - 3, y + h - b - 3, b + 2, b + 2, 0xA0000000);
		g.blitSprite(RenderPipelines.GUI_TEXTURED, Icons.CAMERA, x + w - b - 2, y + h - b - 2, b, b);
	}

	// ------------------------------------------------------------------ latest shot

	/** The newest shot on disk, found once in the background and then followed as shots are saved. */
	static final class LatestShot {
		private static final Pattern AUTO = Pattern.compile("_auto([_.])");
		private static volatile Path latest;
		private static volatile long latestTime;
		private static volatile Path seenSaved;
		private static volatile boolean scanning;
		private static volatile boolean scanned;

		private LatestShot() {
		}

		static Path get() {
			Path s = CaptureService.lastSaved;
			if (s != null && s != seenSaved) {
				seenSaved = s;
				if (accept(s)) {
					latest = s;
					latestTime = System.currentTimeMillis();
				}
			}
			return latest;
		}

		/** Pause menu opened: find the newest shot if not known yet or deleted / hidden meanwhile. */
		static void refresh() {
			Path l = get();
			if (scanning || (scanned && l != null && accept(l) && Files.exists(l))) {
				return;
			}
			scanning = true;
			ScreenshotStore.IO.execute(() -> {
				try {
					Path best = null;
					long bestTime = Long.MIN_VALUE;
					Path root = ScreenshotStore.root();
					if (Files.isDirectory(root)) {
						try (Stream<Path> files = Files.walk(root, 8)) {
							for (Path p : (Iterable<Path>) files::iterator) {
								if (!hiddenPath(root, p) && accept(p) && Files.isRegularFile(p)) {
									long t = Files.getLastModifiedTime(p).toMillis();
									if (t > bestTime) {
										best = p;
										bestTime = t;
									}
								}
							}
						}
					}
					// A shot saved while scanning wins.
					if (latest == null || !Files.exists(latest) || !accept(latest) || latestTime < bestTime) {
						latest = best;
						latestTime = bestTime;
					}
					scanned = true;
				} catch (Exception e) {
					SmartShots.LOGGER.warn("Couldn't find the latest screenshot", e);
				} finally {
					scanning = false;
				}
			});
		}

		private static boolean hiddenPath(Path root, Path p) {
			for (Path part : root.relativize(p)) {
				if (part.toString().startsWith(".")) {
					return true;
				}
			}
			return false;
		}

		private static boolean accept(Path p) {
			String n = p.getFileName().toString();
			return n.endsWith(".png") && !n.startsWith(".")
				&& (SmartShotsConfig.get().galleryShowAuto || !AUTO.matcher(n).find());
		}
	}
}
