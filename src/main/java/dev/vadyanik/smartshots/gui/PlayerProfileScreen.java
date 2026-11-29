package dev.vadyanik.smartshots.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vadyanik.smartshots.gui.ui.FlatButton;
import dev.vadyanik.smartshots.gui.ui.FlatEditBox;
import dev.vadyanik.smartshots.gui.ui.Theme;
import dev.vadyanik.smartshots.gui.ui.Ui;
import dev.vadyanik.smartshots.search.Names;
import dev.vadyanik.smartshots.storage.Library;
import dev.vadyanik.smartshots.storage.SeenPlayers;
import dev.vadyanik.smartshots.storage.ShotMask;
import dev.vadyanik.smartshots.storage.ShotMeta;
import dev.vadyanik.smartshots.storage.Trigger;
import dev.vadyanik.smartshots.storage.WorldContext;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Everything the screenshots know about one player. Left: the name, when and where they were
 * last seen and their skin (drag to turn it). Right: a dashboard built from every shot they are on
 * (worlds, dimensions, places with coordinates, hours, companions, chat, every sighting).
 */
public class PlayerProfileScreen extends Screen {
	private static final int TOP_H = 32;
	private static final int PAD = 12;
	private static final int GAP = 8;
	private static final int ROW_H = 44;

	private final GalleryScreen gallery;
	private final @Nullable Screen parent;
	/** Built before the library was loaded: rebuild once it is. */
	private boolean waitingForLibrary;
	private String nick;

	private Data data;
	private boolean findStarted;
	private EditBox search;
	private PlayerSkinWidget skinWidget;
	private int leftW;
	private double scroll;
	private int contentH;
	private long copiedAt;
	private final List<Hit> hits = new ArrayList<>();
	/** First meeting date and UUID from the met players list (loaded in the background). */
	private long metFirst;
	private @Nullable String metUuid;

