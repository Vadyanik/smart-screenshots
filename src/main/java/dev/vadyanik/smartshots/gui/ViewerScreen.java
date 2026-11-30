package dev.vadyanik.smartshots.gui;

import com.mojang.blaze3d.Blaze3D;
import com.mojang.blaze3d.platform.InputConstants;
import dev.vadyanik.smartshots.config.Hotkey;
import dev.vadyanik.smartshots.gui.ui.FlatButton;
import dev.vadyanik.smartshots.gui.ui.Theme;
import dev.vadyanik.smartshots.gui.ui.Ui;
import dev.vadyanik.smartshots.search.Names;
import dev.vadyanik.smartshots.integration.XaeroBridge;
import dev.vadyanik.smartshots.share.ShareService;
import dev.vadyanik.smartshots.storage.EditOp;
import dev.vadyanik.smartshots.storage.Library;
import dev.vadyanik.smartshots.storage.Panorama;
import dev.vadyanik.smartshots.storage.ScreenshotStore;
import dev.vadyanik.smartshots.storage.ShotMask;
import dev.vadyanik.smartshots.storage.ShotMeta;
import dev.vadyanik.smartshots.storage.Trigger;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import org.jspecify.annotations.Nullable;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Full-size viewer with zoom, info panel and clickable "what's on the shot" tags.
 *
 * <p>Things on the shot can be outlined: hovering does nothing (no accidental flashes), LMB on a
 * chip or the image toggles a persistent highlight (also baked into the PNG, see {@link Highlights}),
 * Shift+LMB (or RMB on the image) searches the gallery for shots with the same thing.
 */
public class ViewerScreen extends Screen {
	private static final int TOP_H = 32;
	private static final int CHIP_H = 16;
	private static final int ICON = 12;
	/** Rows a long chip list shows before "N more". */
	private static final int COLLAPSED_ROWS = 2;
	/** Collapse only when at least this many chips would be hidden. */
	private static final int MIN_HIDDEN = 3;
	/** A LMB click on the image waits this long so a double click (zoom) doesn't toggle anything. */
	private static final long PICK_DELAY_MS = 260;
	private static final double DRAG_SLOP = 3;
	private static boolean showInfo = true;
	/** Panoramas open as a sphere you can look around in; off = the flat equirectangular image. */
	private static boolean sphere = true;
	/** A normal shot with an attached panorama shows the panorama (off on every new shot). */
	private boolean attachedOn;
	private PanoramaView pano;
	/** The "150 %" pill {x, y, w, h} (click resets the zoom), null when not shown. */
	private int @Nullable [] zoomPill;
	/** The panorama view is being saved (no second click meanwhile). */
	private boolean savingView;

	private final GalleryScreen gallery;
	private final List<Library.Shot> shots;
	private int index;

	private float zoom = 1;
	private double panX;
	private double panY;
	private boolean dragging;
	private int infoW;
	private double infoScroll;
	/** Info sections the user expanded (long chip lists start collapsed); kept while the viewer is open. */
	private final java.util.Set<String> expanded = new java.util.HashSet<>();
	private int infoContentH;
	private final List<TagChip> tagChips = new ArrayList<>();
	private FlatButton favButton;
	private FlatButton copyButton;
	private FlatButton shareButton;
	/** Last share result line and when it came (0 = none). */
	private Component shareStatus;
	private boolean shareOk;
	private long shareAt;
	private long copiedAt;
	/** Image copy: when it finished (0 = not yet / none) and whether it worked. */
	private long imageCopyAt;
	private boolean imageCopyOk;

	private boolean pressOnImage;
	private int pressButton;
	private double pressX;
	private double pressY;
	private boolean pressMoved;
	private String pendingPick;
	private long pendingPickAt;

