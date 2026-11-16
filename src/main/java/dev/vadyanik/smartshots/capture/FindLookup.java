package dev.vadyanik.smartshots.capture;

import dev.vadyanik.smartshots.SmartShots;
import dev.vadyanik.smartshots.storage.ScreenshotStore;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PepeLand only: opening a player's profile sends {@code /find <nick>} and keeps the server's
 * answer (which world they are in, or that they are offline). The answer is shown in the profile,
 * written to the game log and appended to {@code screenshots/.smartshots-find.log}.
 */
public final class FindLookup {
	private static final long WINDOW_MS = 2500;
	private static final long REPEAT_MS = 20_000;
	private static final int OTHER_MAX = 2;

	public enum Status {WAITING, REPLIED, NO_REPLY}

	public static final class Result {
		public final String nick;
		public final long sentAt = System.currentTimeMillis();
		public volatile Status status = Status.WAITING;
		/** What the server answered (lines mentioning the nick, else the first system lines after the command). */
		public final List<String> lines = new ArrayList<>();
		final List<String> other = new ArrayList<>();
		String server = "";

		Result(String nick) {
			this.nick = nick;
		}
	}

	private static final Map<String, Result> RESULTS = new HashMap<>();
	private static Result pending;

	private FindLookup() {
	}

	/** Playing on PepeLand right now. */
	public static boolean onPepeland(Minecraft mc) {
		if (mc.level == null || mc.player == null || mc.getCurrentServer() == null || mc.getSingleplayerServer() != null) {
			return false;
		}
		return isPepelandHost(mc.getCurrentServer().ip);
	}

	public static boolean isPepelandHost(String ip) {
		String host = ip.strip().toLowerCase(Locale.ROOT);
		int colon = host.lastIndexOf(':');
		if (colon > 0) {
			host = host.substring(0, colon);
		}
		return host.equals("pepeland.net") || host.endsWith(".pepeland.net");
	}

	public static Result result(String nick) {
		return RESULTS.get(nick.toLowerCase(Locale.ROOT));
	}

	/** Sends the command (at most once per 20 s per nick). Call on the render thread. */
	public static void query(Minecraft mc, String nick) {
		if (!onPepeland(mc) || nick == null || nick.isBlank() || !nick.matches("[A-Za-z0-9_]{1,16}")) {
			return;
		}
		if (nick.equalsIgnoreCase(mc.getUser().getName())) {
			return;
		}
		String key = nick.toLowerCase(Locale.ROOT);
		Result old = RESULTS.get(key);
		if (old != null && System.currentTimeMillis() - old.sentAt < REPEAT_MS) {
			return;
		}
		Result r = new Result(nick);
		r.server = mc.getCurrentServer().ip;
		RESULTS.put(key, r);
		pending = r;
		mc.getConnection().sendCommand("find " + nick);
	}

	/** Every system message; collects the answer while a query is pending. */
	public static void onMessage(Component message) {
		Result r = pending;
		if (r == null || System.currentTimeMillis() - r.sentAt > WINDOW_MS) {
			return;
		}
		String text = message.getString().strip();
		if (text.isEmpty()) {
			return;
		}
		if (text.toLowerCase(Locale.ROOT).contains(r.nick.toLowerCase(Locale.ROOT))) {
			r.lines.add(text);
		} else if (r.other.size() < OTHER_MAX) {
			r.other.add(text);
		}
	}

	/** A /find answer ("в сети ..." / "не в сети"). */
	public static boolean isAnswer(String line) {
		return line.toLowerCase(Locale.ROOT).contains("в сети");
	}

	/** True when the answer says the player is not online. */
	public static boolean isOffline(String line) {
		return line.toLowerCase(Locale.ROOT).contains("не в сети");
	}

	public static void tick() {
		Result r = pending;
		if (r == null || System.currentTimeMillis() - r.sentAt <= WINDOW_MS) {
			return;
		}
		pending = null;
		// PepeLand answers "<nick> в сети на сервере <name>" or "<nick> не в сети.": ignore join/leave
		// notices and chat that merely mention the nick when the real answer came.
		List<String> answers = r.lines.stream().filter(FindLookup::isAnswer).toList();
		if (!answers.isEmpty()) {
			r.lines.clear();
			r.lines.addAll(answers);
		} else if (r.lines.isEmpty()) {
			r.lines.addAll(r.other);
		}
		r.status = r.lines.isEmpty() ? Status.NO_REPLY : Status.REPLIED;
		String reply = r.lines.isEmpty() ? "(no reply)" : String.join(" | ", r.lines);
		SmartShots.LOGGER.info("/find {} on {}: {}", r.nick, r.server, reply);
		String line = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "\t" + r.server + "\t" + r.nick + "\t" + reply + "\n";
		ScreenshotStore.IO.execute(() -> {
			try {
				Files.createDirectories(ScreenshotStore.root());
				Files.writeString(ScreenshotStore.root().resolve(".smartshots-find.log"), line, StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			} catch (Exception e) {
				SmartShots.LOGGER.warn("Couldn't write the /find log", e);
			}
		});
	}
}
