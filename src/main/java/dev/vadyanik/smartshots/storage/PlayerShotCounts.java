package dev.vadyanik.smartshots.storage;

import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.config.SmartShotsConfig;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How many shots each player is on, across the whole game (every instance), and the median of
 * that: players below it get shots again ("balance", see capture.PlayerMeet). Counted once in the
 * background after start, then kept up to date as shots are saved and deleted.
 */
public final class PlayerShotCounts {
	private static final Type MAP = new com.google.gson.reflect.TypeToken<LinkedHashMap<String, Long>>() {
	}.getType();
	/** Never below this, or a young library (median 0-1) would shoot nobody. */
	private static final int MIN_THRESHOLD = 2;

	private static final Map<String, Integer> COUNTS = new ConcurrentHashMap<>();
	private static volatile boolean ready;
	private static volatile boolean scanning;
	private static volatile int median;
	private static long medianAt;
	/** Lower-case nickname -> time of the last balance shot (ms). */
	private static Map<String, Long> last;
	private static final ArrayDeque<Long> HOUR = new ArrayDeque<>();

	private PlayerShotCounts() {
	}

	private static String key(String nick) {
		return nick.strip().toLowerCase(Locale.ROOT);
	}

	private static Path file() {
		return ScreenshotStore.root().resolve(".smartshots-balance.json");
	}

	public static boolean ready() {
		return ready;
	}

	/** Starts the background count once (main thread, any time in a world). */
	public static void ensureScanned(Minecraft mc) {
		if (ready || scanning) {
			return;
		}
		scanning = true;
		Path gameDir = mc.gameDirectory.toPath();
		Path root = ScreenshotStore.root();
		ScreenshotStore.IO.execute(() -> {
			try {
				Map<String, Integer> counts = new java.util.HashMap<>();
				Library lib = Library.scan(root);
				for (Library.Shot s : lib.shots) {
					count(counts, s.meta);
				}
				Library.Node others = Library.scanOthers(gameDir, root);
				if (others != null) {
					Library tmp = new Library();
					tmp.attachOthers(others);
					for (Library.Shot s : tmp.shots) {
						count(counts, s.meta);
					}
				}
				// Shots saved while the scan ran are already in COUNTS; keep the larger value.
				counts.forEach((k, v) -> COUNTS.merge(k, v, Math::max));
				medianAt = 0;
				ready = true;
			} catch (RuntimeException e) {
				SmartShots.LOGGER.warn("Couldn't count shots per player", e);
			} finally {
				scanning = false;
			}
		});
	}

	private static void count(Map<String, Integer> counts, ShotMeta m) {
		if (m.players == null) {
			return;
		}
		for (String nick : new java.util.LinkedHashSet<>(m.players)) {
			counts.merge(key(nick), 1, Integer::sum);
		}
	}

	/** A shot with these players was saved. */
	public static void added(ShotMeta m) {
		if (m.players != null) {
			for (String nick : new java.util.LinkedHashSet<>(m.players)) {
				COUNTS.merge(key(nick), 1, Integer::sum);
			}
			medianAt = 0;
		}
	}

	/** A shot with these players was deleted. */
	public static void removed(ShotMeta m) {
		if (m != null && m.players != null) {
			for (String nick : new java.util.LinkedHashSet<>(m.players)) {
				COUNTS.computeIfPresent(key(nick), (k, v) -> v > 1 ? v - 1 : null);
			}
			medianAt = 0;
		}
	}

	public static int count(String nick) {
		return COUNTS.getOrDefault(key(nick), 0);
	}

	/** Median shots per player over players that are on at least one shot (recomputed at most once a minute). */
	public static int median() {
		long now = System.currentTimeMillis();
		if (medianAt == 0 || now - medianAt > 60_000) {
			medianAt = now;
			median = medianOf(COUNTS.values());
		}
		return median;
	}

	public static int medianOf(Collection<Integer> values) {
		int[] a = values.stream().filter(v -> v > 0).mapToInt(Integer::intValue).sorted().toArray();
		if (a.length == 0) {
			return 0;
		}
		return a.length % 2 == 1 ? a[a.length / 2] : (a[a.length / 2 - 1] + a[a.length / 2] + 1) / 2;
	}

	/** Below this many shots a player is shot again. */
	public static int threshold() {
		return Math.max(median(), MIN_THRESHOLD);
	}

	private static synchronized Map<String, Long> last() {
		if (last == null) {
			Map<String, Long> read = Json.read(file(), MAP);
			last = read != null ? read : new LinkedHashMap<>();
		}
		return last;
	}

	/** A known player on fewer shots than the median, whose own pause is over, within the hourly limit. */
	public static boolean due(String nick) {
		SmartShotsConfig c = SmartShotsConfig.get();
		if (!c.balanceEnabled || !ready || count(nick) >= threshold()) {
			return false;
		}
		long now = System.currentTimeMillis();
		Long t;
		synchronized (PlayerShotCounts.class) {
			t = last().get(key(nick));
			while (!HOUR.isEmpty() && now - HOUR.peekFirst() > 3_600_000L) {
				HOUR.pollFirst();
			}
			if (HOUR.size() >= c.balanceMaxPerHour) {
				return false;
			}
		}
		return t == null || now - t >= c.balanceMinGapMinutes * 60_000L;
	}

	/** A balance shot was taken with these players on it. */
	public static void mark(Collection<String> nicks) {
		long now = System.currentTimeMillis();
		synchronized (PlayerShotCounts.class) {
			Map<String, Long> m = last();
			for (String nick : nicks) {
				m.put(key(nick), now);
			}
			HOUR.addLast(now);
			Map<String, Long> copy = new LinkedHashMap<>(m);
			ScreenshotStore.IO.execute(() -> Json.write(file(), copy));
		}
	}
}