	/** {@code key} is a {@link ShotMask} key for things that can be outlined, else null. */
	private record TagChip(int x, int y, int w, int h, String query, String key) {
		boolean hit(double mx, double my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	public ViewerScreen(GalleryScreen gallery, List<Library.Shot> shots, int index) {
		super(Component.translatable("smartshots.viewer.title"));
		this.gallery = gallery;
		this.shots = shots;
		this.index = Mth.clamp(index, 0, Math.max(0, shots.size() - 1));
	}

	/** Screen to go back to instead of the gallery (e.g. a player profile). */
	private @Nullable Screen returnTo;

	public ViewerScreen returnTo(Screen screen) {
		this.returnTo = screen;
		return this;
	}

	private Library.Shot shot() {
		return shots.get(index);
	}

	@Override
	protected void init() {
		PlayerNames.clearCache();
		infoW = showInfo ? Mth.clamp(width / 3, 150, 210) : 0;
		addRenderableWidget(new FlatButton(8, 6, 20, 20, Component.translatable("smartshots.viewer.back"), Ui.ARROW_LEFT,
			FlatButton.Style.GHOST, false, b -> onClose()));
		int x = width - 8 - 20;
		addRenderableWidget(FlatButton.icon(x, 6, Ui.INFO, Hotkey.VIEWER_INFO.tooltip("smartshots.viewer.info"), b -> {
			showInfo = !showInfo;
			rebuildWidgets();
		}).setSelected(showInfo));
		x -= 22;
		addRenderableWidget(FlatButton.icon(x, 6, Ui.TRASH, Hotkey.VIEWER_DELETE.tooltip("smartshots.viewer.delete"), b -> confirmDelete()));
		x -= 22;
		addRenderableWidget(FlatButton.icon(x, 6, Ui.FOLDER, Hotkey.VIEWER_FOLDER.tooltip("smartshots.viewer.open_folder"),
			b -> Blaze3D.openPath(shot().file.getParent())));
		x -= 22;
		addRenderableWidget(FlatButton.icon(x, 6, Ui.OPEN, Hotkey.VIEWER_OPEN.tooltip("smartshots.viewer.open_file"), b -> Blaze3D.openPath(shot().file)));
		x -= 22;
		copyButton = addRenderableWidget(FlatButton.icon(x, 6, Ui.COPY, Hotkey.VIEWER_COPY.tooltip("smartshots.viewer.copy"), b -> copyImage()));
		x -= 22;
		shareButton = addRenderableWidget(FlatButton.icon(x, 6, SmartIcons.SHARE, Hotkey.VIEWER_SHARE.tooltip("smartshots.viewer.share"), b -> share()));
		x -= 22;
		addRenderableWidget(FlatButton.icon(x, 6, Ui.CLOCK, Hotkey.VIEWER_COMPARE.tooltip("smartshots.viewer.compare"), b -> openCompare()));
		x -= 22;
		addRenderableWidget(FlatButton.icon(x, 6, SmartIcons.EDIT, Hotkey.VIEWER_EDIT.tooltip("smartshots.viewer.edit"), b -> openEditor()));
		x -= 22;
		if (XaeroBridge.worldMapLoaded()) {
			addRenderableWidget(FlatButton.icon(x, 6, SmartIcons.MAP, Hotkey.VIEWER_MAP.tooltip("smartshots.viewer.map"), b -> openMap()));
			x -= 22;
		}
		if (XaeroBridge.minimapLoaded()) {
			addRenderableWidget(FlatButton.icon(x, 6, SmartIcons.WAYPOINT, Hotkey.VIEWER_WAYPOINT.tooltip("smartshots.viewer.waypoint"), b -> addWaypoint()));
			x -= 22;
		}
		addRenderableWidget(FlatButton.icon(x, 6, Ui.NOTE, Hotkey.VIEWER_NOTE.tooltip("smartshots.viewer.note"),
			b -> openNote()));
		x -= 22;
		favButton = addRenderableWidget(FlatButton.icon(x, 6, Ui.STAR_EMPTY, Hotkey.VIEWER_FAVORITE.tooltip("smartshots.viewer.favorite"), b -> toggleFavorite()));
		if (hasSphere()) {
			x -= 22;
			addRenderableWidget(FlatButton.icon(x, 6, SmartIcons.VIEWFINDER, Hotkey.VIEWER_SAVE_VIEW.tooltip(
					isPano() ? "smartshots.viewer.save_view" : "smartshots.viewer.save_view_attached"),
				b -> saveView(isPano() && minecraft.hasShiftDown())));
			if (!isPano() && attachedOn) {
				x -= 22;
				addRenderableWidget(FlatButton.icon(x, 6, SmartIcons.FOV_FRAME, Hotkey.VIEWER_FRAME.tooltip("smartshots.viewer.fov_frame"),
					b -> toggleFrame()).setSelected(PanoramaView.showFrame));
			}
			x -= 22;
			addRenderableWidget(FlatButton.icon(x, 6, SmartIcons.PANORAMA, Hotkey.VIEWER_SPHERE.tooltip(
					isPano() ? "smartshots.viewer.sphere" : "smartshots.viewer.attached"),
				b -> toggleSphere()).setSelected(sphereActive()));
		}
		updateFavButton();
	}

	// ------------------------------------------------------------------ panoramas

	private boolean isPano() {
		return !shots.isEmpty() && Panorama.is(shot().meta);
	}

	/** A normal shot that has a panorama taken with it. */
	private boolean hasAttached() {
		return !shots.isEmpty() && !isPano() && Panorama.hasAttached(shot().meta);
	}

	/** Something to look around in: a panorama shot or an attached panorama. */
	private boolean hasSphere() {
		return isPano() || hasAttached();
	}

	/** The look-around view is on screen now. */
	private boolean sphereActive() {
		return isPano() ? sphere : hasAttached() && attachedOn;
	}

	/** The look-around view of the current shot, or null when there is none or the image is shown. */
	private PanoramaView pano() {
		if (!sphereActive()) {
			releasePano();
			return null;
		}
		Library.Shot s = shot();
		java.nio.file.Path f = isPano() ? s.file : Panorama.sidecar(s.file);
		if (pano == null || !pano.file().equals(f)) {
			releasePano();
			pano = isPano() ? new PanoramaView(f, s.meta) : new PanoramaView(f, s.meta, s.meta.attachedPanorama, true, panoEdits());
		}
		pano.setEdits(panoEdits());
		return pano;
	}

	/** Edits of the panorama on screen (the shot's own, or the attached panorama's). */
	private List<EditOp> panoEdits() {
		ShotMeta m = shot().meta;
		return isPano() ? m.edits : m.attachedPanorama != null ? m.attachedPanorama.edits : null;
	}

	/** The image whose mask the viewer uses: the attached panorama while it is shown, else the shot. */
	private java.nio.file.Path maskTarget() {
		Library.Shot s = shot();
		return hasAttached() && attachedOn ? Panorama.sidecar(s.file) : s.file;
	}

	private ShotMask viewerMask() {
		return Highlights.mask(maskTarget(), shot().meta.time);
	}

	/** Outlined keys of what is on screen (the attached panorama keeps its own list). */
	private List<String> highlightList() {
		ShotMeta m = shot().meta;
		List<String> list = hasAttached() && attachedOn ? m.attachedPanorama.highlights : m.highlights;
		return list != null ? list : List.of();
	}

	/** Outlines {@code key} or removes it; on a panorama, turns to look at it when it was turned on. */
	private void toggleHighlight(String key) {
		Library.Shot s = shot();
		boolean on = !highlightList().contains(key);
		if (hasAttached() && attachedOn) {
			Highlights.toggleAttached(s, key);
		} else {
			Highlights.toggle(s, key);
		}
		if (on) {
			lookAtThing(key);
		}
	}

	/** Panorama view: turns towards {@code key} when it is out of sight ("where is it?"). */
	private void lookAtThing(String key) {
		PanoramaView pv = pano;
		ShotMask mask = viewerMask();
		if (pv == null || mask == null || !sphereActive() || pv.transitioning()) {
			return;
		}
		double[] c = PanoramaView.center(mask, key);
		if (c != null && !pv.inView(c[0], c[1])) {
			pv.turnTo(c[0], c[1]);
		}
	}

	/** Cached info-panel metadata of an attached panorama: the shot's plus what the panorama saw. */
	private ShotMeta sceneMeta;
	private Object sceneKey;

	/** Metadata the info panel lists: with the attached panorama on, everything around is listed too. */
	private ShotMeta infoMeta(Library.Shot s) {
		Panorama.Info info = s.meta.attachedPanorama;
		if (!(hasAttached() && attachedOn) || info == null || info.scene == null) {
			return s.meta;
		}
		ShotMeta sc = info.scene;
		List<Object> key = java.util.Arrays.asList(s.meta, sc, info.highlights, s.meta.note, s.meta.tags.size(),
			sc.players.size(), sc.entities.size(), sc.signs.size(), sc.blocks.size(), sc.named != null ? sc.named.size() : 0,
			s.meta.players.size());
		if (sceneMeta != null && key.equals(sceneKey)) {
			return sceneMeta;
		}
		ShotMeta m = dev.vadyanik.smartshots.storage.Json.GSON.fromJson(dev.vadyanik.smartshots.storage.Json.GSON.toJson(s.meta), ShotMeta.class);
		for (String p : sc.players) {
			if (m.players.stream().noneMatch(p::equalsIgnoreCase)) {
				m.players.add(p);
			}
		}
		putAbsent(m.playerIds, sc.playerIds);
		if (sc.playerNames != null) {
			if (m.playerNames == null) {
				m.playerNames = new java.util.LinkedHashMap<>();
			}
			putAbsent(m.playerNames, sc.playerNames);
		}
		for (String p : sc.players) {
			double[] pos = sc.playerPos(p);
			if (pos != null && m.playerPos(p) == null) {
				m.putPlayerPos(p, pos[0], pos[1], pos[2]);
			}
			List<String> held = sc.playerItems(p);
			if (held != null && held.size() >= 2 && m.playerItems(p) == null) {
				m.putPlayerItems(p, held.get(0), held.get(1));
			}
			List<String> gear = sc.playerGear(p);
			if (gear != null && m.playerGear(p) == null) {
				m.putPlayerGear(p, gear.toArray(new String[0]));
			}
		}
		sc.entities.forEach((k, v) -> m.entities.merge(k, v, Math::max));
		if (sc.items != null) {
			sc.items.forEach((k, v) -> m.items.merge(k, v, Math::max));
		}
		sc.blocks.forEach((k, v) -> m.blocks.merge(k, v, Math::max));
		if (sc.blockCounts != null) {
			if (m.blockCounts == null) {
				m.blockCounts = new java.util.LinkedHashMap<>();
			}
			sc.blockCounts.forEach((k, v) -> m.blockCounts.merge(k, v, Math::max));
		}
		if (sc.named != null) {
			if (m.named == null) {
				m.named = new ArrayList<>();
			}
			for (String n : sc.named) {
				if (!m.named.contains(n)) {
					m.named.add(n);
				}
			}
		}
		for (String t : sc.signs) {
			if (!m.signs.contains(t)) {
				m.signs.add(t);
			}
		}
		putAbsent(m.names, sc.names);
		m.highlights = info.highlights != null ? new ArrayList<>(info.highlights) : new ArrayList<>();
		sceneMeta = m;
		sceneKey = key;
		return m;
	}

	private static <V> void putAbsent(Map<String, V> into, Map<String, V> from) {
		if (into != null && from != null) {
			from.forEach(into::putIfAbsent);
		}
	}

	private void toggleFrame() {
		PanoramaView.showFrame = !PanoramaView.showFrame;
		rebuildWidgets();
	}

	private void releasePano() {
		if (pano != null) {
			pano.release();
			pano = null;
		}
	}

	/** Points the sphere view (panoramas only): yaw/pitch relative to the capture direction, vertical FOV. */
	public void panoramaLook(double yaw, double pitch, double fov) {
		PanoramaView pv = pano();
		if (pv != null) {
			pv.look(yaw, pitch);
			pv.fov = Mth.clamp(fov, Panorama.MIN_FOV, Panorama.MAX_FOV);
		}
	}

	/** Photo rect (whole uncropped image, GUI) the intro starts from, or null when it isn't loaded. */
	private double @Nullable [] photoRect() {
		Textures.Tex img = currentTex();
		if (!img.ready()) {
			return null;
		}
		int[] r = imageRect(img);
		return new double[]{r[8], r[9], r[10], r[11]};
	}

	/** Intro waiting for the panorama to load (the photo stays on screen meanwhile). */
	private double @Nullable [] pendingIntro;

	private void toggleSphere() {
		if (isPano()) {
			sphere = !sphere;
		} else if (hasAttached()) {
			if (!attachedOn) {
				resetView();
				pendingIntro = photoRect(); // taken at zoom 1, before the panorama replaces the photo
				attachedOn = true;
			} else {
				PanoramaView pv = pano;
				resetView();
				double[] photo = photoRect();
				if (pv != null && pv.ready() && photo != null && !pv.transitioning()) {
					java.nio.file.Path file = shot().file;
					pv.outro(photo, () -> minecraft.execute(() -> {
						if (!shots.isEmpty() && shot().file.equals(file) && attachedOn) {
							attachedOn = false;
							rebuildWidgets();
						}
					}));
					return;
				}
				attachedOn = false;
				pendingIntro = null;
			}
		}
		resetView();
		rebuildWidgets();
	}

	private void status(Component msg, boolean ok) {
		shareStatus = msg;
		shareOk = ok;
		shareAt = System.currentTimeMillis();
	}

	/**
	 * Saves what the sphere view shows as a normal shot next to the panorama. With
	 * {@code replace} (Shift) the panorama is deleted afterwards, after a confirmation.
	 */
	public void saveView(boolean replace) {
		if (!hasSphere() || savingView) {
			return;
		}
		replace &= isPano(); // a normal shot with an attached panorama is never replaced
		PanoramaView pv = pano();
		if (pv == null) {
			// Flat view: switch to the sphere first, so the user sees what gets saved.
			if (isPano()) {
				sphere = true;
			} else {
				attachedOn = true;
			}
			rebuildWidgets();
			status(Component.translatable("smartshots.pano.pick_view"), true);
			return;
		}
		if (!pv.ready()) {
			status(Component.translatable("smartshots.gallery.loading"), false);
			return;
		}
		if (replace) {
			minecraft.gui.setScreen(new ConvertPanoramaScreen(this, shot(), () -> {
				minecraft.gui.setScreen(this);
				writeView(pv, true);
			}));
			return;
		}
		writeView(pv, false);
	}

	private void writeView(PanoramaView pv, boolean replace) {
		Object[] p = pv.pixels();
		if (p == null) {
			return;
		}
		Library.Shot src = shot();
		int[] px = (int[]) p[0];
		int sw = (int) p[1];
		int sh = (int) p[2];
		double yaw = pv.yaw;
		double pitch = pv.pitch;
		double fov = pv.fov;
		int[] size = Panorama.viewSize(pv.info(), sh, fov);
		ShotMeta meta = Panorama.viewMeta(src.meta, pv.centerYaw(), yaw, pitch, fov, size[0] / (double) size[1]);
		if (replace) {
			meta.favorite = src.meta.favorite;
		}
		savingView = true;
		status(Component.translatable("smartshots.pano.saving"), true);
		java.util.concurrent.CompletableFuture
			.supplyAsync(() -> Panorama.view(px, sw, sh, yaw, pitch, fov, size[0], size[1]))
			.whenComplete((out, error) -> {
				if (error != null) {
					dev.vadyanik.smartshots.SmartShots.LOGGER.warn("Couldn't render the panorama view", error);
					minecraft.execute(() -> onViewSaved(src, null, meta, replace));
					return;
				}
				ScreenshotStore.saveDerived(src.file, out, size[0], size[1], meta,
					file -> minecraft.execute(() -> onViewSaved(src, file, meta, replace)));
			});
	}

	private void onViewSaved(Library.Shot src, java.nio.file.@Nullable Path file, ShotMeta meta, boolean replace) {
		savingView = false;
		if (file == null) {
			status(Component.translatable("smartshots.pano.save_failed"), false);
			return;
		}
		GalleryScreen.markDirty();
		Library lib = GalleryScreen.library;
		Library.Shot added = lib != null ? lib.add(file, meta, src.location) : null;
		int at = shots.indexOf(src);
		if (replace) {
			Textures.forget(src.file);
			ScreenshotStore.delete(src.file, () -> {
				GalleryScreen.markDirty();
				if (lib != null) {
					lib.shots.remove(src);
					src.location.shots.remove(src);
				}
			});
			if (at >= 0) {
				if (added != null) {
					shots.set(at, added);
					index = at;
				} else {
					shots.remove(at);
					index = Math.min(index, Math.max(0, shots.size() - 1));
				}
			}
			if (shots.isEmpty()) {
				onClose();
				return;
			}
			resetView();
			rebuildWidgets();
			status(Component.translatable("smartshots.pano.converted"), true);
			return;
		}
		if (added != null && at >= 0) {
			shots.add(at + 1, added);
		}
		status(Component.translatable("smartshots.pano.saved", file.getFileName().toString()), true);
	}

	/** Puts the shot (with its baked highlights, as on disk) on the system clipboard. */
	public void copyImage() {
		if (shots.isEmpty()) {
			return;
		}
		imageCopyAt = 0;
		ClipboardImage.copy(shot().file, ok -> {
			imageCopyOk = ok;
			imageCopyAt = System.currentTimeMillis();
		});
	}

	/** Same place, same view direction: the shots of the same world within a few blocks and degrees. */
	private List<Library.Shot> similarShots() {
		ShotMeta m = shot().meta;
		List<Library.Shot> out = new ArrayList<>();
		Library lib = GalleryScreen.library;
		if (lib == null || m.dimension == null) {
			return out;
		}
		for (Library.Shot o : lib.shots) {
			ShotMeta om = o.meta;
			if (Panorama.is(om)) {
				continue;
			}
			if (o != shot() && (o.location != shot().location || !m.dimension.equals(om.dimension))) {
				continue;
			}
			double dx = om.x - m.x;
			double dy = om.y - m.y;
			double dz = om.z - m.z;
			float dyaw = Math.abs(Mth.wrapDegrees(om.yaw - m.yaw));
			if (dx * dx + dy * dy + dz * dz <= 8 * 8 && dyaw <= 35 && Math.abs(om.pitch - m.pitch) <= 30) {
				out.add(o);
			}
		}
		out.sort(java.util.Comparator.comparingLong(o -> o.meta.time));
		return out;
	}

	public void openCompare() {
		if (shots.isEmpty()) {
			return;
		}
		if (isPano()) {
			status(Component.translatable("smartshots.pano.no_compare"), false);
			return;
		}
		List<Library.Shot> similar = similarShots();
		if (similar.size() < 2) {
			shareStatus = Component.translatable("smartshots.viewer.compare.none");
			shareOk = false;
			shareAt = System.currentTimeMillis();
			return;
		}
		minecraft.gui.setScreen(new CompareScreen(this, similar, shot()));
	}

	public void openEditor() {
		if (shots.isEmpty()) {
			return;
		}
		Library.Shot s = shot();
		if (isPano() || hasAttached() && attachedOn) {
			// Edit the sphere itself: drawn in the view you are looking at.
			PanoramaView pv = pano;
			boolean attached = !isPano();
			Panorama.Info info = attached ? s.meta.attachedPanorama : s.meta.panorama;
			java.nio.file.Path file = attached ? Panorama.sidecar(s.file) : s.file;
			double yaw = pv != null ? pv.yaw : 0;
			double pitch = pv != null ? pv.pitch : 0;
			double fov = pv != null ? pv.fov : info != null ? info.fov : 70;
			if (pv == null) {
				double cy = info != null && info.yaw != null ? info.yaw : s.meta.yaw;
				yaw = Mth.wrapDegrees(s.meta.yaw - cy);
				pitch = s.meta.pitch;
			}
			minecraft.gui.setScreen(new EditorScreen(this, s, new EditorScreen.PanoTarget(file, attached, info, yaw, pitch, fov)));
			return;
		}
		minecraft.gui.setScreen(new EditorScreen(this, s));
	}

	/** Uploads the shot (asks once before the first upload) and copies the link. */
	public void share() {
		if (shots.isEmpty()) {
			return;
		}
		Library.Shot s = shot();
		ShareConfirmScreen.confirmThen(this, () -> {
			shareStatus = Component.translatable("smartshots.share.uploading", ShareService.serviceName());
			shareOk = true;
			shareAt = System.currentTimeMillis();
			ShareService.share(s.file, s.meta, true, r -> {
				shareStatus = ShareService.status(r, true);
				shareOk = r.ok();
				shareAt = System.currentTimeMillis();
			});
		});
	}

	/** Xaero's World Map centered on the shot (only for the world and dimension being played). */
	public void openMap() {
		if (shots.isEmpty() || !XaeroBridge.worldMapLoaded()) {
			return;
		}
		ShotMeta m = shot().meta;
		if (m.dimension == null || !XaeroBridge.isCurrentPlace(shot().file, m)) {
			shareStatus = Component.translatable("smartshots.viewer.map.elsewhere");
			shareOk = false;
			shareAt = System.currentTimeMillis();
			return;
		}
		if (!XaeroBridge.openMap(this, (int) Math.floor(m.x), (int) Math.floor(m.z))) {
			shareStatus = Component.translatable("smartshots.viewer.map.failed");
			shareOk = false;
			shareAt = System.currentTimeMillis();
		}
	}

	/** A saved Xaero waypoint where the shot was taken (only for the world and dimension being played). */
	public void addWaypoint() {
		if (shots.isEmpty() || !XaeroBridge.minimapLoaded()) {
			return;
		}
		ShotMeta m = shot().meta;
		shareOk = false;
		shareAt = System.currentTimeMillis();
		if (m.dimension == null || !XaeroBridge.isCurrentPlace(shot().file, m)) {
			shareStatus = Component.translatable("smartshots.viewer.waypoint.elsewhere");
			return;
		}
		switch (XaeroBridge.addWaypoint(m)) {
			case ADDED -> {
				shareStatus = Component.translatable("smartshots.viewer.waypoint.added", XaeroBridge.waypointName(m));
				shareOk = true;
			}
			case EXISTS -> {
				shareStatus = Component.translatable("smartshots.viewer.waypoint.exists");
				shareOk = true;
			}
			case FAILED -> shareStatus = Component.translatable("smartshots.viewer.waypoint.failed");
		}
	}

	public void openNote() {
		minecraft.gui.setScreen(new NoteScreen(this, shot()));
	}

	private void updateFavButton() {
		if (favButton != null && !shots.isEmpty()) {
			boolean fav = shot().meta.favorite;
			favButton.setIcon(fav ? Ui.STAR : Ui.STAR_EMPTY).setIconColor(fav ? Theme.GOLD : Theme.TEXT_DIM);
		}
	}

	private void toggleFavorite() {
		ShotMeta m = shot().meta;
		m.favorite = !m.favorite;
		ScreenshotStore.updateMeta(shot().file, m);
		updateFavButton();
	}

	void saveNote(String note) {
		shot().meta.note = note;
		ScreenshotStore.updateMeta(shot().file, shot().meta);
		GalleryScreen.markDirty();
	}

	public void confirmDelete() {
		Library.Shot s = shot();
		minecraft.gui.setScreen(new ConfirmDeleteScreen(this, s, () -> {
			Textures.forget(s.file);
			ScreenshotStore.delete(s.file, () -> {
				GalleryScreen.markDirty();
						if (GalleryScreen.library != null) {
					GalleryScreen.library.shots.remove(s);
					s.location.shots.remove(s);
				}
			});
			shots.remove(s);
			if (shots.isEmpty()) {
				gallery.refreshAfterEdit();
				minecraft.gui.setScreen(gallery);
				return;
			}
			index = Math.min(index, shots.size() - 1);
			resetView();
			minecraft.gui.setScreen(this);
		}));
	}

	/** Background work changed a shot's metadata; update our copies the gallery didn't cover. */
	void onMetaUpdated(java.nio.file.Path file, java.util.function.Consumer<ShotMeta> change, java.util.Set<ShotMeta> done) {
		for (Library.Shot s : shots) {
			if (s.file.equals(file) && done.add(s.meta)) {
				change.accept(s.meta);
				s.refreshDoc();
			}
		}
	}

	private void go(int delta) {
		if (shots.isEmpty()) {
			return;
		}
		index = Math.floorMod(index + delta, shots.size());
		attachedOn = false; // every shot opens as the photo
		pendingIntro = null;
		rebuildWidgets();
		resetView();
		pendingPick = null;
		updateFavButton();
	}

	private void resetView() {
		zoom = 1;
		panX = 0;
		panY = 0;
		infoScroll = 0;
	}

	@Override
	public void onClose() {
		releasePano();
		Highlights.releaseAll();
		gallery.refreshAfterEdit();
		minecraft.gui.setScreen(returnTo != null ? returnTo : gallery);
	}

	private void search(String query) {
		releasePano();
		Highlights.releaseAll();
		gallery.searchFor(query + " ");
		minecraft.gui.setScreen(gallery);
	}

	// ------------------------------------------------------------------ rendering

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		g.fill(0, 0, width, height, 0xFF0A0B0E);
	}