	private record Hit(int x, int y, int w, int h, @Nullable Runnable action, @Nullable List<Component> tooltip) {
		boolean contains(double mx, double my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	/** One shot the player is on. {@code pos} is where they stood, null on shots before 1.12. */
	private record Sighting(Library.Shot shot, String nickThere, double @Nullable [] pos) {
		double x() {
			return pos != null ? pos[0] : shot.meta.x;
		}

		double y() {
			return pos != null ? pos[1] : shot.meta.y;
		}

		double z() {
			return pos != null ? pos[2] : shot.meta.z;
		}

		/** Blocks between the player and the camera, or -1 when their position wasn't recorded. */
		double distance() {
			if (pos == null) {
				return -1;
			}
			ShotMeta m = shot.meta;
			return Math.sqrt((pos[0] - m.x) * (pos[0] - m.x) + (pos[1] - m.y) * (pos[1] - m.y) + (pos[2] - m.z) * (pos[2] - m.z));
		}
	}

	private record Bar(String label, int count, int color, @Nullable Runnable action) {
	}

	private record Place(String where, String dimension, double x, double y, double z, List<Library.Shot> shots, boolean exact) {
	}

	private record ChatLine(String text, long time, Library.Shot shot) {
	}

	/** Everything counted from the library. */
	private static final class Data {
		String nick;
		final List<Sighting> sightings = new ArrayList<>();
		final Set<String> aliases = new LinkedHashSet<>();
		final Set<String> uuids = new LinkedHashSet<>();
		ShotMeta skinMeta = new ShotMeta();
		String skinNick;
		final int[] hours = new int[24];
		final int[] weekdays = new int[7];
		final Map<String, Integer> worlds = new LinkedHashMap<>();
		final Map<String, Integer> dimensions = new LinkedHashMap<>();
		final Map<String, Integer> biomes = new LinkedHashMap<>();
		final Map<Trigger, Integer> triggers = new LinkedHashMap<>();
		final Map<String, Integer> mainHand = new LinkedHashMap<>();
		final Map<String, Integer> offHand = new LinkedHashMap<>();
		/** Item names from the shots (fallback for ids the game doesn't know). */
		final Map<String, String> itemNames = new HashMap<>();
		final Map<String, Integer> companions = new LinkedHashMap<>();
		final Map<String, ShotMeta> companionMeta = new HashMap<>();
		final List<Place> places = new ArrayList<>();
		final List<ChatLine> chat = new ArrayList<>();
		final Set<LocalDate> days = new HashSet<>();
		Library.@Nullable Shot metShot;
		int exact;
		double distSum;
		double distMax;
		int distN;
		int favorites;

		Library.@Nullable Shot last() {
			return sightings.isEmpty() ? null : sightings.getFirst().shot;
		}

		Library.@Nullable Shot first() {
			return sightings.isEmpty() ? null : sightings.getLast().shot;
		}
	}

	public PlayerProfileScreen(GalleryScreen gallery, @Nullable Screen parent, String nick) {
		super(Component.translatable("smartshots.profile.title"));
		this.gallery = gallery;
		this.parent = parent;
		this.nick = nick.strip();
		loadMet();
	}

	/** The player was seen on PepeLand (any of their shots is in a pepeland.net folder). */
	private static boolean seenOnPepeland(Data d) {
		for (Sighting s : d.sightings) {
			Library.Node inst = s.shot().instance();
			if (inst != null && inst.dir != null && inst.dir.getFileName() != null
				&& dev.vadyanik.smartshots.capture.FindLookup.isPepelandHost(inst.dir.getFileName().toString())) {
				return true;
			}
		}
		return false;
	}

	private void loadMet() {
		String want = nick;
		SeenPlayers.list().thenAccept(list -> net.minecraft.client.Minecraft.getInstance().execute(() -> {
			if (!want.equals(nick) || data == null) {
				return;
			}
			for (SeenPlayers.Met m : list) {
				boolean byUuid = m.uuid() != null && data.uuids.contains(m.uuid().toLowerCase(Locale.ROOT));
				if (byUuid || m.name().equalsIgnoreCase(nick)) {
					if (m.first() > 0 && (metFirst == 0 || m.first() < metFirst)) {
						metFirst = m.first();
					}
					if (metUuid == null && m.uuid() != null) {
						metUuid = m.uuid();
					}
				}
			}
			if (data.sightings.isEmpty() && metUuid != null) {
				data.skinMeta.playerIds.put(data.skinNick, metUuid);
				data.uuids.add(metUuid.toLowerCase(Locale.ROOT));
			}
		}));
	}

	// ------------------------------------------------------------------ data

	private static Data collect(String nick) {
		Data d = new Data();
		d.nick = nick;
		d.skinNick = nick;
		d.aliases.add(nick);
		Library lib = GalleryScreen.library;
		if (lib == null) {
			return d;
		}
		// Same UUID under another nickname is the same player (name changes).
		for (Library.Shot s : lib.shots) {
			String there = nickOn(s.meta, nick, Set.of());
			if (there != null && s.meta.playerIds != null) {
				String id = s.meta.playerIds.get(there);
				if (id != null) {
					d.uuids.add(id.toLowerCase(Locale.ROOT));
				}
			}
		}
		for (Library.Shot s : lib.shots) { // newest first
			ShotMeta m = s.meta;
			String there = nickOn(m, nick, d.uuids);
			if (there == null) {
				continue;
			}
			if (d.sightings.isEmpty()) {
				d.nick = there;
				d.skinNick = there;
				d.skinMeta = m;
			}
			d.aliases.add(there);
			double[] pos = m.playerPos(there);
			Sighting sg = new Sighting(s, there, pos);
			d.sightings.add(sg);
			if (pos != null) {
				d.exact++;
				double dist = sg.distance();
				d.distSum += dist;
				d.distN++;
				d.distMax = Math.max(d.distMax, dist);
			}
			if (m.favorite) {
				d.favorites++;
			}
			ZonedDateTime t = Instant.ofEpochMilli(m.time).atZone(ZoneId.systemDefault());
			d.hours[t.getHour()]++;
			d.weekdays[t.getDayOfWeek().getValue() - 1]++;
			d.days.add(t.toLocalDate());
			String where = ShotInfo.where(s);
			d.worlds.merge(where.isEmpty() ? "?" : where, 1, Integer::sum);
			if (m.dimension != null) {
				d.dimensions.merge(m.dimension, 1, Integer::sum);
			}
			if (m.biome != null) {
				d.biomes.merge(m.biome, 1, Integer::sum);
			}
			d.triggers.merge(m.trigger(), 1, Integer::sum);
			List<String> held = m.playerItems(there);
			if (held != null) {
				if (!held.get(0).isEmpty()) {
					d.mainHand.merge(held.get(0), 1, Integer::sum);
				}
				if (!held.get(1).isEmpty()) {
					d.offHand.merge(held.get(1), 1, Integer::sum);
				}
				for (String id : held) {
					String n = m.names.get("item|" + id);
					if (n != null) {
						d.itemNames.putIfAbsent("item|" + id, n);
					}
				}
			}
			for (String other : new LinkedHashSet<>(m.players)) {
				if (other.equalsIgnoreCase(there)) {
					continue;
				}
				d.companions.merge(other, 1, Integer::sum);
				d.companionMeta.putIfAbsent(other, m);
			}
			for (String tag : m.tags) {
				if (tag.startsWith("met:") && tag.substring(4).equalsIgnoreCase(there)) {
					d.metShot = s;
				}
			}
		}
		collectPlaces(d);
		collectChat(d);
		sortDesc(d.worlds);
		sortDesc(d.dimensions);
		sortDesc(d.biomes);
		sortDesc(d.companions);
		sortDesc(d.mainHand);
		sortDesc(d.offHand);
		return d;
	}

	/** The name the player has on this shot (by nickname, else by one of their UUIDs), or null. */
	private static @Nullable String nickOn(ShotMeta m, String nick, Set<String> uuids) {
		if (m.players == null) {
			return null;
		}
		for (String p : m.players) {
			if (p.equalsIgnoreCase(nick)) {
				return p;
			}
		}
		if (!uuids.isEmpty() && m.playerIds != null) {
			for (Map.Entry<String, String> e : m.playerIds.entrySet()) {
				if (e.getValue() != null && uuids.contains(e.getValue().toLowerCase(Locale.ROOT)) && m.players.contains(e.getKey())) {
					return e.getKey();
				}
			}
		}
		return null;
	}

	/** Groups the sightings into ~64-block areas per world and dimension. */
	private static void collectPlaces(Data d) {
		Map<String, List<Sighting>> groups = new LinkedHashMap<>();
		for (Sighting s : d.sightings) {
			ShotMeta m = s.shot.meta;
			if (m.dimension == null) {
				continue;
			}
			String key = ShotInfo.where(s.shot) + "|" + m.dimension + "|" + Math.floorDiv((int) s.x(), 64) + "|" + Math.floorDiv((int) s.z(), 64);
			groups.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
		}
		for (List<Sighting> g : groups.values()) {
			double x = 0;
			double y = 0;
			double z = 0;
			boolean exact = true;
			List<Library.Shot> shots = new ArrayList<>();
			for (Sighting s : g) {
				x += s.x();
				y += s.y();
				z += s.z();
				exact &= s.pos != null;
				shots.add(s.shot);
			}
			Sighting f = g.getFirst();
			d.places.add(new Place(ShotInfo.where(f.shot), f.shot.meta.dimension, x / g.size(), y / g.size(), z / g.size(), shots, exact));
		}
		d.places.sort(Comparator.comparingInt((Place p) -> p.shots.size()).reversed());
	}

	/** Chat lines on their shots that mention one of their names (each line once). */
	private static void collectChat(Data d) {
		List<Pattern> patterns = new ArrayList<>();
		for (String a : d.aliases) {
			patterns.add(Pattern.compile("(?i)(?<![A-Za-z0-9_])" + Pattern.quote(a) + "(?![A-Za-z0-9_])"));
		}
		Set<String> seen = new HashSet<>();
		Library lib = GalleryScreen.library;
		if (lib == null) {
			return;
		}
		// Every shot, not just theirs: chat shows what they said while off screen too.
		for (Library.Shot s : lib.shots) {
			if (s.meta.chat == null) {
				continue;
			}
			for (String line : s.meta.chat) {
				if (seen.contains(line)) {
					continue;
				}
				for (Pattern p : patterns) {
					if (p.matcher(line).find()) {
						seen.add(line);
						d.chat.add(new ChatLine(line, s.meta.time, s));
						break;
					}
				}
			}
		}
	}

	private static void sortDesc(Map<String, Integer> map) {
		List<Map.Entry<String, Integer>> list = new ArrayList<>(map.entrySet());
		list.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
		map.clear();
		for (Map.Entry<String, Integer> e : list) {
			map.put(e.getKey(), e.getValue());
		}
	}

	// ------------------------------------------------------------------ widgets

	@Override
	protected void init() {
		PlayerNames.clearCache();
		data = collect(nick);
		waitingForLibrary = GalleryScreen.library == null;
		if (!findStarted && !data.sightings.isEmpty() && seenOnPepeland(data)) {
			findStarted = true;
			dev.vadyanik.smartshots.capture.FindLookup.query(minecraft, data.nick);
		}
		leftW = Mth.clamp(width * 3 / 10, 170, 250);
		addRenderableWidget(new FlatButton(8, 6, 20, 20, Component.translatable("gui.back"), Ui.ARROW_LEFT,
			FlatButton.Style.GHOST, false, b -> onClose()));

		int searchW = Math.min(170, width / 4);
		int sx = width - 8 - searchW;
		String old = search != null ? search.getValue() : "";
		search = FlatEditBox.create(font, sx, 6, searchW, 20, true, Component.translatable("smartshots.profile.search"));
		search.setHint(Component.translatable("smartshots.profile.search").withColor(Theme.TEXT_FAINT));
		search.setValue(old);
		addRenderableWidget(search);

		if (!data.sightings.isEmpty()) {
			Component label = Component.translatable("smartshots.profile.in_gallery");
			int bw = font.width(label) + 34;
			FlatButton shotsBtn = addRenderableWidget(new FlatButton(sx - 6 - bw, 6, bw, 20, label, Ui.ALL, FlatButton.Style.FILLED, true, b -> showShots()));
			shotsBtn.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
				dev.vadyanik.smartshots.config.Hotkey.PROFILE_SHOTS.tooltip(label)));
		}

