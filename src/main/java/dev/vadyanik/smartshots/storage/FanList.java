package dev.vadyanik.smartshots.storage;

import dev.vadyanik.smartshots.config.SmartShotsConfig;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Players who get a shot every time they are well in view, not just the first time (the "fan
 * list", kept in the config). To stay sane when someone is in view all the time, each fan gets at
 * most one shot per {@link SmartShotsConfig#fanCooldownMinutes}; the time of the last one is
 * remembered across sessions in {@code screenshots/.smartshots-fans.json}.
 */
public final class FanList {
	private static final Type MAP = new com.google.gson.reflect.TypeToken<LinkedHashMap<String, Long>>() {
	}.getType();

	/** Lower-case nickname -> time of the last fan shot (ms). */
	private static Map<String, Long> last;

	private FanList() {
	}

	private static Path file() {
		return ScreenshotStore.root().resolve(".smartshots-fans.json");
	}

	private static synchronized Map<String, Long> last() {
		if (last == null) {
			Map<String, Long> read = Json.read(file(), MAP);
			last = read != null ? read : new LinkedHashMap<>();
		}
		return last;
	}

	private static String key(String nick) {
		return nick.strip().toLowerCase(Locale.ROOT);
	}

	public static boolean active() {
		SmartShotsConfig c = SmartShotsConfig.get();
		return c.fanEnabled && !c.fans.isEmpty();
	}

	public static boolean isFan(String nick) {
		if (nick == null) {
			return false;
		}
		String k = key(nick);
		for (String f : SmartShotsConfig.get().fans) {
			if (key(f).equals(k)) {
				return true;
			}
		}
		return false;
	}

	/** Adds or removes; returns whether the player is a fan afterwards. */
	public static boolean toggle(String nick) {
		var fans = SmartShotsConfig.get().fans;
		String k = key(nick);
		boolean removed = fans.removeIf(f -> key(f).equals(k));
		if (!removed) {
			fans.add(nick.strip());
		}
		SmartShotsConfig.save();
		return !removed;
	}

	/** A fan whose last shot is older than the pause (or who never got one). */
	public static boolean due(String nick) {
		if (!active() || !isFan(nick)) {
			return false;
		}
		Long t = last().get(key(nick));
		long pause = SmartShotsConfig.get().fanCooldownMinutes * 60_000L;
		return t == null || System.currentTimeMillis() - t >= pause;
	}

	public static void mark(Map<UUID, String> shot) {
		long now = System.currentTimeMillis();
		Map<String, Long> m = last();
		synchronized (FanList.class) {
			for (String nick : shot.values()) {
				if (isFan(nick)) {
					m.put(key(nick), now);
				}
			}
			Map<String, Long> copy = new LinkedHashMap<>(m);
			ScreenshotStore.IO.execute(() -> Json.write(file(), copy));
		}
	}
}