	/**
	 * {x, y, w, h} of the visible (cropped) image, the area {x, y, w, h}, and where the whole
	 * uncropped image goes {x, y, w, h}.
	 */
	private int[] imageRect(Textures.Tex tex) {
		int areaX = 10;
		int areaY = TOP_H + 4;
		int areaW = width - infoW - 20;
		int areaH = height - areaY - 10;
		float[] c = crop(tex);
		float cw = c == null ? 1 : c[2] - c[0];
		float ch = c == null ? 1 : c[3] - c[1];
		float imgAspect = tex.width * cw / Math.max(1f, tex.height * ch);
		int w = areaW;
		int h = Math.round(w / imgAspect);
		if (h > areaH) {
			h = areaH;
			w = Math.round(h * imgAspect);
		}
		w = Math.round(w * zoom);
		h = Math.round(h * zoom);
		int x = areaX + (areaW - w) / 2 + (int) panX;
		int y = areaY + (areaH - h) / 2 + (int) panY;
		if (c == null) {
			return new int[]{x, y, w, h, areaX, areaY, areaW, areaH, x, y, w, h};
		}
		int fw = Math.round(w / cw);
		int fh = Math.round(h / ch);
		return new int[]{x, y, w, h, areaX, areaY, areaW, areaH, x - Math.round(c[0] * fw), y - Math.round(c[1] * fh), fw, fh};
	}