		if (!data.nick.isBlank()) {
			int fx = sx - 6 - (data.sightings.isEmpty() ? 0 : font.width(Component.translatable("smartshots.profile.in_gallery")) + 34 + 4) - 20;
			boolean fan = dev.vadyanik.smartshots.storage.FanList.isFan(data.nick);
			FlatButton fanBtn = FlatButton.icon(fx, 6, fan ? Ui.STAR : Ui.STAR_EMPTY,
				dev.vadyanik.smartshots.config.Hotkey.PROFILE_FAN.tooltip(fan ? "smartshots.profile.fan.remove" : "smartshots.profile.fan"),
				b -> toggleFan());
			fanBtn.setSelected(fan);
			addRenderableWidget(fanBtn);
		}

		int skinH = Mth.clamp((height - TOP_H) / 2, 90, 200);
		int skinW = Math.min(leftW - PAD * 2, skinH * 3 / 4);
		skinWidget = new PlayerSkinWidget(skinW, skinH, minecraft.getEntityModels(), () -> ChipIcons.skin(data.skinNick, data.skinMeta));
		skinWidget.setPosition((leftW - skinW) / 2, height - 18 - skinH);
		addRenderableWidget(skinWidget);
		scroll = Mth.clamp(scroll, 0, maxScroll());
	}

	private void showShots() {
		if (data.sightings.isEmpty()) {
			return;
		}
		minecraft.gui.setScreen(gallery);
		gallery.searchFor(Highlights.query(ShotMask.PLAYER + data.nick) + " ");
	}

	private void toggleFan() {
		if (data.nick.isBlank()) {
			return;
		}
		dev.vadyanik.smartshots.storage.FanList.toggle(data.nick);
		rebuildWidgets();
	}

	private void open(String newNick) {
		String n = newNick.strip();
		if (n.isEmpty()) {
			return;
		}
		minecraft.gui.setScreen(new PlayerProfileScreen(gallery, parent, n));
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (search.isFocused() && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
			open(search.getValue());
			return true;
		}
		boolean typing = search.isFocused() && !event.hasControlDownWithQuirk() && !event.hasAltDown();
		if (!typing && dev.vadyanik.smartshots.config.Hotkey.PROFILE_FAN.matches(event)) {
			toggleFan();
			return true;
		}
		if (!typing && dev.vadyanik.smartshots.config.Hotkey.PROFILE_SHOTS.matches(event)) {
			showShots();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void tick() {
		if (waitingForLibrary && GalleryScreen.library != null) {
			rebuildWidgets();
		}
	}

	@Override
	public void onClose() {
		if (parent == null) {
			gallery.removed(); // the hidden gallery stops listening for new shots
		}
		minecraft.gui.setScreen(parent);
	}

	private void openViewer(List<Library.Shot> shots, Library.Shot at) {
		if (shots.isEmpty()) {
			return;
		}
		int i = Math.max(0, shots.indexOf(at));
		minecraft.gui.setScreen(new ViewerScreen(gallery, new ArrayList<>(shots), i).returnTo(this));
	}

	private List<Library.Shot> allShots() {
		List<Library.Shot> out = new ArrayList<>();
		for (Sighting s : data.sightings) {
			out.add(s.shot);
		}
		return out;
	}

	// ------------------------------------------------------------------ drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		if (minecraft.level == null) {
			extractPanorama(g, a);
		}
		extractBlurredBackground(g);
		g.fill(0, 0, width, height, Theme.OVERLAY);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		hits.clear();
		g.text(font, title, 34, 12, Theme.TEXT, false);
		g.horizontalLine(0, width, TOP_H, Theme.BORDER);

		g.fill(0, TOP_H + 1, leftW, height, Theme.alpha(Theme.SURFACE, 0.85f));
		g.verticalLine(leftW, TOP_H, height, Theme.BORDER);
		drawLeft(g, mouseX, mouseY);

		int x0 = leftW + PAD;
		int w = width - x0 - PAD;
		g.enableScissor(leftW + 1, TOP_H + 1, width, height);
		int y = TOP_H + PAD - (int) scroll;
		int start = y;
		y = drawDashboard(g, x0, y, w, mouseX, mouseY);
		contentH = y - start + PAD;
		g.disableScissor();
		if (maxScroll() > 0) {
			int viewH = height - TOP_H;
			int barH = Math.max(16, viewH * viewH / Math.max(1, contentH));
			int barY = TOP_H + (int) ((viewH - barH) * (scroll / maxScroll()));
			Ui.rect(g, width - 5, barY, 2, barH, Theme.BORDER_STRONG);
		}

		FlatEditBox.drawFrame(g, search, search.getX(), 6, search.getWidth(), 20, Ui.SEARCH);
		super.extractRenderState(g, mouseX, mouseY, a);

		for (Hit h : hits) {
			if (h.tooltip != null && h.contains(mouseX, mouseY) && (mouseY > TOP_H)) {
				g.setComponentTooltipForNextFrame(font, h.tooltip, mouseX, mouseY);
				break;
			}
		}
	}

