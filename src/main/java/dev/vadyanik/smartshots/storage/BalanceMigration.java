package dev.vadyanik.smartshots.storage;

import dev.vadyanik.smartshots.config.SmartShotsConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * Before 1.20 shots of players under the median ("balance") were saved as fan shots, tagged
 * {@code fan:<nick>}. Once, on the first gallery load, fan shots taken since balance shots existed
 * whose players aren't on the fan list are turned into balance shots ({@code balance:<nick>}).
 */
public final class BalanceMigration {
	/** 1.17.0 (fan list) was released at this moment; balance shots came right after it. */
	private static final long SINCE = 1_794_837_833_000L;

	private BalanceMigration() {
	}

	/** Main thread, with a freshly scanned library. Returns how many shots changed. */
	public static int run(Library lib) {
		SmartShotsConfig cfg = SmartShotsConfig.get();
		if (cfg.balanceMigrated2 || lib == null) {
			return 0;
		}
		cfg.balanceMigrated2 = true;
		SmartShotsConfig.save();
		List<java.nio.file.Path> files = new ArrayList<>();
		for (Library.Shot s : lib.shots) {
			ShotMeta m = s.meta;
			if (s.pack != null || m.trigger() != Trigger.FAN || m.time < SINCE || anyFan(m.tags)) {
				continue;
			}
			convert(m);
			s.refreshDoc();
			files.add(s.file);
		}
		// One write per folder: per-shot writes of a big folder kept new shots from saving for minutes.
		ScreenshotStore.updateMetas(files, BalanceMigration::convert);
		return files.size();
	}

	private static boolean anyFan(List<String> tags) {
		for (String t : tags) {
			if (t.startsWith("fan:") && FanList.isFan(t.substring(4))) {
				return true;
			}
		}
		return false;
	}

	private static void convert(ShotMeta m) {
		if (m.trigger() != Trigger.FAN) {
			return;
		}
		m.trigger = Trigger.BALANCE.id;
		List<String> tags = new ArrayList<>();
		for (String t : m.tags) {
			tags.add(t.startsWith("fan:") ? "balance:" + t.substring(4) : t);
		}
		m.tags = tags;
	}
}
