package dev.vadyanik.smartshots.storage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Everything we know about one screenshot. Serialized with Gson. */
public class ShotMeta {
	public String trigger = Trigger.MANUAL.id;
	public long time;
	public int width;
	public int height;

	public String dimension;
	public String biome;
	public double x;
	public double y;
	public double z;
	public float yaw;
	public float pitch;

	/** Advancement titles (one shot can cover several advancements earned at once). */
	public List<String> advancements = new ArrayList<>();
	public List<String> advancementIds = new ArrayList<>();

	/**
	 * Legacy (pre-1.1): the local player was visible on the shot. New shots record the local player
	 * by nickname in {@link #players} like everyone else; old shots are migrated on load.
	 */
	@Deprecated
	public boolean self;
	public boolean thirdPerson;
	/** Players visible on the shot (the local player included, by nickname). */
	public List<String> players = new ArrayList<>();
	/** Player nickname -> UUID string (for skin faces in the info panel). */
	public Map<String, String> playerIds = new LinkedHashMap<>();
	/**
	 * Player nickname -> the name as the server styles it (TAB list / team prefix, colors, glyphs),
	 * component JSON ({@code StyledNames}). Display only; absent when it equals the plain nick.
	 */
	public Map<String, String> playerNames = new LinkedHashMap<>();
	/**
	 * Player nickname -> where that player stood at capture time, {@code [x, y, z]} (feet, one
	 * decimal). Null or missing entries on old shots: only the camera position ({@link #x}...) is known.
	 */
	public Map<String, double[]> playerPos = new LinkedHashMap<>();
	/**
	 * Player nickname -> item ids in their hands, {@code [main hand, off hand]} ("" = empty hand).
	 * Item names go to {@link #names} under {@code "item|<id>"}. Null or missing on old shots.
	 */
	public Map<String, List<String>> playerItems = new LinkedHashMap<>();
	/**
	 * Player nickname -> visible gear, see {@link Gear} (6 slots: main hand, off hand, head, chest,
	 * legs, feet). Null or missing on old shots.
	 */
	public Map<String, List<String>> playerGear = new LinkedHashMap<>();
	/**
	 * Mobs renamed with a name tag, {@code "<entity type id>|<name>"} (see {@link ShotMask#NAMED}).
	 * May be null on old shots.
	 */
	public List<String> named = new ArrayList<>();
	/** Visible entity type id -> count. */
	public Map<String, Integer> entities = new LinkedHashMap<>();
	/** Item id -> count: dropped items on the ground and items shown in item frames. */
	public Map<String, Integer> items = new LinkedHashMap<>();
	/** Visible block id -> weight (share of the screen it covers, 0..1000). */
	public Map<String, Integer> blocks = new LinkedHashMap<>();
	/**
	 * Block id -> number of distinct visible block positions (from the mask, blocks seen through
	 * glass or water included). Absent on old shots and for fluids.
	 */
	public Map<String, Integer> blockCounts = new LinkedHashMap<>();
	/** Id -> localized name at capture time (fallback when the id is unknown later). */
	public Map<String, String> names = new LinkedHashMap<>();
	/** Text of the signs readable on the shot (one entry per sign, lines joined with spaces). */
	public List<String> signs = new ArrayList<>();
	/** Chat messages visible on the shot, oldest first (one entry per message). Null on old shots. */
	public List<String> chat = new ArrayList<>();
	/** Free-form tags: freecam, night, rain, underwater, tamed, named entity names, sidebar title... */
	public List<String> tags = new ArrayList<>();

	/** Highlight keys ({@link ShotMask} key format) whose outline is baked into the PNG file. */
	public List<String> highlights = new ArrayList<>();

	/**
	 * Drawings, text, blur, crop... in the order they were made (see {@link EditOp}). Baked into
	 * the PNG on top of the untouched original, so each one can be removed later. Null on old shots.
	 */
	public List<EditOp> edits = new ArrayList<>();

	/** Link of the last upload ({@code share.ShareService}), the SHA-1 of the uploaded file and when the link expires (0 = never). */
	public String shareUrl;
	public String shareHash;
	public long shareExpires;

	/** 360° panorama (equirectangular image, see {@link Panorama}); null on normal shots. */
	public Panorama.Info panorama;
	/**
	 * A 360° panorama taken together with this normal shot ({@link Panorama#sidecar}); its
	 * {@code fov} / view size describe this shot's view, so the viewer can frame it. Null when none.
	 */
	public Panorama.Info attachedPanorama;

	public boolean favorite;
	public String note = "";

	/** Already shrunk / recompressed by the archiver ({@code ShotArchiver}); never processed twice. */
	public boolean archived;

	public void putPlayerPos(String nick, double px, double py, double pz) {
		if (playerPos == null) {
			playerPos = new LinkedHashMap<>();
		}
		playerPos.put(nick, new double[]{Math.round(px * 10) / 10.0, Math.round(py * 10) / 10.0, Math.round(pz * 10) / 10.0});
	}

	/** Records what the player holds; nothing when both hands are empty. */
	public void putPlayerItems(String nick, String mainHand, String offHand) {
		String main = mainHand == null ? "" : mainHand;
		String off = offHand == null ? "" : offHand;
		if (main.isEmpty() && off.isEmpty()) {
			return;
		}
		if (playerItems == null) {
			playerItems = new LinkedHashMap<>();
		}
		playerItems.put(nick, List.of(main, off));
	}

	public void putPlayerGear(String nick, String[] gear) {
		if (gear == null || gear.length != Gear.SLOTS || Gear.allEmpty(gear)) {
			return;
		}
		if (playerGear == null) {
			playerGear = new LinkedHashMap<>();
		}
		playerGear.put(nick, List.of(gear));
	}

	/** Six gear slots of the player (nickname case-insensitive), or null when unknown. */
	public List<String> playerGear(String nick) {
		if (playerGear == null || nick == null) {
			return null;
		}
		List<String> v = playerGear.get(nick);
		if (v == null) {
			for (Map.Entry<String, List<String>> e : playerGear.entrySet()) {
				if (e.getKey().equalsIgnoreCase(nick)) {
					v = e.getValue();
					break;
				}
			}
		}
		return v != null && v.size() == Gear.SLOTS ? v : null;
	}

	/** {@code [main hand, off hand]} of the player (nickname case-insensitive), or null when unknown. */
	public List<String> playerItems(String nick) {
		if (playerItems == null || nick == null) {
			return null;
		}
		List<String> v = playerItems.get(nick);
		if (v == null) {
			for (Map.Entry<String, List<String>> e : playerItems.entrySet()) {
				if (e.getKey().equalsIgnoreCase(nick)) {
					v = e.getValue();
					break;
				}
			}
		}
		return v != null && v.size() >= 2 ? v : null;
	}

	/** Where the player stood (nickname case-insensitive), or null when not recorded. */
	public double[] playerPos(String nick) {
		if (playerPos == null || nick == null) {
			return null;
		}
		double[] p = playerPos.get(nick);
		if (p != null) {
			return p.length >= 3 ? p : null;
		}
		for (Map.Entry<String, double[]> e : playerPos.entrySet()) {
			if (e.getKey().equalsIgnoreCase(nick) && e.getValue() != null && e.getValue().length >= 3) {
				return e.getValue();
			}
		}
		return null;
	}

	public Trigger trigger() {
		return Trigger.byId(trigger);
	}
}