	private int maxScroll() {
		return Math.max(0, contentH - (height - TOP_H));
	}

	// ---- left column

	private void drawLeft(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		int x = PAD;
		int w = leftW - PAD * 2;
		int y = TOP_H + PAD;
		int bottom = skinWidget.getY() - 6;
		g.enableScissor(0, TOP_H + 1, leftW, bottom);

		// Name, twice the size.
		Component styled = data.sightings.isEmpty() ? null : PlayerNames.styled(data.skinMeta, data.skinNick);
		Component name = styled != null ? styled : Component.literal(data.nick);
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(2, 2);
		g.text(font, PlayerNames.fit(font, name, w / 2), 0, 0, Theme.TEXT, true);
		g.pose().popMatrix();
		y += 22;
		if (styled != null && !styled.getString().equals(data.nick)) {
			g.text(font, Ui.ellipsize(font, data.nick, w), x, y, Theme.TEXT_DIM, false);
			y += 11;
		}
		if (data.aliases.size() > 1) {
			List<String> other = new ArrayList<>(data.aliases);
			other.removeIf(n -> n.equals(data.nick));
			y = wrap(g, Component.translatable("smartshots.profile.aka", String.join(", ", other)).getString(), x, y, w, Theme.TEXT_FAINT);
		}
		String uuid = !data.uuids.isEmpty() ? data.uuids.iterator().next() : metUuid;
		if (uuid != null) {
			g.text(font, Ui.ellipsize(font, uuid, w), x, y, Theme.alpha(Theme.TEXT_FAINT, 0.8f), false);
			y += 11;
		}
		y += 8;

		Library.Shot last = data.last();
		if (last == null) {
			y = section(g, x, y, "smartshots.profile.last_seen");
			y = wrap(g, Component.translatable(metFirst > 0 ? "smartshots.profile.no_shots_met" : "smartshots.profile.no_shots").getString(),
				x, y, w, Theme.TEXT_DIM);
			if (metFirst > 0) {
				y = wrap(g, Component.translatable("smartshots.profile.met_on", ShotInfo.dateTime(metFirst)).getString(), x, y, w, Theme.TEXT_FAINT);
			}
			g.disableScissor();
			drawSkinHint(g);
			return;
		}
		Sighting ls = data.sightings.getFirst();
		ShotMeta m = last.meta;
		y = section(g, x, y, "smartshots.profile.last_seen");
		g.text(font, ago(m.time), x, y, Theme.GREEN, false);
		y += 11;
		g.text(font, Ui.ellipsize(font, ShotInfo.dateTime(m.time), w), x, y, Theme.TEXT_DIM, false);
		y += 14;

		y = infoLine(g, x, y, w, Ui.FOLDER, ShotInfo.where(last), Theme.TEXT);
		if (m.dimension != null) {
			String dim = WorldContext.dimensionName(m.dimension) + (m.biome != null ? " · " + Names.biome(m.biome) : "");
			y = infoLine(g, x, y, w, Ui.DOT, dim, Theme.TEXT_DIM);
			String coords = coords(ls.x(), ls.y(), ls.z(), ls.pos != null);
			boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + 11 && mouseY < bottom;
			boolean copied = System.currentTimeMillis() - copiedAt < 1500;
			Ui.icon(g, copied ? Ui.CHECK : Ui.COPY, x, y + (copied ? 2 : 0), 9, copied ? 6 : 9,
				copied ? Theme.GREEN : hover ? Theme.ACCENT : Theme.TEXT_FAINT);
			g.text(font, Ui.ellipsize(font, coords, w - 14), x + 14, y + 1, hover ? Theme.ACCENT : Theme.CYAN, false);
			hits.add(new Hit(x, y, w, 11, () -> {
				minecraft.keyboardHandler.setClipboard(String.format(Locale.ROOT, "%.0f %.0f %.0f", ls.x(), ls.y(), ls.z()));
				copiedAt = System.currentTimeMillis();
			}, List.of(Component.translatable(ls.pos != null ? "smartshots.profile.coords_exact" : "smartshots.profile.coords_camera"))));
			y += 13;
			double dist = ls.distance();
			if (dist >= 0) {
				y = infoLine(g, x, y, w, Ui.PERSON, Component.translatable("smartshots.profile.distance", Math.round(dist)).getString(), Theme.TEXT_DIM);
			}
		}
		y += 4;
		dev.vadyanik.smartshots.capture.FindLookup.Result fr = dev.vadyanik.smartshots.capture.FindLookup.result(data.nick);
		if (fr != null) {
			y = section(g, x, y, "smartshots.profile.find");
			switch (fr.status) {
				case WAITING -> y = wrap(g, Component.translatable("smartshots.profile.find.waiting").getString(), x, y, w, Theme.TEXT_FAINT);
				case NO_REPLY -> y = wrap(g, Component.translatable("smartshots.profile.find.none").getString(), x, y, w, Theme.TEXT_FAINT);
				case REPLIED -> {
					for (String line : fr.lines) {
						y = wrap(g, line, x, y, w, dev.vadyanik.smartshots.capture.FindLookup.isOffline(line) ? Theme.TEXT_DIM : Theme.LIME);
					}
				}
			}
			y += 4;
		}
		// The last shot itself, small; click opens it.
		int th = Math.min(w * 9 / 16, Math.max(0, bottom - y - 4));
		if (th >= 30) {
			int tw = th * 16 / 9;
			drawThumb(g, last, x, y, tw, th);
			boolean hover = mouseX >= x && mouseX < x + tw && mouseY >= y && mouseY < y + th;
			if (hover) {
				Ui.border(g, x, y, tw, th, Theme.ACCENT);
			}
			hits.add(new Hit(x, y, tw, th, () -> openViewer(allShots(), last), List.of(Component.translatable("smartshots.profile.open_shot"))));
		}
		g.disableScissor();
		drawSkinHint(g);
	}

	private void drawSkinHint(GuiGraphicsExtractor g) {
		Ui.rect(g, PAD, skinWidget.getY() - 2, leftW - PAD * 2, skinWidget.getHeight() + 4, Theme.alpha(Theme.SURFACE_2, 0.6f));
		String hint = Component.translatable("smartshots.profile.drag").getString();
		g.text(font, hint, (leftW - font.width(hint)) / 2, height - 13, Theme.TEXT_FAINT, false);
	}