	/** The crop to apply when drawing {@code tex}: the full image is uncropped, the thumbnail already is. */
	private float[] crop(Textures.Tex tex) {
		if (shots.isEmpty() || !tex.fullSize) {
			return null;
		}
		return EditOp.crop(shot().meta.edits);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		if (shots.isEmpty()) {
			super.extractRenderState(g, mouseX, mouseY, a);
			return;
		}
		Library.Shot s = shot();
		ShotMask mask = viewerMask();
		if (pendingPick != null && System.currentTimeMillis() - pendingPickAt > PICK_DELAY_MS) {
			String k = pendingPick;
			pendingPick = null;
			if (Highlights.has(k)) {
				toggleHighlight(k);
			}
		}

		// Top bar
		int tx = 34;
		String date = ShotInfo.dateTime(s.meta.time);
		g.text(font, date, tx, 12, Theme.TEXT, false);
		tx += font.width(date) + 8;
		Trigger t = s.meta.trigger();
		Ui.icon(g, Ui.DOT, tx, 13, 5, 5, t.color);
		g.text(font, t.label(), tx + 8, 12, Theme.TEXT_DIM, false);
		tx += font.width(t.label()) + 16;
		String counter = (index + 1) + " / " + shots.size();
		g.text(font, counter, tx, 12, Theme.TEXT_FAINT, false);
		boolean copyFresh = System.currentTimeMillis() - imageCopyAt < 2500;
		boolean busy = ShareService.busy(s.file);
		if (busy || shareStatus != null && System.currentTimeMillis() - shareAt < 4000) {
			int sx = tx + font.width(counter) + 12;
			int maxW = (shareButton != null ? Math.min(shareButton.getX(), favButton.getX()) : width) - sx - 6;
			Component msg = busy ? Component.translatable("smartshots.share.uploading", ShareService.serviceName()) : shareStatus;
			g.text(font, Ui.ellipsize(font, msg.getString(), maxW), sx, 12, busy ? Theme.TEXT_DIM : shareOk ? Theme.GREEN : Theme.DANGER, false);
		} else if (copyFresh) {
			String msg = Component.translatable(imageCopyOk ? "smartshots.copy.ok" : "smartshots.copy.fail").getString();
			g.text(font, msg, tx + font.width(counter) + 12, 12, imageCopyOk ? Theme.GREEN : Theme.DANGER, false);
		}
		if (copyButton != null) {
			copyButton.setIcon(copyFresh && imageCopyOk ? Ui.CHECK : Ui.COPY)
				.setIconColor(copyFresh ? (imageCopyOk ? Theme.GREEN : Theme.DANGER) : Theme.TEXT_DIM);
		}

		// Image (hi-res when ready, the thumbnail meanwhile). The full image is the pristine one with
		// the edits drawn in; outlines are separate overlays so toggling is instant, and the crop
		// is applied here (the scissor shows only the cropped part of the full image).
		int areaCx = (width - infoW) / 2;
		PanoramaView pv = pano();
		if (pv != null && pendingIntro != null && (pv.ready() || pv.failed())) {
			if (pv.ready()) {
				pv.intro(pendingIntro);
			}
			pendingIntro = null;
		}
		boolean photoWhileLoading = pv != null && pendingIntro != null && !pv.ready();
		Textures.Tex img = pv != null && !photoWhileLoading ? null : currentTex();
		if (pv != null && !photoWhileLoading) {
			int ax = 10;
			int ay = TOP_H + 4;
			int aw = width - infoW - 20;
			int ah = height - ay - 10;
			if (pv.ready()) {
				List<dev.vadyanik.smartshots.storage.Outlines.Region> regions = new ArrayList<>();
				if (mask != null) {
					for (String key : highlightList()) {
						var r = Highlights.region(key, false);
						if (r != null) {
							regions.add(r);
						}
					}
				}
				pv.setOverlays(regions);
				g.enableScissor(ax, ay, ax + aw, ay + ah);
				pv.draw(g, font, ax, ay, aw, ah, mouseX, mouseY);
				g.disableScissor();
				String hint = Component.translatable("smartshots.pano.hint").getString();
				if (!pv.transitioning() && font.width(hint) + 12 < aw - Mth.clamp(aw / 4, 96, 200) - 24) {
					Ui.rect(g, ax + 6, ay + ah - 20, font.width(hint) + 10, 14, 0x90000000);
					g.text(font, hint, ax + 11, ay + ah - 17, Theme.TEXT_DIM, false);
				}
			} else if (pv.failed()) {
				g.centeredText(font, Component.translatable("smartshots.viewer.failed"), areaCx, height / 2, Theme.DANGER);
			} else {
				Textures.Tex thumb = Textures.thumb(s.file);
				if (thumb.ready()) {
					Textures.drawCover(g, thumb, ax, ay, aw, ah);
					g.fill(ax, ay, ax + aw, ay + ah, 0x60000000);
				}
				g.centeredText(font, Component.translatable("smartshots.gallery.loading"), areaCx, height / 2, Theme.TEXT);
			}
		} else if (img.ready()) {
			int[] r = imageRect(img);
			int sx0 = Math.max(r[4], r[0]);
			int sy0 = Math.max(r[5], r[1]);
			int sx1 = Math.min(r[4] + r[6], r[0] + r[2]);
			int sy1 = Math.min(r[5] + r[7], r[1] + r[3]);
			g.enableScissor(sx0, sy0, Math.max(sx0, sx1), Math.max(sy0, sy1));
			Textures.drawStretched(g, img, r[8], r[9], r[8] + r[10], r[9] + r[11]);
			if (mask != null && img.fullSize) { // the thumbnail already has them baked in
				for (String key : s.meta.highlights != null ? s.meta.highlights : List.<String>of()) {
					Highlights.draw(g, Highlights.overlay(key, false), r[8], r[9], r[10], r[11]);
				}
			}
			g.disableScissor();
			zoomPill = null;
			if (zoom != 1) {
				String z = Math.round(zoom * 100) + "%";
				zoomPill = new int[]{r[4] + 6, r[5] + r[7] - 20, font.width(z) + 10, 14};
				if (mouseX >= zoomPill[0] && mouseX < zoomPill[0] + zoomPill[2] && mouseY >= zoomPill[1] && mouseY < zoomPill[1] + zoomPill[3]) {
					g.setTooltipForNextFrame(font, Component.translatable("smartshots.viewer.zoom_reset"), mouseX, mouseY);
				}
				Ui.rect(g, r[4] + 6, r[5] + r[7] - 20, font.width(z) + 10, 14, 0xC0000000);
				g.text(font, z, r[4] + 11, r[5] + r[7] - 17, Theme.TEXT, false);
			}
		} else if (img.failed()) {
			g.centeredText(font, Component.translatable("smartshots.viewer.failed"), areaCx, height / 2, Theme.DANGER);
		} else {
			g.centeredText(font, Component.translatable("smartshots.gallery.loading"), areaCx, height / 2, Theme.TEXT_FAINT);
		}

		// Prev / next
		int areaW = width - infoW;
		if (shots.size() > 1) {
			arrow(g, 10, Ui.ARROW_LEFT, mouseX < 44 && mouseY > TOP_H && mouseX < areaW);
			arrow(g, areaW - 38, Ui.ARROW_RIGHT, mouseX > areaW - 44 && mouseX < areaW && mouseY > TOP_H);
		}

		if (showInfo) {
			renderInfo(g, s, mask, mouseX, mouseY);
		}
		super.extractRenderState(g, mouseX, mouseY, a);
	}

