package dev.vadyanik.smartshots.capture;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.config.SmartShotsConfig;
import dev.vadyanik.smartshots.storage.ImageOps;
import dev.vadyanik.smartshots.storage.Panorama;
import dev.vadyanik.smartshots.storage.ShotMeta;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Renders a 360° panorama: the world from the camera position six times, once per cube face
 * (90° FOV, square), the way vanilla's debug panorama does. Runs between two frames on the render
 * thread, so the player sees one slightly longer frame and nothing else (no HUD, hand, bobbing,
 * fire or water overlay on the faces).
 *
 * <p>Faces are rendered at twice the final face size (up to 2048) and box-downscaled: cheap
 * anti-aliasing. Scene analysis runs once per face (the camera really looks that way) and the
 * results are merged, so search knows everything around the player, not just what was in front.
 */
final class PanoramaCapture {
	private static final int MAX_RENDER = 2048;
	/** Largest cube face of a panorama's mask; the equirect mask is stitched from these (nearest). */
	private static final int MAX_MASK_FACE = 1024;

	/** Set while a face renders with a mask wanted: what the render hooks saw. */
	private static Face face;

	private static final class Face {
		Matrix4f projection;
		CameraRenderState camera;
		float partialTick;
		/** Depth read right before the "always on top" pass (it clears depth), or null. */
		float[] earlyDepth;
		boolean earlyAsked;
		boolean earlyArrived;
		Consumer<float[]> waiting;

		void arrive(float[] d) {
			earlyArrived = true;
			earlyDepth = d;
			if (waiting != null) {
				waiting.accept(d);
				waiting = null;
			}
		}
	}

	/** Render hook: the level pass is about to clear depth (see {@link CaptureService#beforeAlwaysOnTop}). */
	static boolean beforeAlwaysOnTop(RenderTarget main) {
		Face f = face;
		if (f == null) {
			return false;
		}
		if (!f.earlyAsked && main != null && main.getDepthTexture() != null) {
			f.earlyAsked = true;
			try {
				GpuReadback.depth(main.getDepthTexture(), f::arrive);
			} catch (Exception e) {
				f.earlyAsked = false;
				SmartShots.LOGGER.debug("Panorama face depth failed", e);
			}
		}
		return true;
	}

	/** Render hook: the face's level is rendered with this camera. */
	static boolean levelRendered(GameRenderer renderer, Matrix4f projection, CameraRenderState camera) {
		Face f = face;
		if (f == null) {
			return false;
		}
		f.projection = new Matrix4f(projection);
		f.camera = camera;
		f.partialTick = renderer.gameRenderState().levelRenderState.worldPartialTicks;
		return true;
	}

	private PanoramaCapture() {
	}

	/** Size of one finished cube face for an equirect of {@code width}. */
	static int faceSize(int width) {
		return width / 4;
	}

	/**
	 * Renders the faces and fills {@code meta} (location, analysis, {@link ShotMeta#panorama}).
	 * {@code onFaces} runs on the render thread a frame or two later with the six faces as ABGR
	 * arrays ({@code renderSize}² each) or null when a readback failed.
	 *
	 * @return the render size of a face
	 */
	static int take(Minecraft mc, ShotMeta meta, Consumer<int[][]> onFaces) {
		return take(mc, meta, SmartShotsConfig.get().sceneAnalysis, onFaces);
	}

	/** {@code analyze} false: no scene analysis (a panorama attached to a normal shot that has its own). */
	static int take(Minecraft mc, ShotMeta meta, boolean analyze, Consumer<int[][]> onFaces) {
		return take(mc, meta, analyze, null, onFaces);
	}