	private int infoLine(GuiGraphicsExtractor g, int x, int y, int w, net.minecraft.resources.Identifier icon, String text, int color) {
		Ui.icon(g, icon, x, y, 9, 9, Theme.TEXT_FAINT);
		List<net.minecraft.util.FormattedCharSequence> lines = font.split(Component.literal(text), w - 14);
		for (var line : lines) {
			g.text(font, line, x + 14, y + 1, color, false);
			y += 10;
		}
		return y + 3;
	}

	// ---- dashboard

	private int drawDashboard(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY) {
		if (data.sightings.isEmpty()) {
			String msg = Component.translatable(GalleryScreen.library == null ? "smartshots.players.loading" : "smartshots.profile.empty", data.nick).getString();
			return wrap(g, msg, x, y + 20, w, Theme.TEXT_FAINT);
		}
		// Stat tiles
		List<String[]> tiles = new ArrayList<>();
		List<Integer> colors = new ArrayList<>();
		tile(tiles, colors, String.valueOf(data.sightings.size()), "smartshots.profile.stat_shots", Theme.CYAN);
		tile(tiles, colors, String.valueOf(data.days.size()), "smartshots.profile.stat_days", Theme.GREEN);
		tile(tiles, colors, String.valueOf(data.worlds.size()), "smartshots.profile.stat_worlds", Theme.GOLD);
		tile(tiles, colors, String.valueOf(data.companions.size()), "smartshots.profile.stat_with", Theme.PURPLE);
		tile(tiles, colors, shortDate(data.first().meta.time), "smartshots.profile.stat_first", Theme.MINT);
		if (metFirst > 0) {
			tile(tiles, colors, shortDate(metFirst), "smartshots.profile.stat_met", Trigger.NEW_PLAYER.color);
		}
		if (data.distN > 0) {
			tile(tiles, colors, Math.round(data.distSum / data.distN) + " m", "smartshots.profile.stat_dist", Theme.CORAL);
		}
		if (data.favorites > 0) {
			tile(tiles, colors, String.valueOf(data.favorites), "smartshots.profile.stat_fav", Theme.GOLD);
		}
		int cols = Math.max(2, Math.min(tiles.size(), w / 92));
		int tw = (w - GAP * (cols - 1)) / cols;
		int th = 38;
		for (int i = 0; i < tiles.size(); i++) {
			int cx = x + (i % cols) * (tw + GAP);
			int cy = y + (i / cols) * (th + GAP);
			Ui.card(g, cx, cy, tw, th);
			g.pose().pushMatrix();
			g.pose().translate(cx + 8, cy + 7);
			g.pose().scale(1.5f, 1.5f);
			g.text(font, Ui.ellipsize(font, tiles.get(i)[0], (int) ((tw - 16) / 1.5f)), 0, 0, colors.get(i), false);
			g.pose().popMatrix();
			g.text(font, Ui.ellipsize(font, tiles.get(i)[1], tw - 16), cx + 8, cy + 24, Theme.TEXT_FAINT, false);
		}
		y += ((tiles.size() + cols - 1) / cols) * (th + GAP);

		boolean two = w >= 420;
		int half = (w - GAP) / 2;

		// Activity
		String[] hourLabels = new String[24];
		for (int h = 0; h < 24; h++) {
			hourLabels[h] = h % 6 == 0 ? String.valueOf(h) : "";
		}
		String[] dayLabels = new String[7];
		for (int i = 0; i < 7; i++) {
			dayLabels[i] = DayOfWeek.of(i + 1).getDisplayName(TextStyle.SHORT, GalleryScreen.gameLocale());
		}
		y = pair(g, x, y, w, two, half,
			(cx, cy, cw) -> histCard(g, cx, cy, cw, "smartshots.profile.hours", data.hours, hourLabels, true, mouseX, mouseY),
			(cx, cy, cw) -> histCard(g, cx, cy, cw, "smartshots.profile.weekdays", data.weekdays, dayLabels, false, mouseX, mouseY));

		// Worlds / dimensions
		List<Bar> worlds = new ArrayList<>();
		data.worlds.forEach((k, v) -> worlds.add(new Bar(k, v, Theme.GOLD, null)));
		List<Bar> dims = new ArrayList<>();
		data.dimensions.forEach((k, v) -> dims.add(new Bar(WorldContext.dimensionName(k), v, dimColor(k), null)));
		y = pair(g, x, y, w, two, half,
			(cx, cy, cw) -> barCard(g, cx, cy, cw, "smartshots.profile.worlds", worlds, mouseX, mouseY),
			(cx, cy, cw) -> barCard(g, cx, cy, cw, "smartshots.profile.dimensions", dims, mouseX, mouseY));

		// Biomes / shot kinds
		List<Bar> biomes = new ArrayList<>();
		data.biomes.forEach((k, v) -> biomes.add(new Bar(Names.biome(k), v, Theme.MINT, null)));
		List<Bar> kinds = new ArrayList<>();
		data.triggers.entrySet().stream().sorted(Map.Entry.<Trigger, Integer>comparingByValue().reversed())
			.forEach(e -> kinds.add(new Bar(e.getKey().label().getString(), e.getValue(), e.getKey().color, null)));
		y = pair(g, x, y, w, two, half,
			(cx, cy, cw) -> barCard(g, cx, cy, cw, "smartshots.profile.biomes", biomes, mouseX, mouseY),
			(cx, cy, cw) -> barCard(g, cx, cy, cw, "smartshots.profile.kinds", kinds, mouseX, mouseY));

		if (!data.mainHand.isEmpty() || !data.offHand.isEmpty()) {
			List<Bar> main = new ArrayList<>();
			data.mainHand.forEach((k, v) -> main.add(new Bar(Names.item(k, data.itemNames), v, Theme.LIME, null)));
			List<Bar> off = new ArrayList<>();
			data.offHand.forEach((k, v) -> off.add(new Bar(Names.item(k, data.itemNames), v, Theme.PURPLE, null)));
			y = pair(g, x, y, w, two, half,
				(cx, cy, cw) -> barCard(g, cx, cy, cw, "smartshots.profile.main_hand", main, mouseX, mouseY),
				(cx, cy, cw) -> barCard(g, cx, cy, cw, "smartshots.profile.off_hand", off, mouseX, mouseY));
		}
		if (!data.companions.isEmpty()) {
			y = companionsCard(g, x, y, w, mouseX, mouseY) + GAP;
		}
		if (!data.places.isEmpty()) {
			y = placesCard(g, x, y, w, mouseX, mouseY) + GAP;
		}
		if (!data.chat.isEmpty()) {
			y = chatCard(g, x, y, w, mouseX, mouseY) + GAP;
		}
		y = sightingsCard(g, x, y, w, mouseX, mouseY);
		return y;
	}