	private Textures.Tex currentTex() {
		Textures.Tex full = Textures.full(shot().file, shot().meta.edits);
		return full.ready() ? full : Textures.thumb(shot().file);
	}

	private boolean inArrowZone(double mx, double my) {
		int areaW = width - infoW;
		return shots.size() > 1 && my > TOP_H && (mx < 44 || mx > areaW - 44 && mx < areaW);
	}

	/** The most specific mask key under a screen point, or null. */
	private String keyAt(double mx, double my) {
		ShotMask mask = viewerMask();
		if (pano != null && sphereActive()) {
			if (mask == null || my <= TOP_H || mx >= width - infoW || !pano.ready()) {
				return null;
			}
			double[] uv = pano.equirectAt(mx, my);
			return uv == null ? null : mask.keyAt((int) Math.floor(uv[0] * mask.width), (int) Math.floor(uv[1] * mask.height));
		}
		Textures.Tex tex = currentTex();
		if (mask == null || !tex.ready() || my <= TOP_H || mx >= width - infoW) {
			return null;
		}
		int[] r = imageRect(tex);
		if (mx < r[4] || my < r[5] || mx >= r[4] + r[6] || my >= r[5] + r[7]
			|| mx < r[0] || my < r[1] || mx >= r[0] + r[2] || my >= r[1] + r[3]) {
			return null;
		}
		double u = (mx - r[8]) / r[10];
		double v = (my - r[9]) / r[11];
		if (u < 0 || v < 0 || u >= 1 || v >= 1) {
			return null;
		}
		return mask.keyAt((int) (u * mask.width), (int) (v * mask.height));
	}

	private void arrow(GuiGraphicsExtractor g, int x, Identifier icon, boolean hover) {
		int cy = (TOP_H + height) / 2;
		Ui.rect(g, x, cy - 14, 28, 28, hover ? 0xC0000000 : 0x60000000);
		Ui.iconCentered(g, icon, x, cy - 14, 28, 28, hover ? Theme.TEXT : Theme.TEXT_DIM);
	}