	/** {@code sphere}: a mask job per face is registered there (null = no mask). */
	static int take(Minecraft mc, ShotMeta meta, boolean analyze, MaskJob.Sphere sphere, Consumer<int[][]> onFaces) {
		SmartShotsConfig cfg = SmartShotsConfig.get();
		int face = faceSize(cfg.panoramaWidth);
		int render = Math.min(MAX_RENDER, face * 2);
		if (render < face) {
			render = face;
		}
		Window window = mc.getWindow();
		GameRenderer renderer = mc.gameRenderer;
		RenderTarget target = renderer.mainRenderTarget();
		Camera camera = renderer.mainCamera();
		Entity cam = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
		int ow = window.getWidth();
		int oh = window.getHeight();
		float xRot = cam.getXRot();
		float yRot = cam.getYRot();
		float xRotO = cam.xRotO;
		float yRotO = cam.yRotO;
		CameraType cameraType = mc.options.getCameraType();
		boolean freecam = Freecam.isActive(mc);

		Panorama.Info info = new Panorama.Info();
		info.fov = mc.options.fov().get();
		info.viewWidth = ow;
		info.viewHeight = oh;
		meta.panorama = info;
		List<ShotMeta> faces = new ArrayList<>();

		int[][] pixels = new int[6][];
		int[] arrived = {0};
		boolean[] failed = {false};
		int size = render;
		try {
			if (!freecam && !cameraType.isFirstPerson()) {
				// Third person orbits the camera around the player: the faces wouldn't share a center.
				mc.options.setCameraType(CameraType.FIRST_PERSON);
			}
			renderer.setRenderBlockOutline(false);
			camera.enablePanoramicMode();
			window.setWidth(render);
			window.setHeight(render);
			target.resize(render, render);
			for (int i = 0; i < 6; i++) {
				float y = switch (i) {
					case Panorama.RIGHT -> yRot + 90;
					case Panorama.BACK -> yRot + 180;
					case Panorama.LEFT -> yRot - 90;
					default -> yRot;
				};
				float x = i == Panorama.UP ? -90 : i == Panorama.DOWN ? 90 : 0;
				cam.setYRot(y);
				cam.setXRot(x);
				cam.yRotO = y;
				cam.xRotO = x;
				renderer.update(DeltaTracker.ONE);
				renderer.extract(DeltaTracker.ONE, true);
				clean(renderer.gameRenderState());
				Face f = sphere != null ? new Face() : null;
				PanoramaCapture.face = f;
				try {
					renderer.renderLevel();
				} finally {
					PanoramaCapture.face = null;
				}
				if (f != null) {
					startMask(mc, sphere, i, f, target, render, Math.min(MAX_MASK_FACE, faceSize(cfg.panoramaWidth)));
				}
				if (analyze) {
					try {
						ShotMeta fm = new ShotMeta();
						SceneAnalyzer.analyze(mc, fm, false);
						faces.add(fm);
					} catch (Exception e) {
						SmartShots.LOGGER.warn("Panorama scene analysis failed", e);
					}
				}
				int index = i;
				GpuReadback.color(target.getColorTexture(), image -> {
					if (image == null) {
						failed[0] = true;
					} else {
						pixels[index] = toPixels(image);
					}
					if (++arrived[0] == 6) {
						onFaces.accept(failed[0] ? null : pixels);
					}
				});
			}
		} finally {
			cam.setXRot(xRot);
			cam.setYRot(yRot);
			cam.xRotO = xRotO;
			cam.yRotO = yRotO;
			mc.options.setCameraType(cameraType);
			renderer.setRenderBlockOutline(true);
			window.setWidth(ow);
			window.setHeight(oh);
			target.resize(ow, oh);
			camera.disablePanoramicMode();
			// Back to the real view now, not just next frame: code later in this tick
			// (PlayerMeet, other shots' analysis) reads the camera.
			camera.update(mc.getDeltaTracker());
		}

		if (faces.isEmpty()) {
			SceneAnalyzer.locate(mc, meta);
		} else {
			merge(meta, faces);
		}
		meta.yaw = yRot;
		meta.pitch = xRot;
		info.yaw = yRot;
		meta.thirdPerson = false;
		if (!meta.tags.contains(Panorama.TAG)) {
			meta.tags.add(Panorama.TAG);
		}
		return size;
	}

	/** Starts the mask job of face {@code index}: depth read back and thinned to {@code maskSize}². */
	private static void startMask(Minecraft mc, MaskJob.Sphere sphere, int index, Face f, RenderTarget target, int render, int maskSize) {
		if (f.projection == null || f.camera == null || mc.level == null) {
			return; // the render hook didn't run (another renderer replaced the method): no mask
		}
		try {
			FrameView view = FrameView.of(f.projection, f.camera, maskSize, maskSize, f.partialTick);
			MaskJob job = new MaskJob(mc.level, view, EntitySnapshot.take(mc, view), mc.level.dimensionType().hasSkyLight());
			sphere.face(index, job);
			Consumer<float[]> thin = d -> job.onDepth(d == null ? null : thin(d, render, maskSize));
			if (f.earlyAsked) {
				if (f.earlyArrived) {
					thin.accept(f.earlyDepth);
				} else {
					f.waiting = thin;
				}
			} else {
				GpuReadback.depth(target.getDepthTexture(), thin);
			}
		} catch (Exception e) {
			SmartShots.LOGGER.warn("Panorama face depth capture failed", e);
		}
	}