	private void tile(List<String[]> tiles, List<Integer> colors, String value, String key, int color) {
		tiles.add(new String[]{value, Component.translatable(key).getString()});
		colors.add(color);
	}

	private interface CardDraw {
		/** Draws at (x, y) with width w, returns the bottom y. */
		int draw(int x, int y, int w);
	}

	/** Two cards side by side (same height) or one under the other. */
	private int pair(GuiGraphicsExtractor g, int x, int y, int w, boolean two, int half, CardDraw a, CardDraw b) {
		if (!two) {
			y = a.draw(x, y, w) + GAP;
			return b.draw(x, y, w) + GAP;
		}
		int ya = a.draw(x, y, half);
		int yb = b.draw(x + half + GAP, y, half);
		return Math.max(ya, yb) + GAP;
	}

	private int cardTop(GuiGraphicsExtractor g, int x, int y, int w, int h, String key, @Nullable String extra) {
		Ui.card(g, x, y, w, h);
		String t = Component.translatable(key).getString().toUpperCase(GalleryScreen.gameLocale());
		g.text(font, t, x + 10, y + 8, Theme.TEXT_FAINT, false);
		if (extra != null) {
			g.text(font, extra, x + 10 + font.width(t) + 6, y + 8, Theme.alpha(Theme.TEXT_FAINT, 0.7f), false);
		}
		return y + 22;
	}

	private int histCard(GuiGraphicsExtractor g, int x, int y, int w, String key, int[] values, String[] labels, boolean hours,
						 int mouseX, int mouseY) {
		int h = 96;
		int top = cardTop(g, x, y, w, h, key, null);
		int max = 1;
		int peak = 0;
		for (int i = 0; i < values.length; i++) {
			if (values[i] > max) {
				max = values[i];
			}
			if (values[i] > values[peak]) {
				peak = i;
			}
		}
		int areaX = x + 10;
		int areaW = w - 20;
		int areaH = h - 22 - 22;
		int base = top + areaH;
		float step = areaW / (float) values.length;
		int bw = Math.max(2, (int) step - 2);
		for (int i = 0; i < values.length; i++) {
			int bx = areaX + Math.round(i * step);
			int bh = values[i] == 0 ? 1 : Math.max(2, Math.round(areaH * values[i] / (float) max));
			boolean hover = mouseX >= bx && mouseX < bx + (int) step && mouseY >= top && mouseY < base + 12;
			int color = values[i] == 0 ? Theme.alpha(Theme.TEXT_FAINT, 0.3f) : i == peak ? Theme.CYAN : Theme.alpha(Theme.CYAN, hover ? 0.9f : 0.55f);
			Ui.rect(g, bx, base - bh, bw, bh, color);
			if (!labels[i].isEmpty()) {
				int lw = font.width(labels[i]);
				g.text(font, labels[i], hours ? bx : bx + (bw - lw) / 2, base + 4, Theme.TEXT_FAINT, false);
			}
			String label = hours ? String.format("%02d:00–%02d:00", i, (i + 1) % 24) : DayOfWeek.of(i + 1).getDisplayName(TextStyle.FULL, GalleryScreen.gameLocale());
			hits.add(new Hit(bx, top, Math.max(1, (int) step), areaH + 12, null,
				List.of(Component.literal(label).withStyle(ChatFormatting.WHITE), Component.translatable("smartshots.players.tip_count", values[i]).withColor(Theme.TEXT_DIM))));
		}
		return y + h;
	}

	private static final int BAR_ROWS = 6;

	private int barCard(GuiGraphicsExtractor g, int x, int y, int w, String key, List<Bar> bars, int mouseX, int mouseY) {
		int rows = Math.min(BAR_ROWS, bars.size());
		int h = 22 + Math.max(1, rows) * 16 + (bars.size() > rows ? 10 : 0) + 6;
		int top = cardTop(g, x, y, w, h, key, bars.size() > 1 ? String.valueOf(bars.size()) : null);
		int max = bars.stream().mapToInt(Bar::count).max().orElse(1);
		if (bars.isEmpty()) {
			g.text(font, "—", x + 10, top + 2, Theme.TEXT_FAINT, false);
		}
		for (int i = 0; i < rows; i++) {
			Bar b = bars.get(i);
			int ry = top + i * 16;
			String num = String.valueOf(b.count);
			int numW = font.width(num);
			g.text(font, Ui.ellipsize(font, b.label, w - 30 - numW), x + 10, ry, Theme.TEXT, false);
			g.text(font, num, x + w - 10 - numW, ry, Theme.TEXT_DIM, false);
			int barW = w - 20;
			Ui.rect(g, x + 10, ry + 10, barW, 2, Theme.alpha(Theme.TEXT_FAINT, 0.2f));
			Ui.rect(g, x + 10, ry + 10, Math.max(2, Math.round(barW * b.count / (float) max)), 2, Theme.alpha(b.color, 0.85f));
			if (font.width(b.label) > w - 30 - numW) {
				hits.add(new Hit(x + 10, ry, w - 20, 14, b.action, List.of(Component.literal(b.label))));
			}
		}
		if (bars.size() > rows) {
			g.text(font, Component.translatable("smartshots.profile.more", bars.size() - rows).getString(), x + 10, top + rows * 16, Theme.TEXT_FAINT, false);
		}
		return y + h;
	}