	private void renderInfo(GuiGraphicsExtractor g, Library.Shot s, ShotMask mask, int mouseX, int mouseY) {
		int x0 = width - infoW;
		g.fill(x0, 0, width, height, Theme.SURFACE);
		g.verticalLine(x0, 0, height, Theme.BORDER);
		tagChips.clear();
		g.enableScissor(x0, TOP_H, width, height);
		int pad = 12;
		int x = x0 + pad;
		int w = infoW - pad * 2;
		int y = TOP_H + 6 - (int) infoScroll;
		int startY = y;
		ShotMeta m = infoMeta(s);

		y = section(g, x, y, "smartshots.info.where");
		y = wrapped(g, ShotInfo.where(s), x, y, w, Theme.TEXT);
		if (m.dimension != null) {
			String coords = String.format("%.0f, %.0f, %.0f", m.x, m.y, m.z);
			boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + 12;
			boolean copied = System.currentTimeMillis() - copiedAt < 1500;
			Ui.icon(g, copied ? Ui.CHECK : Ui.COPY, x, y + (copied ? 2 : 0), 9, copied ? 6 : 9, copied ? Theme.GREEN : hover ? Theme.ACCENT : Theme.TEXT_FAINT);
			g.text(font, coords, x + 14, y + 1, hover ? Theme.ACCENT : Theme.TEXT_DIM, false);
			tagChips.add(new TagChip(x, y, w, 12, "\u0000copy", null));
			y += 14;
		}
		if (m.biome != null) {
			y = chipRow(g, m, x, y + 2, w, List.of(new ChipData(Names.biome(m.biome), "biome:" + Highlights.shortId(m.biome), Theme.MINT, null)), mouseX, mouseY);
		}
		y += 8;

		if (!m.advancements.isEmpty()) {
			y = section(g, x, y, "smartshots.info.advancements");
			List<ChipData> adv = new ArrayList<>();
			for (String a : m.advancements) {
				adv.add(new ChipData(a, "adv:" + Highlights.quote(a), Theme.GOLD, null));
			}
			y = chipRow(g, m, x, y, w, adv, mouseX, mouseY) + 8;
		}

		// Things on the shot: each chip can be outlined on the image.
		List<ChipData> players = new ArrayList<>();
		for (String p : m.players) {
			String key = ShotMask.PLAYER + p;
			players.add(new ChipData(p, Highlights.query(key), Highlights.color(key), key, PlayerNames.styled(m, p)));
		}
		List<ChipData> entities = new ArrayList<>();
		// Mobs renamed with a name tag first: each one is its own chip.
		java.util.Set<String> namedTags = new java.util.HashSet<>();
		for (String n : m.named != null ? m.named : List.<String>of()) {
			String key = ShotMask.NAMED + n;
			entities.add(keyChip(key, ShotMask.namedName(n), m));
			namedTags.add("name:" + ShotMask.namedName(n));
		}
		for (Map.Entry<String, Integer> e : m.entities.entrySet()) {
			if (e.getKey().equals("minecraft:player")) {
				continue;
			}
			entities.add(keyChip(ShotMask.ENTITY + e.getKey(), Names.entity(e.getKey(), m.names) + count(e.getValue()), m));
		}
		List<ChipData> items = new ArrayList<>();
		if (m.items != null) {
			for (Map.Entry<String, Integer> e : m.items.entrySet()) {
				items.add(keyChip(ShotMask.ITEM + e.getKey(), Names.item(e.getKey(), m.names) + count(e.getValue()), m));
			}
		}
		List<ChipData> blocks = new ArrayList<>();
		for (String id : m.blocks.keySet()) {
			if (blocks.size() >= 300) {
				break;
			}
			Integer n = m.blockCounts != null ? m.blockCounts.get(id) : null;
			blocks.add(keyChip(ShotMask.BLOCK + id, Names.block(id, m.names) + (n != null ? count(n) : ""), m));
		}
		boolean signs = m.signs != null && !m.signs.isEmpty();

		if (!players.isEmpty() || !entities.isEmpty() || !items.isEmpty() || !blocks.isEmpty() || signs) {
			if (mask != null) {
				y = wrapped(g, Component.translatable("smartshots.info.hint").getString(), x, y, w, Theme.TEXT_FAINT) + 4;
			} else if (Highlights.unavailable(maskTarget(), s.meta.time)) {
				y = wrapped(g, Component.translatable("smartshots.info.no_mask").getString(), x, y, w, Theme.TEXT_FAINT) + 4;
			}
		}
		if (!players.isEmpty()) {
			y = section(g, x, y, "smartshots.info.players", players.size());
			y = chipRow(g, m, x, y, w, players, mouseX, mouseY, "players") + 4;
			// Where each of them stood; click opens the player's profile.
			for (String p : m.players) {
				double[] pos = m.playerPos(p);
				List<String> held = m.playerItems(p);
				if (pos == null && held == null && m.playerGear(p) == null) {
					continue;
				}
				boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + 12 && mouseY > TOP_H;
				String c = pos == null ? "" : String.format(java.util.Locale.ROOT, "%.0f, %.0f, %.0f", pos[0], pos[1], pos[2]);
				int cw = font.width(c);
				g.text(font, c, x + w - cw, y + 2, hover ? Theme.ACCENT : Theme.alpha(Theme.CYAN, 0.8f), false);
				// Items in hand right after the name (main hand, then off hand).
				int icons = 0;
				if (held != null) {
					for (String id : held) {
						if (!id.isEmpty()) {
							icons++;
						}
					}
				}
				String nameText = Ui.ellipsize(font, p, w - cw - 8 - icons * 11);
				g.text(font, nameText, x, y + 2, hover ? Theme.TEXT : Theme.TEXT_DIM, false);
				int ix = x + font.width(nameText) + 3;
				List<Component> tip = new ArrayList<>();
				tip.add(Component.literal(p).withStyle(net.minecraft.ChatFormatting.WHITE));
				if (held != null) {
					for (int h = 0; h < 2; h++) {
						if (!held.get(h).isEmpty()) {
							ChipIcons.draw(g, ShotMask.ITEM + held.get(h), m, ix, y + 1, 10);
							ix += 11;
						}
					}
				}
				tip.addAll(dev.vadyanik.smartshots.storage.Gear.lines(m, p));
				if (pos != null) {
					tip.add(Component.literal(c).withColor(Theme.CYAN));
				}
				tip.add(Component.translatable("smartshots.profile.open_profile").withColor(Theme.TEXT_FAINT));
				if (hover) {
					g.setComponentTooltipForNextFrame(font, tip, mouseX, mouseY);
				}
				tagChips.add(new TagChip(x, y, w, 12, "\u0000profile:" + p, null));
				y += 12;
			}
			y += 4;
		}
		if (!entities.isEmpty()) {
			y = section(g, x, y, "smartshots.info.entities", entities.size());
			y = chipRow(g, m, x, y, w, entities, mouseX, mouseY, "entities") + 8;
		}
		if (!items.isEmpty()) {
			y = section(g, x, y, "smartshots.info.items", items.size());
			y = chipRow(g, m, x, y, w, items, mouseX, mouseY, "items") + 8;
		}
		if (!blocks.isEmpty()) {
			y = section(g, x, y, "smartshots.info.blocks", blocks.size());
			y = chipRow(g, m, x, y, w, blocks, mouseX, mouseY, "blocks") + 8;
		}

		if (signs) {
			y = section(g, x, y, "smartshots.info.signs");
			for (String text : m.signs) {
				String key = ShotMask.SIGN + text;
				List<net.minecraft.util.FormattedCharSequence> lines = font.split(Component.literal("“" + text + "”"), w - 12);
				int bh = lines.size() * 10 + 6;
				boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + bh && mouseY > TOP_H;
				boolean selected = highlighted(m, key);
				Ui.rect(g, x, y, w, bh, hover || selected ? Theme.SURFACE_3 : Theme.SURFACE_2);
				if (selected) {
					Ui.border(g, x, y, w, bh, Highlights.SIGN_COLOR);
				}
				g.fill(x, y + 1, x + 2, y + bh - 1, Highlights.SIGN_COLOR);
				int ly = y + 4;
				for (var line : lines) {
					g.text(font, line, x + 8, ly, hover || selected ? Theme.TEXT : Theme.TEXT_DIM, false);
					ly += 10;
				}
				tagChips.add(new TagChip(x, y, w, bh, Highlights.query(key), key));
				y += bh + 3;
			}
			y += 6;
		}

		if (m.chat != null && !m.chat.isEmpty()) {
			y = section(g, x, y, "smartshots.info.chat");
			for (String text : m.chat) {
				List<FormattedCharSequence> lines = font.split(Component.literal(text), w - 8);
				int bh = lines.size() * 10 + 4;
				boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + bh && mouseY > TOP_H;
				if (hover) {
					Ui.rect(g, x, y, w, bh, Theme.SURFACE_2);
				}
				int ly = y + 2;
				for (var line : lines) {
					g.text(font, line, x + 4, ly, hover ? Theme.TEXT : Theme.TEXT_DIM, false);
					ly += 10;
				}
				String q = text.length() > 40 ? text.substring(0, 40) : text;
				tagChips.add(new TagChip(x, y, w, bh, "chat:\"" + q.replace("\"", "") + "\"", null));
				y += bh + 1;
			}
			y += 8;
		}

		if (m.tags.stream().anyMatch(tg -> !namedTags.contains(tg))) {
			y = section(g, x, y, "smartshots.info.tags");
			List<ChipData> tags = new ArrayList<>();
			for (String tg : m.tags) {
				if (namedTags.contains(tg)) {
					continue; // shown as a mob chip
				}
				tags.add(new ChipData(Names.tag(tg), "tag:" + Highlights.quote(tg), Theme.TEXT_DIM, null));
			}
			y = chipRow(g, m, x, y, w, tags, mouseX, mouseY, "tags") + 8;
		}

		if (!m.note.isBlank()) {
			y = section(g, x, y, "smartshots.info.note");
			y = wrapped(g, m.note, x, y, w, Theme.TEXT) + 8;
		}

		y = section(g, x, y, "smartshots.info.file");
		y = wrapped(g, s.file.getFileName().toString(), x, y, w, Theme.TEXT_FAINT);
		if (m.width > 0) {
			g.text(font, m.width + " × " + m.height, x, y, Theme.TEXT_FAINT, false);
			y += 11;
		}
		g.disableScissor();
		infoContentH = y - startY + 12;
	}

	/** {@code key} is a {@link ShotMask} key when the chip stands for something outlinable. */
	private record ChipData(String label, String query, int color, String key, Component styled) {
		ChipData(String label, String query, int color, String key) {
			this(label, query, color, key, null);
		}
	}

