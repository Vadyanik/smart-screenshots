package dev.vadyanik.smartshots.storage;

import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * What a player wore and held, only what anyone can see: item, an enchantment glint (not which
 * enchantments) and armor trims. Six slots: main hand, off hand, head, chest, legs, feet; each
 * is {@code ""} (empty) or {@code "<item id>;<ench 0|1>;<trim pattern id>;<trim material id>"}.
 */
public final class Gear {
	public static final int SLOTS = 6;
	private static final String[] LABELS = {
		"smartshots.info.main_hand", "smartshots.info.off_hand",
		"smartshots.gear.head", "smartshots.gear.chest", "smartshots.gear.legs", "smartshots.gear.feet"};

	public record Piece(String id, boolean enchanted, String pattern, String material) {
		public boolean trimmed() {
			return !pattern.isEmpty() && !material.isEmpty();
		}
	}

	private Gear() {
	}

	public static String encode(String id, boolean enchanted, String pattern, String material) {
		return id + ";" + (enchanted ? "1" : "0") + ";" + (pattern == null ? "" : pattern) + ";" + (material == null ? "" : material);
	}

	/** Null for an empty slot. */
	public static Piece parse(String s) {
		if (s == null || s.isEmpty()) {
			return null;
		}
		String[] p = s.split(";", -1);
		return new Piece(p[0], p.length > 1 && p[1].equals("1"), p.length > 2 ? p[2] : "", p.length > 3 ? p[3] : "");
	}

	public static boolean allEmpty(String[] gear) {
		for (String s : gear) {
			if (!s.isEmpty()) {
				return false;
			}
		}
		return true;
	}

	/** Tooltip lines: hands, then armor from the head down. Hands of old shots come from playerItems. */
	public static List<Component> lines(ShotMeta m, String nick) {
		List<Component> out = new ArrayList<>();
		List<String> gear = m.playerGear(nick);
		List<String> held = m.playerItems(nick);
		for (int i = 0; i < SLOTS; i++) {
			Piece p = gear != null ? parse(gear.get(i)) : null;
			if (p == null && gear == null && i < 2 && held != null && !held.get(i).isEmpty()) {
				p = new Piece(held.get(i), false, "", "");
			}
			if (p == null) {
				continue;
			}
			String name = dev.vadyanik.smartshots.search.Names.item(p.id(), m.names);
			if (p.enchanted()) {
				name += " " + Component.translatable("smartshots.gear.enchanted").getString();
			}
			Component line = Component.translatable(LABELS[i], name);
			out.add(line.copy().withColor(0xA0A0B0));
			if (p.trimmed()) {
				out.add(Component.literal("   ").append(Component.translatable("smartshots.gear.trim",
					Component.translatable(key("trim_pattern", p.pattern())),
					Component.translatable(key("trim_material", p.material())))).withColor(0x707080));
			}
		}
		return out;
	}

	private static String key(String prefix, String id) {
		int c = id.indexOf(':');
		return prefix + "." + (c < 0 ? "minecraft." + id : id.substring(0, c) + "." + id.substring(c + 1));
	}
}
