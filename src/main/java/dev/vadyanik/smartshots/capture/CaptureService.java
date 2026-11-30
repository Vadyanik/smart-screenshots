package dev.vadyanik.smartshots.capture;

import dev.vadyanik.smartshots.gui.ClipboardImage;

import dev.vadyanik.smartshots.share.ShareService;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.config.SmartShotsConfig;
import dev.vadyanik.smartshots.gui.ClipboardImage;
import dev.vadyanik.smartshots.gui.GalleryScreen;
import dev.vadyanik.smartshots.gui.ShotToast;
import dev.vadyanik.smartshots.share.ShareService;
import dev.vadyanik.smartshots.storage.Location;
import dev.vadyanik.smartshots.storage.Panorama;
import dev.vadyanik.smartshots.storage.ScreenshotStore;
import dev.vadyanik.smartshots.storage.ShotMeta;
import dev.vadyanik.smartshots.storage.Trigger;
import dev.vadyanik.smartshots.storage.WorldContext;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.joml.Matrix4f;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Takes screenshots inside the frame that is being rendered, so that image, depth and scene
 * metadata describe exactly the same moment.
 *
 * <p>{@link #capture} only queues a request. During the next frame ({@code GameRendererMixin}):
 * <ul>
 *   <li>after the level is rendered, before the hand / HUD pass: the camera matrices, entity
 *   boxes and the depth buffer are captured and the scene is analyzed. "Clean" shots (interval
 *   shots with "hide HUD") also take their color here: world only, no hand, HUD or GUI, so the
 *   player never sees the HUD flicker;</li>
 *   <li>between that frame and the next one (next client tick or next frame start, whichever
 *   comes first; the main target then holds the finished frame, exactly what vanilla F2 reads):
 *   all other shots take the full frame, GUI included (the advancement toast stays on
 *   advancement shots). Clean shots read it too, as a fallback for when the in-frame image
 *   comes out black.</li>
 * </ul>
 * If the level isn't rendered in that frame the shot falls back to a plain capture without mask.
 */
public final class CaptureService {
	public static final SystemToast.SystemToastId TOAST_ID = new SystemToast.SystemToastId(2500L);

	private static final List<Request> PENDING = new ArrayList<>();
	/** 360° panoramas, rendered between frames on the next tick ({@link PanoramaCapture}). */
	private static final List<Request> PANORAMAS = new ArrayList<>();
	/** Frame finished; the color is read between frames (see {@link #readFinishedFrames}). */
	private static final List<Request> FINISHED = new ArrayList<>();
	private static boolean inFrame;
	/** Depth grabbed this frame before the "always on top" pass cleared it, or null. */
	private static EarlyDepth earlyDepth;
	private static volatile boolean warnedBlackClean;

	private CaptureService() {
	}

	private static final class Request {
		final ShotMeta meta;
		final Location location;
		final boolean clean;
		boolean analyzed;
		boolean colorTaken;
		MaskJob mask;
		// Clean shots: the in-frame image and the end-of-frame fallback, both arrive on the render thread.
		NativeImage cleanImage;
		NativeImage frameImage;
		boolean cleanArrived;
		boolean frameArrived;

		/** Normal shot that gets a panorama attached (mode BOTH), else null. */
		Attach attach;
		/** Panorama request belonging to that normal shot, else null. */
		Request attachTo;
		/** Vertical FOV the frame was really rendered with (0 = unknown). */
		float viewFov;

		Request(ShotMeta meta, Location location, boolean clean) {
			this.meta = meta;
			this.location = location;
			this.clean = clean;
		}
	}

	/** True when we can sort the shot into a world folder. */
	public static boolean canCapture(Minecraft mc) {
		return mc.level != null && mc.player != null;
	}

	/** True while a requested shot waits for its frame. */
	public static boolean hasPending() {
		return !PENDING.isEmpty() || !FINISHED.isEmpty();
	}

	/** Whether shots of this trigger are taken as panoramas only (no normal shot; settings). */
	public static boolean wantsPanorama(Trigger trigger) {
		return SmartShotsConfig.get().panoramaMode(trigger) == SmartShotsConfig.PanoramaMode.ONLY;
	}

	/**
	 * A normal shot and the panorama taken right after it: when both are in, the panorama is
	 * written next to the shot ({@link Panorama#sidecar}) and noted in its metadata.
	 */
	private static final class Attach {
		private Path file;
		private boolean fileFailed;
		private int[] px;
		private int w;
		private int h;
		private Panorama.Info info;
		private boolean panoFailed;
		private boolean done;
		/** Mask of the panorama, or null. */
		MaskJob.Sphere sphere;

		synchronized void file(Path f) {
			if (f == null) {
				fileFailed = true;
			}
			file = f;
			finish();
		}

		synchronized void pano(int[] px, int w, int h, Panorama.Info info) {
			if (px == null) {
				panoFailed = true;
			}
			this.px = px;
			this.w = w;
			this.h = h;
			this.info = info;
			finish();
		}

		private void finish() {
			if (done || file == null && !fileFailed || px == null && !panoFailed) {
				return;
			}
			done = true;
			if (file == null || px == null) {
				if (sphere != null) {
					sphere.cancel();
				}
				return;
			}
			MaskJob.Sphere mask = sphere;
			Path shot = file;
			int[] pixels = px;
			int pw = w;
			int ph = h;
			Panorama.Info i = info;
			ScreenshotStore.IO.execute(() -> {
				try {
					Path side = Panorama.sidecar(shot);
					java.nio.file.Files.createDirectories(side.getParent());
					dev.vadyanik.smartshots.storage.PngWriter.writeAtomic(side, pixels, pw, ph,
						dev.vadyanik.smartshots.storage.PngWriter.LEVEL, Panorama.xmp(pw, ph, i.yaw != null ? i.yaw : 0));
				} catch (Exception e) {
					SmartShots.LOGGER.warn("Couldn't save the panorama of {}", shot, e);
					if (mask != null) {
						mask.cancel();
					}
					return;
				}
				java.util.function.Consumer<ShotMeta> change = m -> m.attachedPanorama = i;
				ScreenshotStore.updateMeta(shot, change, () -> Minecraft.getInstance().execute(
					() -> GalleryScreen.onMetaUpdated(shot, change)));
				if (mask != null) {
					Path side = Panorama.sidecar(shot);
					mask.onSaved(side, pw, ph, shot, m -> m.attachedPanorama != null ? m.attachedPanorama.scene : null);
				}
			});
		}
	}

	/**
	 * Capture the next rendered frame (or a panorama, as the settings say). Must be called on the
	 * render thread. Returns the new shot's metadata (still filling in), or null when nothing is taken.
	 *
	 * @param advancements titles of the advancements this shot celebrates (may be empty)
	 */
	public static ShotMeta capture(Minecraft mc, Trigger trigger, List<String> advancements, List<String> advancementIds) {
		SmartShotsConfig.PanoramaMode mode = SmartShotsConfig.get().panoramaMode(trigger);
		return capture(mc, trigger, advancements, advancementIds, mode == SmartShotsConfig.PanoramaMode.ONLY,
			mode == SmartShotsConfig.PanoramaMode.BOTH);
	}

	public static ShotMeta capture(Minecraft mc, Trigger trigger, List<String> advancements, List<String> advancementIds, boolean panorama) {
		return capture(mc, trigger, advancements, advancementIds, panorama, false);
	}

	/**
	 * @param panorama a panorama instead of a normal shot
	 * @param attach   a normal shot plus a panorama attached to it
	 */
	public static ShotMeta capture(Minecraft mc, Trigger trigger, List<String> advancements, List<String> advancementIds,
		boolean panorama, boolean attach) {
		if (!canCapture(mc)) {
			return null;
		}
		ShotMeta meta = new ShotMeta();
		meta.trigger = trigger.id;
		meta.time = System.currentTimeMillis();
		meta.advancements.addAll(advancements);
		meta.advancementIds.addAll(advancementIds);

		Location location;
		try {
			location = WorldContext.resolve(mc);
		} catch (Exception e) {
			SmartShots.LOGGER.warn("Couldn't resolve world folder", e);
			location = new Location(dev.vadyanik.smartshots.storage.Category.OTHER, ScreenshotStore.root(), "", ScreenshotStore.root(), "");
		}
		boolean clean = panorama || trigger == Trigger.AUTO && SmartShotsConfig.get().autoHideHud;
		if (!clean) {
			try {
				meta.chat = new ArrayList<>(ChatCapture.visible(mc));
			} catch (Exception e) {
				SmartShots.LOGGER.debug("Couldn't read the chat", e);
			}
		}
		Request request = new Request(meta, location, clean);
		(panorama ? PANORAMAS : PENDING).add(request);
		if (attach && !panorama) {
			request.attach = new Attach();
			Request pano = new Request(new ShotMeta(), location, true);
			pano.attachTo = request;
			PANORAMAS.add(pano); // taken between frames once the normal shot's frame is done
		}
		return meta;
	}

	/** A first-meeting shot ({@link PlayerMeet}): full frame, the met players recorded in the metadata. */
	static void captureMeeting(Minecraft mc, java.util.Map<java.util.UUID, String> met) {
		ShotMeta meta = capture(mc, Trigger.NEW_PLAYER, List.of(), List.of());
		if (meta != null) {
			PlayerMeet.tag(meta, met);
		}
	}

	/**
	 * A fan-list shot ({@link PlayerMeet}): fans in view again, tagged {@code fan:<nick>}; players
	 * under the median on the same shot get {@code balance:<nick>}.
	 */
	static void captureFan(Minecraft mc, java.util.Map<java.util.UUID, String> fans, java.util.Map<java.util.UUID, String> low) {
		ShotMeta meta = capture(mc, Trigger.FAN, List.of(), List.of());
		if (meta != null) {
			PlayerMeet.tag(meta, fans, "fan:");
			PlayerMeet.tag(meta, low, "balance:");
		}
	}

	/** A balance shot ({@link PlayerMeet}): players under the median, tagged {@code balance:<nick>}. */
	static void captureBalance(Minecraft mc, java.util.Map<java.util.UUID, String> low) {
		ShotMeta meta = capture(mc, Trigger.BALANCE, List.of(), List.of());
		if (meta != null) {
			PlayerMeet.tag(meta, low, "balance:");
		}
	}

	/** After the scene analysis of a request. */
	private static void analyzed(Minecraft mc, Request r) {
		if (r.meta.trigger() == Trigger.NEW_PLAYER) {
			try {
				PlayerMeet.afterAnalysis(mc, r.meta);
			} catch (Exception e) {
				SmartShots.LOGGER.warn("Couldn't record met players", e);
			}
		}
	}

	/** Main thread, every client tick. */
	public static void tick(Minecraft mc) {
		if (!inFrame) {
			readFinishedFrames(mc);
			takePanoramas(mc);
		}
		MaskJob.tick(mc);
	}

	// ------------------------------------------------------------------ panoramas

	/** Between frames (like vanilla's panorama key): render, analyze, read back; stitch and save on a worker. */
	private static void takePanoramas(Minecraft mc) {
		if (PANORAMAS.isEmpty()) {
			return;
		}
		List<Request> requests = new ArrayList<>(PANORAMAS);
		PANORAMAS.clear();
		if (!canCapture(mc)) {
			return;
		}
		for (Request r : requests) {
			if (r.attachTo != null) {
				if (PENDING.contains(r.attachTo)) {
					PANORAMAS.add(r); // its normal shot hasn't had its frame yet
				} else {
					takeAttached(mc, r);
				}
				continue;
			}
			int width = SmartShotsConfig.get().panoramaWidth;
			int renderSize;
			MaskJob.Sphere sphere = SmartShotsConfig.get().sceneAnalysis ? new MaskJob.Sphere() : null;
			try {
				long start = System.nanoTime();
				renderSize = PanoramaCapture.take(mc, r.meta, SmartShotsConfig.get().sceneAnalysis, sphere, faces -> {
					if (faces == null) {
						if (sphere != null) {
							sphere.cancel();
						}
						failed(mc, "readback failed");
						return;
					}
					int size = PanoramaCapture.faceSize(width);
					java.util.concurrent.CompletableFuture
						.supplyAsync(() -> PanoramaCapture.stitch(faces, faceRender(faces, size), width))
						.whenComplete((px, error) -> {
							if (error != null) {
								SmartShots.LOGGER.warn("Couldn't stitch the panorama", error);
								if (sphere != null) {
									sphere.cancel();
								}
								failed(mc, String.valueOf(error.getMessage()));
								return;
							}
							ScreenshotStore.savePanorama(r.location, px, width, width / 2, r.meta,
								saved -> {
									if (sphere != null) {
										sphere.onSaved(saved.file(), width, width / 2, saved.file(), m -> m);
									}
									mc.execute(() -> onSaved(mc, saved));
								},
								e -> {
									if (sphere != null) {
										sphere.cancel();
									}
									failed(mc, e.getMessage());
								});
						});
				});
				if (sphere != null) {
					sphere.start();
				}
				SmartShots.LOGGER.debug("Panorama rendered in {} ms (faces {}px)", (System.nanoTime() - start) / 1_000_000, renderSize);
			} catch (Exception e) {
				SmartShots.LOGGER.warn("Panorama capture failed", e);
				if (sphere != null) {
					sphere.cancel();
				}
				failed(mc, e.getMessage());
				continue;
			}
			analyzed(mc, r);
		}
	}

	/** The panorama of a normal shot: no analysis of its own, handed to the shot's {@link Attach}. */
	private static void takeAttached(Minecraft mc, Request r) {
		Attach attach = r.attachTo.attach;
		int width = SmartShotsConfig.get().panoramaWidth;
		float fov = r.attachTo.viewFov > 0 ? r.attachTo.viewFov : mc.options.fov().get();
		int vw = mc.getWindow().getWidth();
		int vh = mc.getWindow().getHeight();
		boolean analyze = SmartShotsConfig.get().sceneAnalysis;
		MaskJob.Sphere sphere = analyze ? new MaskJob.Sphere() : null;
		attach.sphere = sphere;
		try {
			PanoramaCapture.take(mc, r.meta, analyze, sphere, faces -> {
				if (faces == null) {
					attach.pano(null, 0, 0, null);
					return;
				}
				int size = PanoramaCapture.faceSize(width);
				java.util.concurrent.CompletableFuture
					.supplyAsync(() -> PanoramaCapture.stitch(faces, faceRender(faces, size), width))
					.whenComplete((px, error) -> {
						if (error != null) {
							SmartShots.LOGGER.warn("Couldn't stitch the panorama", error);
							attach.pano(null, 0, 0, null);
							return;
						}
						Panorama.Info info = new Panorama.Info();
						info.fov = fov;
						info.viewWidth = vw;
						info.viewHeight = vh;
						info.yaw = r.meta.yaw;
						if (analyze) {
							// What's all around, for the viewer's lists and outlines (not searched: the shot is the photo).
							ShotMeta scene = r.meta;
							scene.panorama = null;
							scene.tags.remove(Panorama.TAG);
							info.scene = scene;
						}
						attach.pano(px, width, width / 2, info);
					});
			});
			if (sphere != null) {
				sphere.start();
			}
		} catch (Exception e) {
			SmartShots.LOGGER.warn("Panorama capture failed", e);
			attach.pano(null, 0, 0, null);
		}
	}

	/** The face side the arrays were rendered at (the faces are square). */
	private static int faceRender(int[][] faces, int fallback) {
		return faces[0] != null ? (int) Math.round(Math.sqrt(faces[0].length)) : fallback;
	}

	private static void failed(Minecraft mc, String why) {
		mc.execute(() -> mc.gui.hud.getChat().addClientSystemMessage(
			Component.translatable("screenshot.failure", why)));
	}

	// ------------------------------------------------------------------ frame hooks

	/** Start of {@code GameRenderer.render}, before the main target is cleared. */
	public static void onFrameStart() {
		readFinishedFrames(Minecraft.getInstance());
		inFrame = true;
		earlyDepth = null;
	}

	/**
	 * Inside the level's main pass, right before the "always on top" features (chunk borders,
	 * debug gizmos): that pass clears the depth buffer, so a pending shot reads it now.
	 */
	public static void beforeAlwaysOnTop(RenderTarget main) {
		if (PanoramaCapture.beforeAlwaysOnTop(main)) {
			return;
		}
		if (!inFrame || earlyDepth != null || !SmartShotsConfig.get().sceneAnalysis) {
			return;
		}
		boolean waiting = false;
		for (Request r : PENDING) {
			waiting |= !r.analyzed;
		}
		if (!waiting || main == null || main.getDepthTexture() == null) {
			return;
		}
		EarlyDepth e = new EarlyDepth();
		try {
			GpuReadback.depth(main.getDepthTexture(), e::arrive);
			earlyDepth = e;
		} catch (Exception ex) {
			SmartShots.LOGGER.warn("Early depth capture failed", ex);
		}
	}

	/** A depth readback taken earlier in the frame; hands the result to whoever asks (render thread). */
	private static final class EarlyDepth {
		private final List<java.util.function.Consumer<float[]>> waiting = new ArrayList<>();
		private boolean arrived;
		private float[] depth;

		void arrive(float[] d) {
			arrived = true;
			depth = d;
			for (var c : waiting) {
				c.accept(d);
			}
			waiting.clear();
		}

		void then(java.util.function.Consumer<float[]> c) {
			if (arrived) {
				c.accept(depth);
			} else {
				waiting.add(c);
			}
		}
	}

	/** The level is rendered; the hand and HUD are not yet. {@code projection} is the one actually used (bobbing, nausea...). */
	public static void onLevelRendered(GameRenderer renderer, Matrix4f projection, CameraRenderState camera) {
		if (PanoramaCapture.levelRendered(renderer, projection, camera)) {
			return;
		}
		if (!inFrame || PENDING.isEmpty()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (!canCapture(mc)) {
			return;
		}
		RenderTarget target = renderer.mainRenderTarget();
		for (Request r : PENDING) {
			if (r.analyzed) {
				continue;
			}
			r.analyzed = true;
			r.viewFov = (float) Math.toDegrees(2 * Math.atan(1 / Math.max(1e-4, projection.m11())));
			try {
				if (SmartShotsConfig.get().sceneAnalysis) {
					long start = System.nanoTime();
					r.mask = startMask(mc, renderer, projection, camera, target);
					SceneAnalyzer.analyze(mc, r.meta, r.mask != null);
					SmartShots.LOGGER.debug("Scene analysis took {} ms", (System.nanoTime() - start) / 1_000_000);
				} else {
					SceneAnalyzer.locate(mc, r.meta);
				}
				analyzed(mc, r);
				if (r.clean) {
					r.colorTaken = true;
					GpuReadback.color(target.getColorTexture(), image -> {
						if (!r.colorTaken) {
							// The read threw after all and the shot went the normal way: not needed.
							if (image != null) {
								image.close();
							}
							return;
						}
						r.cleanImage = image;
						r.cleanArrived = true;
						cleanReady(mc, r);
					});
				}
			} catch (Exception e) {
				SmartShots.LOGGER.warn("In-frame capture failed", e);
				r.colorTaken = false;
			}
		}
	}

	private static MaskJob startMask(Minecraft mc, GameRenderer renderer, Matrix4f projection, CameraRenderState camera, RenderTarget target) {
		try {
			FrameView view = FrameView.of(projection, camera, target.width, target.height,
				renderer.gameRenderState().levelRenderState.worldPartialTicks);
			MaskJob job = new MaskJob(mc.level, view, EntitySnapshot.take(mc, view), mc.level.dimensionType().hasSkyLight());
			if (earlyDepth != null) {
				earlyDepth.then(job::onDepth);
			} else {
				GpuReadback.depth(target.getDepthTexture(), job::onDepth);
			}
			return job;
		} catch (Exception e) {
			SmartShots.LOGGER.warn("Depth capture failed, the shot gets no mask", e);
			return null;
		}
	}

	/** End of the frame: everything (GUI included) is in the main target. */
	public static void onFrameEnd(GameRenderer renderer) {
		inFrame = false;
		earlyDepth = null;
		if (PENDING.isEmpty()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		List<Request> requests = new ArrayList<>(PENDING);
		PENDING.clear();
		for (Request r : requests) {
			if (!r.analyzed) {
				try {
					// The level wasn't rendered in this frame: plain capture, no mask.
					if (SmartShotsConfig.get().sceneAnalysis) {
						SceneAnalyzer.analyze(mc, r.meta, false);
					} else {
						SceneAnalyzer.locate(mc, r.meta);
					}
				} catch (Exception e) {
					SmartShots.LOGGER.warn("Scene analysis failed", e);
				}
				analyzed(mc, r);
			}
			FINISHED.add(r);
		}
		// Our own toasts were hidden for the shot (see CaptureScheduler); the frame is complete now.
		ShotToast.suppressed = false;
	}

	/**
	 * Between frames: the main target holds the last finished frame, untouched until the next
	 * frame clears it. Reading here is what vanilla's screenshot key does.
	 */
	private static void readFinishedFrames(Minecraft mc) {
		if (FINISHED.isEmpty()) {
			return;
		}
		List<Request> requests = new ArrayList<>(FINISHED);
		FINISHED.clear();
		RenderTarget target = mc.gameRenderer.mainRenderTarget();
		for (Request r : requests) {
			boolean fallback = r.clean && r.colorTaken;
			try {
				GpuReadback.color(target.getColorTexture(), image -> {
					if (fallback) {
						r.frameImage = image;
						r.frameArrived = true;
						cleanReady(mc, r);
					} else {
						onImage(mc, r, image);
					}
				});
			} catch (Exception e) {
				SmartShots.LOGGER.warn("Capture failed", e);
				if (fallback) {
					r.frameArrived = true;
					cleanReady(mc, r);
				} else {
					if (r.mask != null) {
						r.mask.cancel();
					}
					if (r.attach != null) {
						r.attach.file(null);
					}
				}
			}
		}
	}

	/**
	 * Render thread, clean shots: once both images are in, keep the clean one unless it came out
	 * black while the end-of-frame one didn't (a rendering mod interfering with the in-frame read).
	 */
	private static void cleanReady(Minecraft mc, Request r) {
		if (!r.cleanArrived || !r.frameArrived) {
			return;
		}
		NativeImage clean = r.cleanImage;
		NativeImage frame = r.frameImage;
		r.cleanImage = null;
		r.frameImage = null;
		ScreenshotStore.IO.execute(() -> {
			NativeImage chosen = clean;
			if (clean == null || frame != null && GpuReadback.isBlack(clean) && !GpuReadback.isBlack(frame)) {
				chosen = frame;
				if (clean != null && !warnedBlackClean) {
					warnedBlackClean = true;
					SmartShots.LOGGER.warn("The HUD-free capture came out black; using the end-of-frame image instead (HUD and hand may be visible on such shots)");
				}
			}
			if (chosen != clean && clean != null) {
				clean.close();
			}
			if (chosen != frame && frame != null) {
				frame.close();
			}
			save(mc, r, chosen);
		});
	}

	/** Render thread: the color readback arrived (null when it failed). */
	private static void onImage(Minecraft mc, Request r, NativeImage image) {
		ScreenshotStore.IO.execute(() -> save(mc, r, image));
	}

	/** IO thread. */
	private static void save(Minecraft mc, Request r, NativeImage image) {
		if (image == null) {
			if (r.mask != null) {
				r.mask.cancel();
			}
			if (r.attach != null) {
				r.attach.file(null);
			}
			mc.execute(() -> mc.gui.hud.getChat().addClientSystemMessage(
				Component.translatable("screenshot.failure", "readback failed")));
			return;
		}
		GpuReadback.opaque(image);
		SmartShotsConfig cfg = SmartShotsConfig.get();
		int maxHeight = r.meta.trigger() == Trigger.AUTO ? cfg.autoMaxHeight : cfg.manualMaxHeight;
		ScreenshotStore.save(r.location, image, r.meta, maxHeight,
			saved -> {
				if (r.mask != null) {
					// The PNG may be smaller than the frame the mask is built from.
					r.mask.onSaved(saved.file(), saved.meta().width, saved.meta().height);
				}
				if (r.attach != null) {
					r.attach.file(saved.file());
				}
				mc.execute(() -> onSaved(mc, saved));
			},
			error -> {
				if (r.mask != null) {
					r.mask.cancel();
				}
				if (r.attach != null) {
					r.attach.file(null);
				}
				mc.execute(() -> mc.gui.hud.getChat().addClientSystemMessage(
					Component.translatable("screenshot.failure", error.getMessage())));
			});
	}

	/** The shot saved last in this session (the "copy last screenshot" key copies it). */
	public static volatile Path lastSaved;
	/** Metadata of {@link #lastSaved} (the share key remembers the link in it). */
	public static volatile ShotMeta lastSavedMeta;

	private static void onSaved(Minecraft mc, ScreenshotStore.Saved saved) {
		GalleryScreen.onScreenshotAdded();
		lastSaved = saved.file();
		lastSavedMeta = saved.meta();
		Trigger trigger = saved.meta().trigger();
		SmartShotsConfig.Notify notify = switch (trigger) {
			case MANUAL -> SmartShotsConfig.get().manualNotify;
			case ADVANCEMENT, NEW_PLAYER, FAN, BALANCE -> SmartShotsConfig.get().autoNotify;
			default -> SmartShotsConfig.Notify.NONE; // interval shots are silent
		};
		Path file = saved.file();
		if (trigger == Trigger.MANUAL) {
			afterManualShot(mc, file, saved.meta());
		}
		String where = saved.location().instanceName() == null || saved.location().instanceName().isEmpty()
			? "" : saved.location().instanceName() + " › " + saved.location().locationName();
		switch (notify) {
			case TOAST -> {
				mc.gui.toastManager().addToast(new ShotToast(saved.preview(), saved.meta(), where));
				return;
			}
			case CHAT -> {
				MutableComponent name = Component.literal(file.getFileName().toString())
					.withStyle(ChatFormatting.UNDERLINE)
					.withStyle(s -> s.withClickEvent(new ClickEvent.OpenFile(file.toAbsolutePath()))
						.withHoverEvent(new HoverEvent.ShowText(Component.translatable("smartshots.chat.open_file"))));
				MutableComponent folder = Component.literal(where)
					.withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC)
					.withStyle(s -> s.withClickEvent(new ClickEvent.OpenFile(file.getParent().toAbsolutePath()))
						.withHoverEvent(new HoverEvent.ShowText(Component.translatable("smartshots.chat.open_folder"))));
				Component msg = trigger == Trigger.MANUAL
					? Component.translatable("smartshots.chat.saved", name, folder)
					: Component.translatable("smartshots.chat.saved_auto", trigger.label(), name, folder);
				mc.gui.hud.getChat().addClientSystemMessage(msg);
			}
			case NONE -> {
			}
		}
		saved.preview().close();
	}

	/** Clipboard and upload actions for a fresh F2 shot, as configured. */
	private static void afterManualShot(Minecraft mc, Path file, ShotMeta meta) {
		SmartShotsConfig cfg = SmartShotsConfig.get();
		java.util.function.Consumer<Boolean> copied = ok -> mc.gui.hud.setOverlayMessage(
			Component.translatable(ok ? "smartshots.copy.ok" : "smartshots.copy.fail"), false);
		switch (cfg.copyOnCapture) {
			case IMAGE -> ClipboardImage.copy(file, copied);
			case FILE -> ClipboardImage.copyFile(file, ok -> mc.gui.hud.setOverlayMessage(
				Component.translatable(ok ? "smartshots.copy.file_ok" : "smartshots.copy.fail"), false));
			default -> {
			}
		}
		boolean link = cfg.copyOnCapture == SmartShotsConfig.CopyOnCapture.LINK;
		if (link || cfg.autoUploadManual) {
			ShareService.share(file, meta, link, r -> {
				ShareService.announce(r);
				if (link) {
					mc.gui.hud.setOverlayMessage(ShareService.status(r, true), false);
				}
			});
		}
	}
}