	private static ChipData keyChip(String key, String label, ShotMeta m) {
		return new ChipData(label, Highlights.query(key), Highlights.color(key), key);
	}

	private static String count(int n) {
		return n > 1 ? "  " + n : "";
	}

	private static boolean highlighted(ShotMeta m, String key) {
		return m.highlights != null && m.highlights.contains(key);
	}

	private int section(GuiGraphicsExtractor g, int x, int y, String key) {
		g.text(font, Component.translatable(key).getString().toUpperCase(GalleryScreen.gameLocale()), x, y, Theme.TEXT_FAINT, false);
		return y + 12;
	}

	/** A section title with the number of things in it. */
	private int section(GuiGraphicsExtractor g, int x, int y, String key, int count) {
		String title = Component.translatable(key).getString().toUpperCase(GalleryScreen.gameLocale());
		g.text(font, title, x, y, Theme.TEXT_FAINT, false);
		if (count > 1) {
			g.text(font, String.valueOf(count), x + font.width(title) + 5, y, Theme.alpha(Theme.TEXT_FAINT, 0.7f), false);
		}
		return y + 12;
	}

	private int wrapped(GuiGraphicsExtractor g, String text, int x, int y, int w, int color) {
		for (var line : font.split(Component.literal(text), w)) {
			g.text(font, line, x, y, color, false);
			y += 10;
		}
		return y + 2;
	}

	private int chipRow(GuiGraphicsExtractor g, ShotMeta m, int x0, int y, int w, List<ChipData> chips, int mouseX, int mouseY) {
		return chipRow(g, m, x0, y, w, chips, mouseX, mouseY, null);
	}

	/** Chip width as {@link #chipRow} lays it out. */
	private int chipWidth(ChipData c, int w) {
		boolean pic = c.key != null && ChipIcons.has(c.key);
		int lead = pic ? 3 + ICON + 4 : 13;
		int cw = (c.styled != null ? font.width(c.styled.getVisualOrderText()) : font.width(c.label)) + lead + 5;
		return Math.min(cw, w);
	}

