package dev.vadyanik.smartshots.storage;

import dev.vadyanik.smartshots.SmartShots;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Copies a set of shots (the gallery's current search result) into
 * {@code <screenshots>/exports/<query>-<time>/}: the images as they look now plus a
 * {@code .smartshots.json} with their metadata, so the folder is a small library of its own.
 */
public final class ShotExporter {
	public static final String DIR = "exports";

	private ShotExporter() {
	}

	/** IO thread. Returns the new folder. */
	public static Path export(Path root, List<Library.Shot> shots, String query) throws IOException {
		String slug = query == null ? "" : query.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "-").replaceAll("^-+|-+$", "");
		if (slug.length() > 40) {
			slug = slug.substring(0, 40);
		}
		String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
		Path dir = root.resolve(DIR).resolve((slug.isEmpty() ? "all" : slug) + "-" + stamp);
		Files.createDirectories(dir);
		Map<String, ShotMeta> metas = new LinkedHashMap<>();
		Set<String> used = new HashSet<>();
		for (Library.Shot s : shots) {
			String name = s.file.getFileName().toString();
			String unique = name;
			for (int i = 2; !used.add(unique.toLowerCase(Locale.ROOT)); i++) {
				int dot = name.lastIndexOf('.');
				unique = (dot < 0 ? name : name.substring(0, dot)) + "_" + i + (dot < 0 ? "" : name.substring(dot));
			}
			try {
				Files.copy(s.file, dir.resolve(unique), StandardCopyOption.REPLACE_EXISTING);
				metas.put(unique, s.meta);
			} catch (IOException e) {
				SmartShots.LOGGER.warn("Couldn't export {}", s.file, e);
			}
		}
		Json.write(dir.resolve(ScreenshotStore.SHOTS_FILE), metas);
		return dir;
	}
}
