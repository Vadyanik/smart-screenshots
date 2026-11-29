package dev.vadyanik.smartshots.config;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Keys inside the mod's screens. Each one can be rebound in the mod settings (stored in
 * {@link SmartShotsConfig#hotkeys} as {@code "ctrl+shift+key.keyboard.s"}, empty = unbound).
 * In-game keys (gallery, panorama...) are vanilla {@code KeyMapping}s; the settings edit those too.
 *
 * <p>Modifiers must match exactly, so {@code S} and {@code Shift+S} can do different things.
 */
public enum Hotkey {
	GALLERY_SEARCH(Ctx.GALLERY, "search", Combo.CTRL, InputConstants.KEY_F),
	GALLERY_COPY(Ctx.GALLERY, "copy_hovered", Combo.CTRL, InputConstants.KEY_C),
	GALLERY_PLAYERS(Ctx.GALLERY, "players", Combo.CTRL, InputConstants.KEY_P),
	GALLERY_EXPORT(Ctx.GALLERY, "export", Combo.CTRL, InputConstants.KEY_E),
	GALLERY_SETTINGS(Ctx.GALLERY, "settings", Combo.CTRL, InputConstants.KEY_COMMA),
	GALLERY_FOLDER(Ctx.GALLERY, "folder", Combo.CTRL, InputConstants.KEY_O),
	GALLERY_SHOW_AUTO(Ctx.GALLERY, "show_auto", Combo.CTRL, InputConstants.KEY_H),
	GALLERY_SORT(Ctx.GALLERY, "sort", Combo.CTRL, InputConstants.KEY_R),
	GALLERY_FILTER_PREV(Ctx.GALLERY, "filter_prev", Combo.ALT, InputConstants.KEY_LEFT),
	GALLERY_FILTER_NEXT(Ctx.GALLERY, "filter_next", Combo.ALT, InputConstants.KEY_RIGHT),

	VIEWER_PREV(Ctx.VIEWER, "prev", 0, InputConstants.KEY_LEFT),
	VIEWER_NEXT(Ctx.VIEWER, "next", 0, InputConstants.KEY_RIGHT),
	VIEWER_INFO(Ctx.VIEWER, "info", 0, InputConstants.KEY_I),
	VIEWER_DELETE(Ctx.VIEWER, "delete", 0, InputConstants.KEY_DELETE),
	VIEWER_FOLDER(Ctx.VIEWER, "open_folder", Combo.SHIFT, InputConstants.KEY_O),
	VIEWER_OPEN(Ctx.VIEWER, "open_file", 0, InputConstants.KEY_O),
	VIEWER_COPY(Ctx.VIEWER, "copy", Combo.CTRL, InputConstants.KEY_C),
	VIEWER_SHARE(Ctx.VIEWER, "share", 0, InputConstants.KEY_U),
	VIEWER_COMPARE(Ctx.VIEWER, "compare", 0, InputConstants.KEY_T),
	VIEWER_EDIT(Ctx.VIEWER, "edit", 0, InputConstants.KEY_E),
	VIEWER_MAP(Ctx.VIEWER, "map", 0, InputConstants.KEY_M),
	VIEWER_WAYPOINT(Ctx.VIEWER, "waypoint", 0, InputConstants.KEY_W),
	VIEWER_NOTE(Ctx.VIEWER, "note", 0, InputConstants.KEY_N),
	VIEWER_FAVORITE(Ctx.VIEWER, "favorite", 0, InputConstants.KEY_F),
	VIEWER_RESET(Ctx.VIEWER, "reset", 0, InputConstants.KEY_0),
	VIEWER_SPHERE(Ctx.VIEWER, "sphere", 0, InputConstants.KEY_P),
	VIEWER_FRAME(Ctx.VIEWER, "frame", 0, InputConstants.KEY_R),
	VIEWER_SAVE_VIEW(Ctx.VIEWER, "save_view", 0, InputConstants.KEY_S),
	VIEWER_CONVERT(Ctx.VIEWER, "convert", Combo.SHIFT, InputConstants.KEY_S),

	EDITOR_DONE(Ctx.EDITOR, "done", Combo.CTRL, InputConstants.KEY_RETURN),
	EDITOR_SAVE(Ctx.EDITOR, "save", Combo.CTRL, InputConstants.KEY_S),
	EDITOR_UNDO(Ctx.EDITOR, "undo", Combo.CTRL, InputConstants.KEY_Z),
	EDITOR_REDO(Ctx.EDITOR, "redo", Combo.CTRL, InputConstants.KEY_Y),
	EDITOR_COPY(Ctx.EDITOR, "copy", Combo.CTRL, InputConstants.KEY_C),
	EDITOR_SHARE(Ctx.EDITOR, "share", 0, InputConstants.KEY_U),
	EDITOR_CLEAR(Ctx.EDITOR, "clear", Combo.SHIFT, InputConstants.KEY_DELETE),
	EDITOR_SIZE_DOWN(Ctx.EDITOR, "size_down", 0, InputConstants.KEY_LBRACKET),
	EDITOR_SIZE_UP(Ctx.EDITOR, "size_up", 0, InputConstants.KEY_RBRACKET),
	EDITOR_ZOOM_RESET(Ctx.EDITOR, "zoom_reset", 0, InputConstants.KEY_0),
	EDITOR_TOOL_MOVE(Ctx.EDITOR, "tool.move", 0, InputConstants.KEY_V),
	EDITOR_TOOL_PEN(Ctx.EDITOR, "tool.pen", 0, InputConstants.KEY_P),
	EDITOR_TOOL_MARKER(Ctx.EDITOR, "tool.marker", 0, InputConstants.KEY_M),
	EDITOR_TOOL_LINE(Ctx.EDITOR, "tool.line", 0, InputConstants.KEY_L),
	EDITOR_TOOL_ARROW(Ctx.EDITOR, "tool.arrow", 0, InputConstants.KEY_A),
	EDITOR_TOOL_RECT(Ctx.EDITOR, "tool.rect", 0, InputConstants.KEY_R),
	EDITOR_TOOL_ELLIPSE(Ctx.EDITOR, "tool.ellipse", 0, InputConstants.KEY_O),
	EDITOR_TOOL_TEXT(Ctx.EDITOR, "tool.text", 0, InputConstants.KEY_T),
	EDITOR_TOOL_COUNTER(Ctx.EDITOR, "tool.counter", 0, InputConstants.KEY_N),
	EDITOR_TOOL_STICKER(Ctx.EDITOR, "tool.sticker", 0, InputConstants.KEY_I),
	EDITOR_TOOL_CAPTION(Ctx.EDITOR, "tool.caption", 0, InputConstants.KEY_G),
	EDITOR_TOOL_BLUR(Ctx.EDITOR, "tool.blur", 0, InputConstants.KEY_B),
	EDITOR_TOOL_PIXELATE(Ctx.EDITOR, "tool.pixelate", 0, InputConstants.KEY_X),
	EDITOR_TOOL_SPOTLIGHT(Ctx.EDITOR, "tool.spotlight", 0, InputConstants.KEY_S),
	EDITOR_TOOL_FILTER(Ctx.EDITOR, "tool.filter", 0, InputConstants.KEY_F),
	EDITOR_TOOL_CROP(Ctx.EDITOR, "tool.crop", 0, InputConstants.KEY_C),
	EDITOR_TOOL_ERASER(Ctx.EDITOR, "tool.eraser", 0, InputConstants.KEY_E),

	PLAYERS_SORT(Ctx.PLAYERS, "sort", Combo.CTRL, InputConstants.KEY_R),
	PROFILE_FAN(Ctx.PLAYERS, "fan", Combo.CTRL, InputConstants.KEY_S),
	PROFILE_SHOTS(Ctx.PLAYERS, "shots", Combo.CTRL, InputConstants.KEY_G);

	/** Where a key works; keys only clash within one context. */
	public enum Ctx { GALLERY, VIEWER, EDITOR, PLAYERS }

	public final Ctx ctx;
	public final String id;
	public final Combo def;

	Hotkey(Ctx ctx, String id, int mods, int key) {
		this.ctx = ctx;
		this.id = id;
		this.def = new Combo(key, mods);
	}

	/** Config key: {@code viewer.favorite}. */
	public String configKey() {
		return ctx.name().toLowerCase(Locale.ROOT) + "." + id;
	}

	public Component label() {
		return Component.translatable("smartshots.hotkey." + configKey());
	}

	/** The current binding, {@link Combo#NONE} when unbound. */
	public Combo combo() {
		String s = SmartShotsConfig.get().hotkeys.get(configKey());
		return s == null ? def : Combo.parse(s);
	}

	public void set(Combo c) {
		if (c.equals(def)) {
			SmartShotsConfig.get().hotkeys.remove(configKey());
		} else {
			SmartShotsConfig.get().hotkeys.put(configKey(), c.save());
		}
	}

	public boolean matches(KeyEvent e) {
		return combo().matches(e);
	}

	/** {@code base (Ctrl+F)}, or just {@code base} when unbound: for button tooltips. */
	public Component tooltip(Component base) {
		Combo c = combo();
		return c.isNone() ? base : Component.empty().append(base).append(" (" + c.display() + ")");
	}

	public Component tooltip(String key) {
		return tooltip(Component.translatable(key));
	}

	/** Other hotkeys of the same context bound to the same combo. */
	public List<Hotkey> clashes() {
		List<Hotkey> out = new ArrayList<>();
		Combo c = combo();
		if (c.isNone()) {
			return out;
		}
		for (Hotkey h : values()) {
			if (h != this && h.ctx == ctx && h.combo().equals(c)) {
				out.add(h);
			}
		}
		return out;
	}

	/** Key + exact modifiers. */
	public record Combo(int key, int mods) {
		public static final int CTRL = 1;
		public static final int SHIFT = 2;
		public static final int ALT = 4;
		public static final Combo NONE = new Combo(InputConstants.UNKNOWN.getValue(), 0);

		public boolean isNone() {
			return key == InputConstants.UNKNOWN.getValue();
		}

		public static Combo of(KeyEvent e) {
			int m = (e.hasControlDownWithQuirk() ? CTRL : 0) | (e.hasShiftDown() ? SHIFT : 0) | (e.hasAltDown() ? ALT : 0);
			return new Combo(e.key(), m);
		}

		public boolean matches(KeyEvent e) {
			return !isNone() && e.key() == key && of(e).mods == mods;
		}

		/** Shift, Ctrl, Alt, Super themselves: not a binding on their own. */
		public static boolean isModifier(int key) {
			return key == InputConstants.KEY_LSHIFT || key == InputConstants.KEY_RSHIFT
				|| key == InputConstants.KEY_LCONTROL || key == InputConstants.KEY_RCONTROL
				|| key == InputConstants.KEY_LALT || key == InputConstants.KEY_RALT
				|| key == InputConstants.KEY_LGUI || key == InputConstants.KEY_RGUI;
		}

		public String save() {
			if (isNone()) {
				return "";
			}
			StringBuilder b = new StringBuilder();
			if ((mods & CTRL) != 0) {
				b.append("ctrl+");
			}
			if ((mods & SHIFT) != 0) {
				b.append("shift+");
			}
			if ((mods & ALT) != 0) {
				b.append("alt+");
			}
			return b.append(InputConstants.Type.KEYBOARD.getOrCreate(key).getName()).toString();
		}

		public static Combo parse(String s) {
			if (s == null || s.isBlank()) {
				return NONE;
			}
			int m = 0;
			String rest = s.strip().toLowerCase(Locale.ROOT);
			while (true) {
				if (rest.startsWith("ctrl+")) {
					m |= CTRL;
					rest = rest.substring(5);
				} else if (rest.startsWith("shift+")) {
					m |= SHIFT;
					rest = rest.substring(6);
				} else if (rest.startsWith("alt+")) {
					m |= ALT;
					rest = rest.substring(4);
				} else {
					break;
				}
			}
			try {
				InputConstants.Key k = InputConstants.getKey(rest);
				return k.getType() == InputConstants.Type.KEYBOARD ? new Combo(k.getValue(), m) : NONE;
			} catch (Exception e) {
				return NONE;
			}
		}

		/** {@code Ctrl+Shift+S}. */
		public String display() {
			if (isNone()) {
				return Component.translatable("smartshots.hotkey.none").getString();
			}
			StringBuilder b = new StringBuilder();
			if ((mods & CTRL) != 0) {
				b.append("Ctrl+");
			}
			if ((mods & SHIFT) != 0) {
				b.append("Shift+");
			}
			if ((mods & ALT) != 0) {
				b.append("Alt+");
			}
			String name = InputConstants.Type.KEYBOARD.getOrCreate(key).getDisplayName().getString();
			if (name.length() == 1) {
				name = name.toUpperCase(Locale.ROOT);
			}
			return b.append(name).toString();
		}
	}
}
