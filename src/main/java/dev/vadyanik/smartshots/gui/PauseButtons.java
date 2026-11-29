package dev.vadyanik.smartshots.gui;

import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.capture.CaptureScheduler;
import dev.vadyanik.smartshots.capture.CaptureService;
import dev.vadyanik.smartshots.config.SmartShotsConfig;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Gallery and panorama buttons in the pause menu. They are not put into vanilla's icon row
 * (that shifted the row under buttons other mods place by absolute position); instead they go
 * to the first free spot next to the existing buttons, and move again whenever another mod's
 * widget ends up under them (mods may add buttons after us).
 */
public final class PauseButtons {
	private static final int SIZE = 20;
	private static final int GAP = 4;
	private static final int MARGIN = 2;

	private PauseButtons() {
	}

	public static void register() {
		ScreenEvents.AFTER_INIT.register(PauseButtons::afterInit);
	}

	private static void afterInit(Minecraft mc, Screen screen, int width, int height) {
		if (!(screen instanceof PauseScreen pause) || !pause.showsPauseMenu() || !SmartShotsConfig.get().pauseMenuButton) {
			return;
		}
		List<Button> ours = new ArrayList<>();
		ours.add(Icons.button(Icons.CAMERA, Component.translatable("smartshots.button.gallery")
			.append(keyHint(SmartShots.openGalleryKey)), b -> mc.gui.setScreen(new GalleryScreen(screen))));
		ours.add(Icons.button(Icons.GLOBE, Component.translatable("smartshots.button.panorama")
			.append(keyHint(SmartShots.panoramaKey)), b -> {
			if (CaptureService.canCapture(mc)) {
				CaptureScheduler.requestPanorama(mc);
			}
		}));
		List<AbstractWidget> widgets = Screens.getWidgets(screen);
		widgets.addAll(ours);
		place(screen, ours);
		// Mods may add or move their widgets later: check every tick and get out of their way.
		ScreenEvents.beforeTick(screen).register(s -> {
			if (overlaps(s, ours)) {
				place(s, ours);
			}
		});
	}

	private static Component keyHint(net.minecraft.client.KeyMapping km) {
		return km == null || km.isUnbound() ? Component.empty() : Component.literal(" (").append(km.getTranslatedKeyMessage()).append(")");
	}

	private static boolean overlaps(Screen screen, List<Button> ours) {
		for (Button b : ours) {
			if (hitsOther(screen, ours, b.getX(), b.getY(), b.getWidth(), b.getHeight())) {
				return true;
			}
		}
		return false;
	}

	private static boolean hitsOther(Screen screen, List<Button> ours, int x, int y, int w, int h) {
		if (x < 0 || y < 0 || x + w > screen.width || y + h > screen.height) {
			return true;
		}
		for (AbstractWidget o : Screens.getWidgets(screen)) {
			if (ours.contains(o) || !o.visible) {
				continue;
			}
			if (x < o.getX() + o.getWidth() + MARGIN && x + w + MARGIN > o.getX()
				&& y < o.getY() + o.getHeight() + MARGIN && y + h + MARGIN > o.getY()) {
				return true;
			}
		}
		return false;
	}

	/** Our buttons side by side at the first candidate spot that is free. */
	private static void place(Screen screen, List<Button> ours) {
		int groupW = ours.size() * SIZE + (ours.size() - 1) * GAP;
		List<int[]> candidates = new ArrayList<>();
		// Next to vanilla's buttons first (top to bottom), right side preferred.
		List<AbstractWidget> others = new ArrayList<>();
		for (AbstractWidget o : Screens.getWidgets(screen)) {
			if (!ours.contains(o) && o.visible) {
				others.add(o);
			}
		}
		others.sort((a, b) -> a.getY() != b.getY() ? Integer.compare(a.getY(), b.getY()) : Integer.compare(a.getX(), b.getX()));
		for (AbstractWidget o : others) {
			int y = o.getY() + (o.getHeight() - SIZE) / 2;
			candidates.add(new int[]{o.getX() + o.getWidth() + GAP, y});
			candidates.add(new int[]{o.getX() - GAP - groupW, y});
		}
		// Then the corners.
		candidates.add(new int[]{4, 4});
		candidates.add(new int[]{screen.width - 4 - groupW, 4});
		candidates.add(new int[]{4, screen.height - 4 - SIZE});
		candidates.add(new int[]{screen.width - 4 - groupW, screen.height - 4 - SIZE});
		for (int[] c : candidates) {
			if (!hitsOther(screen, ours, c[0], c[1], groupW, SIZE)) {
				move(ours, c[0], c[1]);
				return;
			}
		}
		move(ours, 4, 4); // nowhere free: the top left corner
	}

	private static void move(List<Button> ours, int x, int y) {
		for (Button b : ours) {
			b.setPosition(x, y);
			x += SIZE + GAP;
		}
	}
}