	private int companionsCard(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY) {
		int cellW = 132;
		int cols = Math.max(1, (w - 20) / cellW);
		cellW = (w - 20) / cols;
		int shown = Math.min(data.companions.size(), cols * 3);
		int rows = (shown + cols - 1) / cols;
		int h = 22 + rows * 22 + (data.companions.size() > shown ? 10 : 0) + 6;
		int top = cardTop(g, x, y, w, h, "smartshots.profile.with", String.valueOf(data.companions.size()));
		int i = 0;
		for (Map.Entry<String, Integer> e : data.companions.entrySet()) {
			if (i >= shown) {
				break;
			}
			int cx = x + 10 + (i % cols) * cellW;
			int cy = top + (i / cols) * 22;
			String other = e.getKey();
			ShotMeta meta = data.companionMeta.get(other);
			boolean hover = mouseX >= cx && mouseX < cx + cellW - 4 && mouseY >= cy && mouseY < cy + 20 && mouseY > TOP_H;
			if (hover) {
				Ui.rect(g, cx - 2, cy - 2, cellW - 2, 20, Theme.SURFACE_3);
			}
			ChipIcons.draw(g, ShotMask.PLAYER + other, meta, cx, cy, 16);
			String num = "×" + e.getValue();
			int numW = font.width(num);
			Component styled = PlayerNames.styled(meta, other);
			int nameW = cellW - 22 - numW - 8;
			if (styled != null) {
				g.text(font, PlayerNames.fit(font, styled, nameW), cx + 20, cy + 4, Theme.TEXT, false);
			} else {
				g.text(font, Ui.ellipsize(font, other, nameW), cx + 20, cy + 4, Theme.TEXT, false);
			}
			g.text(font, num, cx + cellW - 6 - numW, cy + 4, Theme.TEXT_FAINT, false);
			hits.add(new Hit(cx, cy, cellW - 4, 20, () -> open(other), List.of(Component.literal(other).withStyle(ChatFormatting.WHITE),
				Component.translatable("smartshots.profile.with_tip", e.getValue()).withColor(Theme.TEXT_DIM),
				Component.translatable("smartshots.profile.open_profile").withColor(Theme.TEXT_FAINT))));
			i++;
		}
		if (data.companions.size() > shown) {
			g.text(font, Component.translatable("smartshots.profile.more", data.companions.size() - shown).getString(), x + 10, top + rows * 22, Theme.TEXT_FAINT, false);
		}
		return y + h;
	}

	private int placesCard(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY) {
		int rows = Math.min(8, data.places.size());
		int h = 22 + rows * 14 + (data.places.size() > rows ? 10 : 0) + 6;
		int top = cardTop(g, x, y, w, h, "smartshots.profile.places", String.valueOf(data.places.size()));
		int coordW = Math.min(150, w / 3);
		for (int i = 0; i < rows; i++) {
			Place p = data.places.get(i);
			int ry = top + i * 14;
			boolean hover = mouseX >= x + 4 && mouseX < x + w - 4 && mouseY >= ry - 2 && mouseY < ry + 12 && mouseY > TOP_H;
			if (hover) {
				Ui.rect(g, x + 4, ry - 2, w - 8, 13, Theme.SURFACE_3);
			}
			g.fill(x + 10, ry + 2, x + 14, ry + 6, dimColor(p.dimension));
			String c = coords(p.x, p.y, p.z, p.exact);
			g.text(font, Ui.ellipsize(font, c, coordW), x + 20, ry, Theme.CYAN, false);
			String num = "×" + p.shots.size();
			int numW = font.width(num);
			String where = p.where + " · " + WorldContext.dimensionName(p.dimension);
			g.text(font, Ui.ellipsize(font, where, w - 30 - coordW - numW - 16), x + 20 + coordW + 8, ry, Theme.TEXT_DIM, false);
			g.text(font, num, x + w - 10 - numW, ry, Theme.TEXT_FAINT, false);
			hits.add(new Hit(x + 4, ry - 2, w - 8, 13, () -> openViewer(p.shots, p.shots.getFirst()),
				List.of(Component.literal(where).withStyle(ChatFormatting.WHITE),
					Component.literal(c).withColor(Theme.CYAN),
					Component.translatable(p.exact ? "smartshots.profile.coords_exact" : "smartshots.profile.coords_camera").withColor(Theme.TEXT_FAINT),
					Component.translatable("smartshots.players.tip_count", p.shots.size()).withColor(Theme.TEXT_DIM))));
		}
		if (data.places.size() > rows) {
			g.text(font, Component.translatable("smartshots.profile.more", data.places.size() - rows).getString(), x + 10, top + rows * 14, Theme.TEXT_FAINT, false);
		}
		return y + h;
	}

	private int chatCard(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY) {
		int max = Math.min(10, data.chat.size());
		List<List<net.minecraft.util.FormattedCharSequence>> wrapped = new ArrayList<>();
		int lines = 0;
		for (int i = 0; i < max; i++) {
			List<net.minecraft.util.FormattedCharSequence> l = font.split(Component.literal(data.chat.get(i).text), w - 70);
			if (l.size() > 3) {
				l = l.subList(0, 3);
			}
			wrapped.add(l);
			lines += l.size();
		}
		int h = 22 + lines * 10 + max * 4 + (data.chat.size() > max ? 10 : 0) + 4;
		int top = cardTop(g, x, y, w, h, "smartshots.profile.chat", String.valueOf(data.chat.size()));
		int ry = top;
		for (int i = 0; i < max; i++) {
			ChatLine c = data.chat.get(i);
			List<net.minecraft.util.FormattedCharSequence> l = wrapped.get(i);
			int bh = l.size() * 10 + 2;
			boolean hover = mouseX >= x + 4 && mouseX < x + w - 4 && mouseY >= ry - 1 && mouseY < ry + bh && mouseY > TOP_H;
			if (hover) {
				Ui.rect(g, x + 4, ry - 1, w - 8, bh + 1, Theme.SURFACE_3);
			}
			g.text(font, shortDate(c.time), x + 10, ry, Theme.TEXT_FAINT, false);
			int ly = ry;
			for (var line : l) {
				g.text(font, line, x + 60, ly, hover ? Theme.TEXT : Theme.TEXT_DIM, false);
				ly += 10;
			}
			Library.Shot shot = c.shot;
			hits.add(new Hit(x + 4, ry - 1, w - 8, bh, () -> openViewer(List.of(shot), shot),
				List.of(Component.literal(ShotInfo.dateTime(c.time)), Component.translatable("smartshots.profile.open_shot").withColor(Theme.TEXT_FAINT))));
			ry += bh + 2;
		}
		if (data.chat.size() > max) {
			g.text(font, Component.translatable("smartshots.profile.more", data.chat.size() - max).getString(), x + 10, ry, Theme.TEXT_FAINT, false);
		}
		return y + h;
	}