	/**
	 * Lays out chips in rows. With a {@code section} id, a list longer than {@link #COLLAPSED_ROWS}
	 * rows is cut there and ends with a "N more" chip; clicking it expands the section (and back).
	 */
	private int chipRow(GuiGraphicsExtractor g, ShotMeta m, int x0, int y, int w, List<ChipData> chips, int mouseX, int mouseY, String section) {
		String toggle = null;
		if (section != null) {
			// Which row each chip lands on.
			int rows = 1;
			int x = x0;
			int[] rowOf = new int[chips.size()];
			int[] widths = new int[chips.size()];
			for (int i = 0; i < chips.size(); i++) {
				int cw = widths[i] = chipWidth(chips.get(i), w);
				if (x + cw > x0 + w && x != x0) {
					x = x0;
					rows++;
				}
				rowOf[i] = rows - 1;
				x += cw + 3;
			}
			if (rows > COLLAPSED_ROWS) {
				int keep = 0;
				while (keep < chips.size() && rowOf[keep] < COLLAPSED_ROWS) {
					keep++;
				}
				// Room for the "more" chip at the end of the last row.
				String more = null;
				while (keep > 0) {
					more = Component.translatable("smartshots.info.more", chips.size() - keep).getString();
					int end = x0;
					for (int i = 0; i < keep; i++) {
						if (rowOf[i] == COLLAPSED_ROWS - 1) {
							end += widths[i] + 3;
						}
					}
					if (rowOf[keep - 1] < COLLAPSED_ROWS - 1 || end + font.width(more) + 10 <= x0 + w) {
						break;
					}
					keep--;
				}
				// Hiding just one or two isn't worth a click.
				if (chips.size() - keep >= MIN_HIDDEN) {
					if (expanded.contains(section)) {
						toggle = Component.translatable("smartshots.info.collapse").getString();
					} else {
						toggle = more;
						chips = chips.subList(0, keep);
					}
				}
			}
		}
		int x = x0;
		int h = CHIP_H;
		for (ChipData c : chips) {
			boolean pic = c.key != null && ChipIcons.has(c.key);
			// left padding + picture/dot + gap ... right padding
			int lead = pic ? 3 + ICON + 4 : 13;
			String label = c.label;
			FormattedCharSequence styled = c.styled != null ? c.styled.getVisualOrderText() : null;
			int cw = (styled != null ? font.width(styled) : font.width(label)) + lead + 5;
			if (cw > w) {
				if (styled != null) {
					styled = PlayerNames.fit(font, c.styled, w - lead - 5);
				} else {
					label = Ui.ellipsize(font, label, w - lead - 5);
				}
				cw = w;
			}
			if (x + cw > x0 + w && x != x0) {
				x = x0;
				y += h + 3;
			}
			boolean overChip = mouseX >= x && mouseX < x + cw && mouseY >= y && mouseY < y + h && mouseY > TOP_H;
			// The mask is loaded but has no pixels for it: listed (met nearby, behind a wall...) yet not visible.
			boolean absent = c.key != null && Highlights.loaded() && !Highlights.has(c.key);
			boolean hover = overChip;
			if (overChip && absent) {
				g.setTooltipForNextFrame(font, font.split(Component.translatable("smartshots.info.not_on_shot"), 200), mouseX, mouseY);
			} else if (overChip && styled != null) {
				g.setTooltipForNextFrame(font, Component.literal(c.label), mouseX, mouseY); // the plain nick
			}
			boolean selected = c.key != null && highlighted(m, c.key);
			Ui.rect(g, x, y, cw, h, hover || selected ? Theme.SURFACE_3 : Theme.SURFACE_2);
			if (selected) {
				Ui.border(g, x, y, cw, h, c.color);
			}
			if (pic) {
				ChipIcons.draw(g, c.key, m, x + 3, y + (h - ICON) / 2, ICON);
			} else {
				Ui.icon(g, Ui.DOT, x + 5, y + (h - 5) / 2, 5, 5, c.color);
			}
			int textColor = absent ? Theme.TEXT_FAINT : hover || selected ? Theme.TEXT : Theme.TEXT_DIM;
			if (styled != null && !absent) {
				g.text(font, styled, x + lead, y + (h - 8) / 2, textColor, false);
			} else {
				g.text(font, styled != null ? styled : Component.literal(label).getVisualOrderText(), x + lead, y + (h - 8) / 2, textColor, false);
			}
			tagChips.add(new TagChip(x, y, cw, h, c.query, c.key));
			x += cw + 3;
		}
		if (toggle != null) {
			int cw = font.width(toggle) + 10;
			if (x + cw > x0 + w && x != x0) {
				x = x0;
				y += h + 3;
			}
			boolean hover = mouseX >= x && mouseX < x + cw && mouseY >= y && mouseY < y + h && mouseY > TOP_H;
			Ui.rect(g, x, y, cw, h, hover ? Theme.SURFACE_3 : Theme.alpha(Theme.ACCENT, 0.12f));
			g.text(font, toggle, x + 5, y + (h - 8) / 2, hover ? Theme.TEXT : Theme.ACCENT, false);
			tagChips.add(new TagChip(x, y, cw, h, "\u0000more:" + section, null));
		}
		return y + h + 2;
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		double mx = event.x();
		double my = event.y();
		int button = event.button();
		if (shots.isEmpty()) {
			return false;
		}
		if (showInfo && mx >= width - infoW && my > TOP_H) {
			for (TagChip c : tagChips) {
				if (c.hit(mx, my)) {
					if (c.query.startsWith("\u0000more:")) {
						if (button != InputConstants.MOUSE_BUTTON_LEFT) {
							return false;
						}
						Button.playButtonClickSound(minecraft.getSoundManager());
						String section = c.query.substring(6);
						if (!expanded.remove(section)) {
							expanded.add(section);
						}
						return true;
					}
					String profileNick = c.query.startsWith("\u0000profile:") ? c.query.substring(9)
						: c.key != null && ShotMask.kind(c.key).equals(ShotMask.PLAYER) && button == InputConstants.MOUSE_BUTTON_RIGHT
						? ShotMask.value(c.key) : null;
					if (profileNick != null) {
						if (button != InputConstants.MOUSE_BUTTON_LEFT && button != InputConstants.MOUSE_BUTTON_RIGHT) {
							return false;
						}
						Button.playButtonClickSound(minecraft.getSoundManager());
						Highlights.releaseAll();
						minecraft.gui.setScreen(new PlayerProfileScreen(gallery, this, profileNick));
						return true;
					}
					if (c.query.equals("\u0000copy")) {
						if (button != InputConstants.MOUSE_BUTTON_LEFT) {
							return false;
						}
						Button.playButtonClickSound(minecraft.getSoundManager());
						ShotMeta m = shot().meta;
						minecraft.keyboardHandler.setClipboard(String.format("%.0f %.0f %.0f", m.x, m.y, m.z));
						copiedAt = System.currentTimeMillis();
						return true;
					}
					if (button != InputConstants.MOUSE_BUTTON_LEFT) {
						return false;
					}
					// Shift+LMB searches every shot; a plain click only outlines the thing on this one.
					if (event.hasShiftDown()) {
						Button.playButtonClickSound(minecraft.getSoundManager());
						search(c.query);
						return true;
					}
					if (Highlights.has(c.key)) {
						Button.playButtonClickSound(minecraft.getSoundManager());
						toggleHighlight(c.key);
						return true;
					}
					return false;
				}
			}
			return false;
		}
		int areaW = width - infoW;
		if (button == InputConstants.MOUSE_BUTTON_LEFT && inArrowZone(mx, my)) {
			go(mx < 44 ? -1 : 1);
			return true;
		}
		PanoramaView pv = pano();
		if (pv == null && zoomPill != null && button == InputConstants.MOUSE_BUTTON_LEFT && zoom != 1
			&& mx >= zoomPill[0] && mx < zoomPill[0] + zoomPill[2] && my >= zoomPill[1] && my < zoomPill[1] + zoomPill[3]) {
			Button.playButtonClickSound(minecraft.getSoundManager());
			resetView();
			return true;
		}
		if (pv != null && my > TOP_H && mx < areaW) {
			if (button == InputConstants.MOUSE_BUTTON_LEFT && pv.clickMini(mx, my)) {
				return true;
			}
			if (button == InputConstants.MOUSE_BUTTON_LEFT && pv.clickCompass(mx, my)) {
				Button.playButtonClickSound(minecraft.getSoundManager());
				pv.reset();
				return true;
			}
			if (doubleClick && button == InputConstants.MOUSE_BUTTON_LEFT) {
				pv.reset(); // back to what the player saw
				return true;
			}
			pressOnImage = true;
			pressButton = button;
			pressX = mx;
			pressY = my;
			pressMoved = false;
			dragging = button == InputConstants.MOUSE_BUTTON_LEFT;
			return true;
		}
		if (doubleClick && button == InputConstants.MOUSE_BUTTON_LEFT) {
			// The first click of the pair queued a pick: a double click zooms instead.
			pendingPick = null;
			if (zoom != 1) {
				resetView();
			} else {
				zoomAt(mx, my, 2.5f);
			}
			return true;
		}
		if (my > TOP_H && mx < areaW) {
			pressOnImage = true;
			pressButton = button;
			pressX = mx;
			pressY = my;
			pressMoved = false;
			dragging = button == InputConstants.MOUSE_BUTTON_LEFT;
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		boolean click = pressOnImage && !pressMoved && event.button() == pressButton;
		pressOnImage = false;
		dragging = false;
		if (click) {
			// A click without drag picks the thing under the cursor.
			String key = keyAt(event.x(), event.y());
			if (key != null && pressButton == InputConstants.MOUSE_BUTTON_MIDDLE && ShotMask.kind(key).equals(ShotMask.PLAYER)) {
				// Middle click on a player on the image: their profile.
				Button.playButtonClickSound(minecraft.getSoundManager());
				Highlights.releaseAll();
				minecraft.gui.setScreen(new PlayerProfileScreen(gallery, this, ShotMask.value(key)));
				return true;
			}
			if (key != null) {
				if (pressButton == InputConstants.MOUSE_BUTTON_RIGHT
					|| pressButton == InputConstants.MOUSE_BUTTON_LEFT && event.hasShiftDown()) {
					Button.playButtonClickSound(minecraft.getSoundManager());
					search(Highlights.query(key));
				} else if (pressButton == InputConstants.MOUSE_BUTTON_LEFT) {
					pendingPick = key;
					pendingPickAt = System.currentTimeMillis();
				}
				return true;
			}
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (pressOnImage && !pressMoved && Math.hypot(event.x() - pressX, event.y() - pressY) > DRAG_SLOP) {
			pressMoved = true;
		}
		if (dragging && pano != null && sphereActive()) {
			pano.drag(dx, dy, height - (TOP_H + 4) - 10);
			return true;
		}
		if (dragging && zoom > 1) {
			panX += dx;
			panY += dy;
			clampPan();
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		if (showInfo && x >= width - infoW) {
			int viewH = height - TOP_H;
			infoScroll = Mth.clamp(infoScroll - scrollY * 16, 0, Math.max(0, infoContentH - viewH));
			return true;
		}
		PanoramaView pv = pano();
		if (pv != null) {
			pv.zoom(scrollY);
			return true;
		}
		zoomAt(x, y, (float) (zoom * Math.pow(1.2, scrollY)));
		return true;
	}

	private void zoomAt(double mx, double my, float newZoom) {
		newZoom = Mth.clamp(newZoom, 1f, 8f);
		Textures.Tex tex = currentTex();
		if (!tex.ready()) {
			return;
		}
		int[] r = imageRect(tex);
		double cx = r[4] + r[6] / 2.0;
		double cy = r[5] + r[7] / 2.0;
		double relX = mx - cx - panX;
		double relY = my - cy - panY;
		double k = newZoom / zoom;
		panX -= relX * (k - 1);
		panY -= relY * (k - 1);
		zoom = newZoom;
		if (zoom == 1) {
			panX = panY = 0;
		}
		clampPan();
	}

	private void clampPan() {
		Textures.Tex tex = currentTex();
		if (!tex.ready()) {
			return;
		}
		int[] r = imageRect(tex);
		double maxX = Math.max(0, (r[2] - r[6]) / 2.0);
		double maxY = Math.max(0, (r[3] - r[7]) / 2.0);
		panX = Mth.clamp(panX, -maxX, maxX);
		panY = Mth.clamp(panY, -maxY, maxY);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (Hotkey.VIEWER_PREV.matches(event)) {
			go(-1);
		} else if (Hotkey.VIEWER_NEXT.matches(event)) {
			go(1);
		} else if (Hotkey.VIEWER_COPY.matches(event)) {
			copyImage();
		} else if (Hotkey.VIEWER_DELETE.matches(event)) {
			confirmDelete();
		} else if (Hotkey.VIEWER_FAVORITE.matches(event)) {
			toggleFavorite();
		} else if (Hotkey.VIEWER_EDIT.matches(event)) {
			openEditor();
		} else if (Hotkey.VIEWER_COMPARE.matches(event)) {
			openCompare();
		} else if (Hotkey.VIEWER_MAP.matches(event) && XaeroBridge.worldMapLoaded()) {
			openMap();
		} else if (Hotkey.VIEWER_WAYPOINT.matches(event) && XaeroBridge.minimapLoaded()) {
			addWaypoint();
		} else if (Hotkey.VIEWER_SHARE.matches(event)) {
			share();
		} else if (Hotkey.VIEWER_NOTE.matches(event)) {
			openNote();
		} else if (Hotkey.VIEWER_OPEN.matches(event) && !shots.isEmpty()) {
			Blaze3D.openPath(shot().file);
		} else if (Hotkey.VIEWER_FOLDER.matches(event) && !shots.isEmpty()) {
			Blaze3D.openPath(shot().file.getParent());
		} else if (Hotkey.VIEWER_RESET.matches(event)) {
			resetLook();
		} else if (Hotkey.VIEWER_FRAME.matches(event) && hasAttached() && attachedOn) {
			toggleFrame();
		} else if (Hotkey.VIEWER_SPHERE.matches(event) && hasSphere()) {
			toggleSphere();
		} else if (Hotkey.VIEWER_SAVE_VIEW.matches(event) && hasSphere()) {
			saveView(false);
		} else if (Hotkey.VIEWER_CONVERT.matches(event) && isPano()) {
			saveView(true);
		} else if (Hotkey.VIEWER_INFO.matches(event)) {
			showInfo = !showInfo;
			rebuildWidgets();
		} else {
			return super.keyPressed(event);
		}
		return true;
	}

	/** Zoom back to 100 %, or a panorama back to the view the player had. */
	private void resetLook() {
		PanoramaView pv = pano();
		if (pv != null) {
			pv.reset();
		} else {
			resetView();
		}
	}

	@Override
	public boolean isPauseScreen() {
		return true;
	}
}