	/** Nearest-sample a square depth image down (depth must never be averaged). */
	private static float[] thin(float[] depth, int from, int to) {
		if (from == to || depth.length != from * from) {
			return depth;
		}
		float[] out = new float[to * to];
		for (int y = 0; y < to; y++) {
			int sy = Math.min(from - 1, (int) ((y + 0.5) * from / to));
			for (int x = 0; x < to; x++) {
				int sx = Math.min(from - 1, (int) ((x + 0.5) * from / to));
				out[y * to + x] = depth[sy * from + sx];
			}
		}
		return out;
	}

	/** No overlays that belong to the player's screen rather than the world. */
	private static void clean(GameRenderState st) {
		st.optionsRenderState.bobView = false;
		st.guiRenderState.isHudHidden = true;
		st.levelRenderState.blockOutlineRenderState = null;
		PlayerRenderState ps = st.levelRenderState.playerRenderState;
		ps.blockOverlay = null;
		ps.waterOverlay = null;
		ps.isOnFire = false;
		ps.portalEffectIntensity = 0;
		ps.nauseaEffectIntensity = 0;
		ps.itemActivation = null;
	}

	/** Render thread: a bulk copy only, the image is closed right away. */
	private static int[] toPixels(NativeImage image) {
		try (image) {
			return image.getPixelsABGR();
		}
	}

	/** Worker: six rendered faces -> the finished equirect ({@code width x width/2}). */
	static int[] stitch(int[][] faces, int renderSize, int width) {
		int face = faceSize(width);
		int[][] scaled = faces;
		if (renderSize != face) {
			scaled = new int[6][];
			for (int i = 0; i < 6; i++) {
				scaled[i] = ImageOps.downscale(faces[i], renderSize, renderSize, face, face);
			}
		}
		return Panorama.equirect(scaled, face, width, width / 2);
	}

	// ------------------------------------------------------------------ analysis merge

	/** Everything seen in any direction. Block weights become the average share over the faces. */
	private static void merge(ShotMeta into, List<ShotMeta> faces) {
		ShotMeta first = faces.getFirst();
		into.dimension = first.dimension;
		into.biome = first.biome;
		into.x = first.x;
		into.y = first.y;
		into.z = first.z;
		Map<String, Integer> blocks = new LinkedHashMap<>();
		for (ShotMeta f : faces) {
			for (String p : f.players) {
				if (!into.players.contains(p)) {
					into.players.add(p);
				}
			}
			putAbsent(into.playerIds, f.playerIds);
			putAbsent(into.playerNames, f.playerNames);
			putAbsent(into.playerPos, f.playerPos);
			putAbsent(into.playerItems, f.playerItems);
			putAbsent(into.playerGear, f.playerGear);
			union(into.named, f.named);
			union(into.signs, f.signs);
			union(into.tags, f.tags);
			max(into.entities, f.entities);
			max(into.items, f.items);
			max(into.blockCounts, f.blockCounts);
			if (f.names != null) {
				into.names.putAll(f.names);
			}
			if (f.blocks != null) {
				f.blocks.forEach((k, v) -> blocks.merge(k, v, Integer::sum));
			}
		}
		into.blocks.clear();
		blocks.entrySet().stream()
			.sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
			.forEach(e -> into.blocks.put(e.getKey(), Math.max(1, e.getValue() / faces.size())));
	}

	private static <V> void putAbsent(Map<String, V> into, Map<String, V> from) {
		if (into != null && from != null) {
			from.forEach(into::putIfAbsent);
		}
	}

	private static void union(List<String> into, List<String> from) {
		if (into == null || from == null) {
			return;
		}
		for (String s : from) {
			if (!into.contains(s)) {
				into.add(s);
			}
		}
	}

	private static void max(Map<String, Integer> into, Map<String, Integer> from) {
		if (into != null && from != null) {
			from.forEach((k, v) -> into.merge(k, v, Math::max));
		}
	}
}