	private int sightingsCard(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY) {
		int n = data.sightings.size();
		int h = 22 + n * ROW_H + 4;
		int top = cardTop(g, x, y, w, h, "smartshots.profile.sightings", String.valueOf(n));
		List<Library.Shot> all = allShots();
		int tw = (ROW_H - 6) * 16 / 9;
		for (int i = 0; i < n; i++) {
			int ry = top + i * ROW_H;
			if (ry > height || ry + ROW_H < TOP_H) {
				continue;
			}
			Sighting s = data.sightings.get(i);
			ShotMeta m = s.shot.meta;
			boolean hover = mouseX >= x + 4 && mouseX < x + w - 4 && mouseY >= ry && mouseY < ry + ROW_H - 2 && mouseY > TOP_H;
			if (hover) {
				Ui.rect(g, x + 4, ry, w - 8, ROW_H - 2, Theme.SURFACE_3);
			}
			drawThumb(g, s.shot, x + 8, ry + 2, tw, ROW_H - 6);
			int tx = x + 8 + tw + 8;
			int textW = w - (tx - x) - 10;
			Trigger t = m.trigger();
			g.text(font, Ui.ellipsize(font, ShotInfo.dateTime(m.time), textW - 70), tx, ry + 3, Theme.TEXT, false);
			String kind = t.label().getString();
			g.text(font, kind, x + w - 10 - font.width(kind), ry + 3, t.color, false);
			String where = ShotInfo.where(s.shot) + (m.dimension != null ? " · " + WorldContext.dimensionName(m.dimension) : "")
				+ (m.biome != null ? " · " + Names.biome(m.biome) : "");
			List<String> held = m.playerItems(s.nickThere);
			List<String> gear = m.playerGear(s.nickThere);
			int hx = tx;
			// Gear: hands, then helmet to boots; a purple dot = enchanted, a cyan dot = trim.
			for (int slot = 0; slot < dev.vadyanik.smartshots.storage.Gear.SLOTS; slot++) {
				dev.vadyanik.smartshots.storage.Gear.Piece p = gear != null ? dev.vadyanik.smartshots.storage.Gear.parse(gear.get(slot))
					: slot < 2 && held != null && !held.get(slot).isEmpty()
					? new dev.vadyanik.smartshots.storage.Gear.Piece(held.get(slot), false, "", "") : null;
				if (p == null) {
					continue;
				}
				ChipIcons.draw(g, ShotMask.ITEM + p.id(), m, hx, ry + 14, 10);
				if (p.enchanted()) {
					g.fill(hx + 8, ry + 14, hx + 10, ry + 16, Theme.PURPLE);
				}
				if (p.trimmed()) {
					g.fill(hx + 8, ry + 22, hx + 10, ry + 24, Theme.CYAN);
				}
				hx += 12;
			}
			if (hx > tx) {
				hx += 2;
			}
			g.text(font, Ui.ellipsize(font, where, textW - (hx - tx)), hx, ry + 15, Theme.TEXT_DIM, false);
			if (m.dimension != null) {
				String c = coords(s.x(), s.y(), s.z(), s.pos != null);
				double d = s.distance();
				if (d >= 0) {
					c += "  ·  " + Component.translatable("smartshots.profile.distance", Math.round(d)).getString();
				}
				int others = m.players.size() - 1;
				if (others > 0) {
					c += "  ·  " + Component.translatable("smartshots.profile.others", others).getString();
				}
				g.text(font, Ui.ellipsize(font, c, textW), tx, ry + 27, s.pos != null ? Theme.CYAN : Theme.alpha(Theme.CYAN, 0.6f), false);
			}
			if (data.metShot == s.shot) {
				String met = Component.translatable("smartshots.profile.first_meeting").getString();
				g.text(font, met, x + w - 10 - font.width(met), ry + 15, Trigger.NEW_PLAYER.color, false);
			}
			List<Component> tip = dev.vadyanik.smartshots.storage.Gear.lines(m, s.nickThere);
			if (tip.isEmpty()) {
				tip = null;
			}
			hits.add(new Hit(x + 4, ry, w - 8, ROW_H - 2, () -> openViewer(all, s.shot), tip));
		}
		return y + h;
	}

	private void drawThumb(GuiGraphicsExtractor g, Library.Shot shot, int x, int y, int w, int h) {
		Ui.rect(g, x, y, w, h, Theme.SURFACE_2);
		Textures.Tex tex = Textures.thumb(shot.file);
		if (tex.ready()) {
			Textures.drawCover(g, tex, x, y, w, h);
		}
	}

	// ------------------------------------------------------------------ text helpers

	private int section(GuiGraphicsExtractor g, int x, int y, String key) {
		g.text(font, Component.translatable(key).getString().toUpperCase(GalleryScreen.gameLocale()), x, y, Theme.TEXT_FAINT, false);
		return y + 12;
	}

	private int wrap(GuiGraphicsExtractor g, String text, int x, int y, int w, int color) {
		for (var line : font.split(Component.literal(text), w)) {
			g.text(font, line, x, y, color, false);
			y += 10;
		}
		return y + 2;
	}

	private static String coords(double x, double y, double z, boolean exact) {
		return (exact ? "" : "≈ ") + String.format(Locale.ROOT, "%.0f, %.0f, %.0f", x, y, z);
	}

	private static int dimColor(String dim) {
		return switch (dim == null ? "" : dim) {
			case "minecraft:overworld" -> Theme.GREEN;
			case "minecraft:the_nether" -> Theme.CORAL;
			case "minecraft:the_end" -> Theme.PURPLE;
			default -> Theme.CYAN;
		};
	}

	private static String shortDate(long time) {
		return DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
			.withLocale(GalleryScreen.gameLocale())
			.withZone(ZoneId.systemDefault())
			.format(Instant.ofEpochMilli(time));
	}

	private static String ago(long time) {
		long min = Math.max(0, (System.currentTimeMillis() - time) / 60000);
		if (min < 1) {
			return Component.translatable("smartshots.profile.ago.now").getString();
		}
		if (min < 60) {
			return Component.translatable("smartshots.profile.ago.minutes", min).getString();
		}
		long h = min / 60;
		if (h < 24) {
			return Component.translatable("smartshots.profile.ago.hours", h).getString();
		}
		long d = h / 24;
		if (d < 31) {
			return Component.translatable("smartshots.profile.ago.days", d).getString();
		}
		if (d < 365) {
			return Component.translatable("smartshots.profile.ago.months", d / 30).getString();
		}
		return Component.translatable("smartshots.profile.ago.years", d / 365).getString();
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || event.y() <= TOP_H) {
			return false;
		}
		for (Hit h : hits) {
			if (h.action != null && h.contains(event.x(), event.y())) {
				Button.playButtonClickSound(minecraft.getSoundManager());
				h.action.run();
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		if (x > leftW) {
			scroll = Mth.clamp(scroll - scrollY * 30, 0, maxScroll());
			return true;
		}
		return false;
	}

	/** For tests. */
	public void scrollTo(double s) {
		scroll = s;
	}
}
