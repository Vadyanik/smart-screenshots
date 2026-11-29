package dev.vadyanik.smartshots.gui;

import dev.vadyanik.smartshots.capture.CaptureService;
import dev.vadyanik.smartshots.config.SmartShotsConfig;
import dev.vadyanik.smartshots.gui.ui.FlatButton;
import dev.vadyanik.smartshots.gui.ui.FlatSlider;
import dev.vadyanik.smartshots.gui.ui.FlatToggle;
import dev.vadyanik.smartshots.gui.ui.Theme;
import dev.vadyanik.smartshots.gui.ui.Ui;
import dev.vadyanik.smartshots.storage.ImageOps;
import dev.vadyanik.smartshots.storage.SeenPlayers;
import dev.vadyanik.smartshots.storage.ShotArchiver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** Flat settings page: a centered column of sections with switch and slider rows; scrolls when tall. */
public class SettingsScreen extends Screen {
	private static final int TOP_H = 32;
	private final Screen parent;
	private final List<Row> rows = new ArrayList<>();
	private int colX;
	private int colW;
	private double scroll;
	private int contentH;

	private record Row(AbstractWidget widget, int y) {
	}

	private record Section(Component title, int y) {
	}

	private final List<Section> sections = new ArrayList<>();

	public SettingsScreen(Screen parent) {
		super(Component.translatable("smartshots.settings.title"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		rows.clear();
		sections.clear();
		SmartShotsConfig c = SmartShotsConfig.get();
		colW = Math.min(440, width - 24);
		colX = (width - colW) / 2;

		addRenderableWidget(new FlatButton(8, 6, 20, 20, Component.translatable("gui.back"), Ui.ARROW_LEFT,
			FlatButton.Style.GHOST, false, b -> onClose()));

		int y = 0;
		y = section(y, "smartshots.settings.section.auto");
		y = add(toggle("auto_enabled", () -> c.autoEnabled, v -> c.autoEnabled = v), y);
		y = add(new FlatSlider(colX, 0, colW, Component.translatable("smartshots.settings.interval_label"),
			(c.autoIntervalMinutes - 1) / 59.0,
			v -> Component.translatable("smartshots.settings.minutes", 1 + (int) Math.round(v * 59)).getString(),
			v -> c.autoIntervalMinutes = 1 + (int) Math.round(v * 59)), y);
		y = add(toggle("auto_hide_hud", () -> c.autoHideHud, v -> c.autoHideHud = v), y);
		y = add(toggle("auto_skip_idle", () -> c.autoSkipIdle, v -> c.autoSkipIdle = v), y);

		y = section(y, "smartshots.settings.section.panorama");
		for (dev.vadyanik.smartshots.storage.Trigger t : new dev.vadyanik.smartshots.storage.Trigger[]{
			dev.vadyanik.smartshots.storage.Trigger.AUTO, dev.vadyanik.smartshots.storage.Trigger.NEW_PLAYER,
			dev.vadyanik.smartshots.storage.Trigger.FAN, dev.vadyanik.smartshots.storage.Trigger.BALANCE,
			dev.vadyanik.smartshots.storage.Trigger.ADVANCEMENT, dev.vadyanik.smartshots.storage.Trigger.MANUAL}) {
			y = add(new ChoiceRow<>(colX, colW, "panorama_mode_" + t.id, SmartShotsConfig.PanoramaMode.values(),
				() -> c.panoramaMode(t), v -> c.panoramaModes.put(t.id, v)), y);
		}
		y = add(choiceSlider("panorama_width", dev.vadyanik.smartshots.storage.Panorama.WIDTHS, c.panoramaWidth,
			w -> w + " × " + w / 2, v -> c.panoramaWidth = v), y);

		y = section(y, "smartshots.settings.section.advancements");
		y = add(toggle("advancement", () -> c.advancementEnabled, v -> c.advancementEnabled = v), y);
		y = add(new FlatSlider(colX, 0, colW, Component.translatable("smartshots.settings.adv_delay_label"),
			c.advancementDelayTicks / 60.0,
			v -> Component.translatable("smartshots.settings.seconds", String.format("%.1f", Math.round(v * 60) / 20.0)).getString(),
			v -> c.advancementDelayTicks = Mth.clamp((int) Math.round(v * 60), 0, 60)), y);
		y = add(new NotifyRow(colX, colW, "smartshots.settings.notify", true), y);

		y = section(y, "smartshots.settings.section.meet");
		y = add(toggle("meet", () -> c.meetEnabled, v -> c.meetEnabled = v), y);
		FlatSlider gather = new FlatSlider(colX, 0, colW, Component.translatable("smartshots.settings.meet_gather"),
			c.meetGatherSeconds / 5.0,
			v -> Component.translatable("smartshots.settings.seconds", fmt(Math.round(v * 10) / 2f)).getString(),
			v -> c.meetGatherSeconds = Math.round(v * 10) / 2f).choices(11);
		gather.setTooltip(Tooltip.create(Component.translatable("smartshots.settings.meet_gather.tooltip")));
		y = add(gather, y);
		y = add(choiceSlider("meet_cooldown", MEET_COOLDOWNS, c.meetCooldownSeconds,
			sec -> Component.translatable("smartshots.settings.seconds", sec).getString(), v -> c.meetCooldownSeconds = v), y);
		var place = dev.vadyanik.smartshots.storage.MeetBlacklist.current(Minecraft.getInstance());
		if (place != null) {
			y = add(blockToggle("meet_block_sub", place.subKey(), place.subName()), y);
			y = add(blockToggle("meet_block_all", place.instanceKey(), place.instanceName()), y);
		}
		y = add(new ForgetRow(colX, colW), y);

		y = section(y, "smartshots.settings.section.balance");
		y = add(toggle("balance", () -> c.balanceEnabled, v -> c.balanceEnabled = v), y);
		y = add(choiceSlider("balance_gap", BALANCE_GAPS, c.balanceMinGapMinutes,
			min -> Component.translatable("smartshots.settings.minutes", min).getString(), v -> c.balanceMinGapMinutes = v), y);
		y = add(choiceSlider("balance_limit", BALANCE_LIMITS, c.balanceMaxPerHour,
			n -> Component.translatable("smartshots.settings.per_hour", n).getString(), v -> c.balanceMaxPerHour = v), y);

		y = section(y, "smartshots.settings.section.fans");
		y = add(toggle("fan", () -> c.fanEnabled, v -> c.fanEnabled = v), y);
		y = add(choiceSlider("fan_cooldown", FAN_COOLDOWNS, c.fanCooldownMinutes,
			min -> Component.translatable("smartshots.settings.minutes", min).getString(), v -> c.fanCooldownMinutes = v), y);

		y = section(y, "smartshots.settings.section.manual");
		y = add(new NotifyRow(colX, colW, "smartshots.settings.notify_manual", false), y);

		y = section(y, "smartshots.settings.section.share");
		y = add(new ChoiceRow<>(colX, colW, "copy_on_capture", SmartShotsConfig.CopyOnCapture.values(),
			() -> c.copyOnCapture, v -> c.copyOnCapture = v), y);
		y = add(toggle("auto_upload", () -> c.autoUploadManual, v -> c.autoUploadManual = v), y);
		y = add(new ChoiceRow<>(colX, colW, "upload_service", SmartShotsConfig.UploadService.values(),
			() -> c.uploadService, v -> c.uploadService = v), y);
		y = add(choiceSlider("litterbox_hours", LITTERBOX_HOURS, c.litterboxHours,
			hrs -> Component.translatable("smartshots.settings.hours", hrs).getString(), v -> c.litterboxHours = v), y);
		y = add(new CustomUploadRow(colX, colW, this), y);


		y = section(y, "smartshots.settings.section.toast");
		y = add(new FlatSlider(colX, 0, colW, Component.translatable("smartshots.settings.toast_size_label"),
			(c.toastSizePercent - 3) / 27.0,
			v -> Component.translatable("smartshots.settings.toast_size", fmt(toastSize(v))).getString(),
			v -> c.toastSizePercent = toastSize(v)), y);
		y = add(new FlatSlider(colX, 0, colW, Component.translatable("smartshots.settings.toast_time_label"),
			(c.toastSeconds - 1) / 14.0,
			v -> Component.translatable("smartshots.settings.seconds", fmt(toastSeconds(v))).getString(),
			v -> c.toastSeconds = toastSeconds(v)), y);

		y = section(y, "smartshots.settings.section.library");
		y = add(toggle("organize", () -> c.organize, v -> c.organize = v), y);
		y = add(toggle("separate_dimensions", () -> c.separateDimensions, v -> c.separateDimensions = v), y);
		y = add(toggle("scene_analysis", () -> c.sceneAnalysis, v -> c.sceneAnalysis = v), y);
		y = add(toggle("pause_button", () -> c.pauseMenuButton, v -> c.pauseMenuButton = v), y);
		y = add(toggle("pause_panorama", () -> c.pauseButtonPanorama, v -> c.pauseButtonPanorama = v), y);
		y = add(new PauseLayoutRow(colX, colW, this), y);
		y = add(new TitleLayoutRow(colX, colW, this), y);
		y = add(toggle("middle_click_profile", () -> c.middleClickProfile, v -> c.middleClickProfile = v), y);

		y = section(y, "smartshots.settings.section.storage");
		y = add(heightSlider("manual_height", c.manualMaxHeight, v -> c.manualMaxHeight = v), y);
		y = add(heightSlider("auto_height", c.autoMaxHeight, v -> c.autoMaxHeight = v), y);
		y = add(toggle("archive_enabled", () -> c.archiveEnabled, v -> c.archiveEnabled = v), y);
		y = add(choiceSlider("archive_days", ARCHIVE_DAYS, c.archiveAfterDays,
			d -> Component.translatable("smartshots.settings.days", d).getString(), v -> c.archiveAfterDays = v), y);
		y = add(heightSlider("archive_height", c.archiveMaxHeight, v -> c.archiveMaxHeight = v), y);
		y = add(toggle("archive_auto_only", () -> c.archiveAutoOnly, v -> c.archiveAutoOnly = v), y);
		y = add(new ArchiveRow(colX, colW), y);

		y = section(y, "smartshots.settings.section.hotkeys");
		y = add(new ResetKeysRow(colX, colW, this), y);
		y = section(y, "smartshots.hotkeys.ctx.game");
		Minecraft mc = Minecraft.getInstance();
		for (net.minecraft.client.KeyMapping km : new net.minecraft.client.KeyMapping[]{
			dev.vadyanik.smartshots.SmartShots.openGalleryKey, dev.vadyanik.smartshots.SmartShots.panoramaKey,
			mc.options.keyScreenshot, dev.vadyanik.smartshots.SmartShots.toggleAutoKey,
			dev.vadyanik.smartshots.SmartShots.copyLastKey, dev.vadyanik.smartshots.SmartShots.shareLastKey}) {
			y = add(new KeyRow(colX, colW, this, new MappingBinding(km)), y);
		}
		dev.vadyanik.smartshots.config.Hotkey.Ctx ctx = null;
		for (dev.vadyanik.smartshots.config.Hotkey h : dev.vadyanik.smartshots.config.Hotkey.values()) {
			if (h.ctx != ctx) {
				ctx = h.ctx;
				y = section(y, "smartshots.hotkeys.ctx." + ctx.name().toLowerCase(Locale.ROOT));
			}
			y = add(new KeyRow(colX, colW, this, new HotkeyBinding(h)), y);
		}
		contentH = y + 12;
		scroll = Mth.clamp(scroll, 0, maxScroll());
		reposition();
	}

	private static final int[] ARCHIVE_DAYS = {7, 14, 30, 60, 90, 180, 365};
	private static final int[] BALANCE_GAPS = {1, 5, 10, 20, 30, 60, 120};
	private static final int[] BALANCE_LIMITS = {5, 10, 20, 40, 80, 200};
	private static final int[] FAN_COOLDOWNS = {1, 2, 5, 10, 20, 30, 60, 120};
	private static final int[] MEET_COOLDOWNS = {0, 10, 15, 30, 60, 120, 300};
	private static final int[] LITTERBOX_HOURS = {1, 12, 24, 72};

	/** Discrete slider over {@code choices}; starts at the choice closest to {@code current}. */
	private FlatSlider choiceSlider(String key, int[] choices, int current, IntFunction<String> label, IntConsumer set) {
		int index = 0;
		for (int i = 1; i < choices.length; i++) {
			if (Math.abs(choices[i] - current) < Math.abs(choices[index] - current)) {
				index = i;
			}
		}
		int last = choices.length - 1;
		FlatSlider slider = new FlatSlider(colX, 0, colW, Component.translatable("smartshots.settings." + key),
			index / (double) last,
			v -> label.apply(choices[(int) Math.round(v * last)]),
			v -> set.accept(choices[(int) Math.round(v * last)])).choices(choices.length);
		slider.setTooltip(Tooltip.create(Component.translatable("smartshots.settings." + key + ".tooltip")));
		return slider;
	}

	/** Resolution choice: Original / 2160p / ... / 480p (see {@link ImageOps#HEIGHTS}). */
	private FlatSlider heightSlider(String key, int current, IntConsumer set) {
		return choiceSlider(key, ImageOps.HEIGHTS, current,
			h -> h == 0 ? Component.translatable("smartshots.settings.height.original").getString() : h + "p", set);
	}

	/** Slider 0..1 -> 3..30 % of the screen area, in 0.5 % steps. */
	private static float toastSize(double v) {
		return Math.round((3 + v * 27) * 2) / 2f;
	}

	/** Slider 0..1 -> 1..15 s, in 0.5 s steps. */
	private static float toastSeconds(double v) {
		return Math.round((1 + v * 14) * 2) / 2f;
	}

	private static String fmt(float f) {
		return f == Math.floor(f) ? String.valueOf((int) f) : String.valueOf(f);
	}

	private FlatToggle toggle(String key, java.util.function.Supplier<Boolean> get, java.util.function.Consumer<Boolean> set) {
		return new FlatToggle(colX, 0, colW, Component.translatable("smartshots.settings." + key),
			Component.translatable("smartshots.settings." + key + ".tooltip"), get, set);
	}

	private FlatToggle blockToggle(String key, String entry, String name) {
		return new FlatToggle(colX, 0, colW, Component.translatable("smartshots.settings." + key, name),
			Component.translatable("smartshots.settings." + key + ".tooltip"),
			() -> dev.vadyanik.smartshots.storage.MeetBlacklist.contains(entry),
			v -> dev.vadyanik.smartshots.storage.MeetBlacklist.set(entry, v));
	}

	private int section(int y, String key) {
		y += sections.isEmpty() ? 6 : 14;
		sections.add(new Section(Component.translatable(key), y));
		return y + 14;
	}

	private int add(AbstractWidget w, int y) {
		rows.add(new Row(w, y));
		addRenderableWidget(w);
		return y + w.getHeight() + 2;
	}

	private int viewTop() {
		return TOP_H + 4;
	}

	private double maxScroll() {
		return Math.max(0, contentH - (height - viewTop()));
	}

	private void reposition() {
		int top = viewTop();
		for (Row r : rows) {
			int y = top + r.y - (int) scroll;
			r.widget.setY(y);
			r.widget.visible = y + r.widget.getHeight() > top && y < height;
		}
	}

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
		g.text(font, title, 34, 12, Theme.TEXT, false);
		g.horizontalLine(0, width, TOP_H, Theme.BORDER);
		int top = viewTop();
		g.enableScissor(0, top, width, height);
		for (Section s : sections) {
			int y = top + s.y - (int) scroll;
			g.text(font, s.title.getString().toUpperCase(GalleryScreen.gameLocale()), colX + 8, y + 3, Theme.TEXT_FAINT, false);
		}
		// Group background cards behind consecutive rows
		int i = 0;
		while (i < rows.size()) {
			int start = i;
			while (i + 1 < rows.size() && rows.get(i + 1).y == rows.get(i).y + rows.get(i).widget.getHeight() + 2) {
				i++;
			}
			int y0 = top + rows.get(start).y - (int) scroll - 2;
			Row last = rows.get(i);
			int y1 = top + last.y + last.widget.getHeight() - (int) scroll + 2;
			Ui.card(g, colX - 2, y0, colW + 4, y1 - y0);
			i++;
		}
		super.extractRenderState(g, mouseX, mouseY, a);
		g.disableScissor();
		if (maxScroll() > 0) {
			int viewH = height - top;
			int barH = Math.max(16, viewH * viewH / contentH);
			int barY = top + (int) ((viewH - barH) * (scroll / maxScroll()));
			Ui.rect(g, width - 5, barY, 2, barH, Theme.BORDER_STRONG);
		}
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		scroll = Mth.clamp(scroll - scrollY * 20, 0, maxScroll());
		reposition();
		return true;
	}

	@Override
	public void onClose() {
		SmartShotsConfig.save();
		minecraft.gui.setScreen(parent);
	}

	// ------------------------------------------------------------------ hotkeys

	/** The key row waiting for a key press, or null. */
	private KeyRow listening;

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		if (listening != null) {
			int key = event.key();
			if (dev.vadyanik.smartshots.config.Hotkey.Combo.isModifier(key)) {
				return true; // wait for the real key
			}
			if (key == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
				listening = null;
			} else if (key == com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE) {
				listening.binding.clear();
				listening = null;
			} else {
				listening.binding.set(dev.vadyanik.smartshots.config.Hotkey.Combo.of(event));
				listening = null;
			}
			SmartShotsConfig.save();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT) {
			for (Row r : rows) {
				if (r.widget instanceof KeyRow k && k.visible && k.isMouseOver(event.x(), event.y())) {
					k.binding.reset();
					listening = null;
					SmartShotsConfig.save();
					net.minecraft.client.gui.components.Button.playButtonClickSound(minecraft.getSoundManager());
					return true;
				}
			}
		}
		if (listening != null && !(listening.isMouseOver(event.x(), event.y()))) {
			listening = null;
		}
		return super.mouseClicked(event, doubleClick);
	}

	/** Something a key row edits: a mod hotkey or an in-game key mapping. */
	private interface Binding {
		Component label();

		String display();

		boolean isDefault();

		void reset();

		void clear();

		void set(dev.vadyanik.smartshots.config.Hotkey.Combo combo);

		/** Names of the other bindings on the same key, or empty. */
		List<String> clashes();
	}

	private record HotkeyBinding(dev.vadyanik.smartshots.config.Hotkey h) implements Binding {
		public Component label() {
			return h.label();
		}

		public String display() {
			return h.combo().display();
		}

		public boolean isDefault() {
			return h.combo().equals(h.def);
		}

		public void reset() {
			h.set(h.def);
		}

		public void clear() {
			h.set(dev.vadyanik.smartshots.config.Hotkey.Combo.NONE);
		}

		public void set(dev.vadyanik.smartshots.config.Hotkey.Combo combo) {
			h.set(combo);
		}

		public List<String> clashes() {
			return h.clashes().stream().map(o -> o.label().getString()).toList();
		}
	}

	/** In-game keys are vanilla key mappings: one key, no modifiers; also shown in Controls. */
	private record MappingBinding(net.minecraft.client.KeyMapping km) implements Binding {
		public Component label() {
			if (km == Minecraft.getInstance().options.keyScreenshot) {
				return Component.translatable("smartshots.hotkeys.vanilla_screenshot");
			}
			return Component.translatable(km.getName());
		}

		public String display() {
			return km.isUnbound() ? Component.translatable("smartshots.hotkey.none").getString() : km.getTranslatedKeyMessage().getString();
		}

		public boolean isDefault() {
			return km.isDefault();
		}

		private void apply(com.mojang.blaze3d.platform.InputConstants.Key key) {
			Minecraft mc = Minecraft.getInstance();
			km.setKey(key);
			net.minecraft.client.KeyMapping.resetMapping();
			mc.options.save();
		}

		public void reset() {
			apply(km.getDefaultKey());
		}

		public void clear() {
			apply(com.mojang.blaze3d.platform.InputConstants.UNKNOWN);
		}

		public void set(dev.vadyanik.smartshots.config.Hotkey.Combo combo) {
			apply(com.mojang.blaze3d.platform.InputConstants.Type.KEYBOARD.getOrCreate(combo.key()));
		}

		public List<String> clashes() {
			List<String> out = new ArrayList<>();
			if (km.isUnbound()) {
				return out;
			}
			for (net.minecraft.client.KeyMapping o : Minecraft.getInstance().options.keyMappings) {
				if (o != km && o.same(km)) {
					out.add(Component.translatable(o.getName()).getString());
				}
			}
			return out;
		}
	}

	/** Label on the left, the key in a chip on the right. Click: press a new key. */
	private static final class KeyRow extends net.minecraft.client.gui.components.Button {
		private static final int CHIP_W = 110;
		private final SettingsScreen screen;
		final Binding binding;

		KeyRow(int x, int w, SettingsScreen screen, Binding binding) {
			super(x, 0, w, 20, binding.label(), b -> {
			}, DEFAULT_NARRATION);
			this.screen = screen;
			this.binding = binding;
		}

		@Override
		public void onPress(net.minecraft.client.input.InputWithModifiers input) {
			screen.listening = screen.listening == this ? null : this;
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			boolean hover = isHovered();
			if (hover) {
				Ui.rect(g, x, y, getWidth(), getHeight(), Theme.HOVER);
			}
			int chipX = x + getWidth() - 8 - CHIP_W;
			g.text(font, Ui.ellipsize(font, binding.label().getString(), chipX - x - 16), x + 8, y + 6, Theme.TEXT, false);
			boolean wait = screen.listening == this;
			List<String> clashes = binding.clashes();
			String text = wait ? Component.translatable("smartshots.hotkey.press").getString() : binding.display();
			int color = wait ? Theme.ACCENT : !clashes.isEmpty() ? Theme.DANGER : binding.isDefault() ? Theme.TEXT_DIM : Theme.TEXT;
			Ui.rect(g, chipX, y + 3, CHIP_W, 14, wait ? Theme.alpha(Theme.ACCENT, 0.18f) : Theme.SURFACE_2);
			if (wait || !clashes.isEmpty()) {
				Ui.border(g, chipX, y + 3, CHIP_W, 14, wait ? Theme.ACCENT : Theme.DANGER);
			}
			text = Ui.ellipsize(font, text, CHIP_W - 8);
			g.text(font, text, chipX + (CHIP_W - font.width(text)) / 2, y + 6, color, false);
			if (!binding.isDefault() && !wait) {
				g.text(font, "*", chipX - 8, y + 6, Theme.TEXT_FAINT, false);
			}
			if (hover && !clashes.isEmpty()) {
				g.setTooltipForNextFrame(font, Component.translatable("smartshots.hotkey.clash", String.join(", ", clashes)), mouseX, mouseY);
			}
		}
	}

	/** Hint text plus a "reset all" pill. */
	private static final class ResetKeysRow extends net.minecraft.client.gui.components.Button {
		ResetKeysRow(int x, int w, SettingsScreen screen) {
			super(x, 0, w, 30, Component.translatable("smartshots.hotkeys.reset_all"), b -> {
				SmartShotsConfig.get().hotkeys.clear();
				Minecraft mc = Minecraft.getInstance();
				for (net.minecraft.client.KeyMapping km : new net.minecraft.client.KeyMapping[]{
					dev.vadyanik.smartshots.SmartShots.openGalleryKey, dev.vadyanik.smartshots.SmartShots.panoramaKey,
					dev.vadyanik.smartshots.SmartShots.toggleAutoKey, dev.vadyanik.smartshots.SmartShots.copyLastKey,
					dev.vadyanik.smartshots.SmartShots.shareLastKey}) {
					km.setKey(km.getDefaultKey());
				}
				net.minecraft.client.KeyMapping.resetMapping();
				mc.options.save();
				SmartShotsConfig.save();
				screen.listening = null;
			}, DEFAULT_NARRATION);
			setHeight(Ui.rowHeight(Minecraft.getInstance().font, hint(), w - 140));
		}

		private static String hint() {
			return Component.translatable("smartshots.hotkeys.hint").getString();
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			Ui.rowText(g, font, getMessage().getString(), hint(), Theme.TEXT_FAINT, x + 8, y, getWidth() - 140);
			String label = getMessage().getString();
			int pw = font.width(label) + 16;
			int px = x + getWidth() - 8 - pw;
			int py = y + (getHeight() - 16) / 2;
			Ui.rect(g, px, py, pw, 16, isHovered() ? Theme.SURFACE_3 : Theme.SURFACE_2);
			g.text(font, label, px + 8, py + 4, Theme.TEXT, false);
		}
	}

	/** "Archive now" row: status line on the left, a button-like pill on the right; the whole row is clickable. */
	private static final class ArchiveRow extends net.minecraft.client.gui.components.Button {
		ArchiveRow(int x, int w) {
			super(x, 0, w, 30, Component.translatable("smartshots.settings.archive_now"), b -> start(), DEFAULT_NARRATION);
			setTooltip(Tooltip.create(Component.translatable("smartshots.settings.archive_now.tooltip")));
		}

		private static void start() {
			CompletableFuture<ShotArchiver.Result> pending = ShotArchiver.lastManual();
			if (pending != null && !pending.isDone()) {
				return;
			}
			Minecraft mc = Minecraft.getInstance();
			SmartShotsConfig.save(); // run with what is on screen now
			ShotArchiver.runNow().thenAccept(r -> mc.execute(() -> SystemToast.addOrUpdate(mc.gui.toastManager(),
				CaptureService.TOAST_ID, Component.translatable("smartshots.archive.toast.title"), status(r))));
		}

		private static Component status(ShotArchiver.Result r) {
			return r.shots() == 0
				? Component.translatable("smartshots.archive.nothing")
				: Component.translatable("smartshots.archive.done", r.shots(), String.format(Locale.ROOT, "%.1f", Math.max(0, r.freedBytes()) / 1_048_576.0));
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			int w = getWidth();
			if (isHoveredOrFocused()) {
				Ui.rect(g, x, y, w, getHeight(), Theme.HOVER);
			}
			CompletableFuture<ShotArchiver.Result> f = ShotArchiver.lastManual();
			boolean busy = f != null && !f.isDone();
			Component line;
			int lineColor = Theme.TEXT_FAINT;
			if (busy) {
				line = Component.translatable("smartshots.archive.running");
			} else if (f != null && !f.isCompletedExceptionally()) {
				line = status(f.join());
				lineColor = Theme.ACCENT;
			} else {
				line = Component.translatable("smartshots.settings.archive_now.hint");
			}
			String pill = Component.translatable(busy ? "smartshots.archive.button_busy" : "smartshots.archive.button").getString();
			int pw = font.width(pill) + 16;
			int px = x + w - 8 - pw;
			int textW = px - x - 16;
			g.text(font, Ui.ellipsize(font, getMessage().getString(), textW), x + 8, y + 6, Theme.TEXT, false);
			g.text(font, Ui.ellipsize(font, line.getString(), textW), x + 8, y + 17, lineColor, false);
			Ui.rect(g, px, y + 7, pw, 16, busy ? Theme.SURFACE_3 : isHoveredOrFocused() ? 0xFF85B7FF : Theme.ACCENT);
			g.text(font, pill, px + 8, y + 11, busy ? Theme.TEXT_DIM : 0xFF0D1220, false);
		}
	}

	/**
	 * "Forget met players": the first click arms it (the pill turns red and asks again), the second
	 * one within a few seconds clears the list.
	 */
	private static final class ForgetRow extends net.minecraft.client.gui.components.Button {
		private static final long CONFIRM_MS = 4000;
		private long armedAt = -1;
		private boolean done;

		ForgetRow(int x, int w) {
			super(x, 0, w, 30, Component.translatable("smartshots.settings.meet_forget"), b -> ((ForgetRow) b).click(), DEFAULT_NARRATION);
			setTooltip(Tooltip.create(Component.translatable("smartshots.settings.meet_forget.tooltip",
				SeenPlayers.file().toString())));
			SeenPlayers.refresh(); // for the count
		}

		private boolean armed() {
			return armedAt >= 0 && net.minecraft.util.Util.getMillis() - armedAt < CONFIRM_MS;
		}

		private void click() {
			if (armed()) {
				armedAt = -1;
				SeenPlayers.forgetAll();
				done = true;
			} else {
				armedAt = net.minecraft.util.Util.getMillis();
				done = false;
			}
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			int w = getWidth();
			if (isHoveredOrFocused()) {
				Ui.rect(g, x, y, w, getHeight(), Theme.HOVER);
			}
			boolean armed = armed();
			Component line = done
				? Component.translatable("smartshots.settings.meet_forget.done")
				: Component.translatable("smartshots.settings.meet_forget.count", SeenPlayers.count());
			String pill = Component.translatable(armed ? "smartshots.settings.meet_forget.confirm" : "smartshots.settings.meet_forget.button").getString();
			int pw = font.width(pill) + 16;
			int px = x + w - 8 - pw;
			int textW = px - x - 16;
			g.text(font, Ui.ellipsize(font, getMessage().getString(), textW), x + 8, y + 6, Theme.TEXT, false);
			g.text(font, Ui.ellipsize(font, line.getString(), textW), x + 8, y + 17, done ? Theme.ACCENT : Theme.TEXT_FAINT, false);
			Ui.rect(g, px, y + 7, pw, 16, armed ? 0xFFE05252 : Theme.SURFACE_3);
			g.text(font, pill, px + 8, y + 11, armed ? 0xFFFFFFFF : Theme.TEXT, false);
		}
	}

	/** Segmented choice for notifications. */
	private static final class NotifyRow extends net.minecraft.client.gui.components.Button {
		private final String key;
		private final boolean auto;

		NotifyRow(int x, int w, String key, boolean auto) {
			super(x, 0, w, 30, Component.translatable(key), b -> {
			}, DEFAULT_NARRATION);
			this.key = key;
			this.auto = auto;
			setHeight(Ui.rowHeight(Minecraft.getInstance().font, description(), textW()));
		}

		private String description() {
			return Component.translatable(key + ".tooltip").getString();
		}

		private int textW() {
			return getWidth() - 3 * 46 - 30;
		}

		private SmartShotsConfig.Notify get() {
			return auto ? SmartShotsConfig.get().autoNotify : SmartShotsConfig.get().manualNotify;
		}

		private void set(SmartShotsConfig.Notify n) {
			if (auto) {
				SmartShotsConfig.get().autoNotify = n;
			} else {
				SmartShotsConfig.get().manualNotify = n;
			}
		}

		private int segX(int i, int segW) {
			return getX() + getWidth() - 8 - 3 * segW + i * segW;
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = net.minecraft.client.Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			Ui.rowText(g, font, getMessage().getString(), description(), Theme.TEXT_FAINT, x + 8, y, textW());
			int segW = 46;
			int sy = y + (getHeight() - 14) / 2;
			Ui.rect(g, segX(0, segW) - 2, sy - 2, 3 * segW + 4, 18, Theme.SURFACE_2);
			SmartShotsConfig.Notify[] all = SmartShotsConfig.Notify.values();
			for (int i = 0; i < all.length; i++) {
				int sx = segX(i, segW);
				boolean active = get() == all[i];
				boolean hover = mouseX >= sx && mouseX < sx + segW && mouseY >= sy && mouseY < sy + 14;
				if (active) {
					Ui.rect(g, sx, sy, segW, 14, Theme.SURFACE_3);
				} else if (hover) {
					Ui.rect(g, sx, sy, segW, 14, Theme.HOVER);
				}
				String label = Component.translatable("smartshots.notify." + all[i].name().toLowerCase()).getString();
				g.text(font, label, sx + (segW - font.width(label)) / 2, sy + 3, active ? Theme.TEXT : Theme.TEXT_DIM, false);
			}
		}

		@Override
		public void onClick(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
			int segW = 46;
			SmartShotsConfig.Notify[] all = SmartShotsConfig.Notify.values();
			for (int i = 0; i < all.length; i++) {
				int sx = segX(i, segW);
				if (event.x() >= sx && event.x() < sx + segW) {
					set(all[i]);
				}
			}
		}
	}

	/** Segmented choice over an enum; labels are {@code smartshots.settings.<key>.<value>}. */
	private static final class ChoiceRow<E extends Enum<E>> extends net.minecraft.client.gui.components.Button {
		private final String key;
		private final E[] values;
		private final java.util.function.Supplier<E> get;
		private final java.util.function.Consumer<E> set;

		ChoiceRow(int x, int w, String key, E[] values, java.util.function.Supplier<E> get, java.util.function.Consumer<E> set) {
			super(x, 0, w, 30, Component.translatable("smartshots.settings." + key), b -> {
			}, DEFAULT_NARRATION);
			this.key = key;
			this.values = values;
			this.get = get;
			this.set = set;
			setTooltip(Tooltip.create(Component.translatable("smartshots.settings." + key + ".tooltip")));
			setHeight(Ui.rowHeight(Minecraft.getInstance().font, hint(), textW()));
		}

		private String hint() {
			return Component.translatable("smartshots.settings." + key + ".hint").getString();
		}

		private int textW() {
			return getWidth() - 8 - values.length * segW() - 14;
		}

		private String label(E v) {
			return Component.translatable("smartshots.settings." + key + "." + v.name().toLowerCase(Locale.ROOT)).getString();
		}

		private int segW() {
			var font = Minecraft.getInstance().font;
			int w = 30;
			for (E v : values) {
				w = Math.max(w, font.width(label(v)) + 10);
			}
			return w;
		}

		private int segX(int i, int segW) {
			return getX() + getWidth() - 8 - values.length * segW + i * segW;
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			int segW = segW();
			Ui.rowText(g, font, getMessage().getString(), hint(), Theme.TEXT_FAINT, x + 8, y, textW());
			int sy = y + (getHeight() - 14) / 2;
			Ui.rect(g, segX(0, segW) - 2, sy - 2, values.length * segW + 4, 18, Theme.SURFACE_2);
			for (int i = 0; i < values.length; i++) {
				int sx = segX(i, segW);
				boolean active = get.get() == values[i];
				boolean hover = mouseX >= sx && mouseX < sx + segW && mouseY >= sy && mouseY < sy + 14;
				if (active) {
					Ui.rect(g, sx, sy, segW, 14, Theme.SURFACE_3);
				} else if (hover) {
					Ui.rect(g, sx, sy, segW, 14, Theme.HOVER);
				}
				String label = label(values[i]);
				g.text(font, label, sx + (segW - font.width(label)) / 2, sy + 3, active ? Theme.TEXT : Theme.TEXT_DIM, false);
			}
		}

		@Override
		public void onClick(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
			int segW = segW();
			for (int i = 0; i < values.length; i++) {
				int sx = segX(i, segW);
				if (event.x() >= sx && event.x() < sx + segW) {
					set.accept(values[i]);
				}
			}
		}
	}

	/** Opens the custom uploader dialog; the second line shows where it uploads to. */
	private static final class CustomUploadRow extends net.minecraft.client.gui.components.Button {
		CustomUploadRow(int x, int w, Screen parent) {
			super(x, 0, w, 30, Component.translatable("smartshots.settings.custom_upload"),
				b -> Minecraft.getInstance().gui.setScreen(new CustomUploadScreen(parent)), DEFAULT_NARRATION);
			setTooltip(Tooltip.create(Component.translatable("smartshots.settings.custom_upload.tooltip")));
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			int w = getWidth();
			if (isHoveredOrFocused()) {
				Ui.rect(g, x, y, w, getHeight(), Theme.HOVER);
			}
			String url = SmartShotsConfig.get().customUploadUrl;
			String pill = Component.translatable("smartshots.settings.custom_upload.button").getString();
			int pw = font.width(pill) + 16;
			int px = x + w - 8 - pw;
			int textW = px - x - 16;
			g.text(font, Ui.ellipsize(font, getMessage().getString(), textW), x + 8, y + 6, Theme.TEXT, false);
			String line = url.isBlank() ? Component.translatable("smartshots.settings.custom_upload.none").getString() : url;
			g.text(font, Ui.ellipsize(font, line, textW), x + 8, y + 17, Theme.TEXT_FAINT, false);
			Ui.rect(g, px, y + 7, pw, 16, Theme.SURFACE_3);
			g.text(font, pill, px + 8, y + 11, Theme.TEXT, false);
		}
	}

	private static final class PauseLayoutRow extends net.minecraft.client.gui.components.Button {
		PauseLayoutRow(int x, int w, Screen parent) {
			super(x, 0, w, 30, Component.translatable("smartshots.settings.pause_layout"),
				b -> Minecraft.getInstance().gui.setScreen(new PauseLayoutScreen(parent)), DEFAULT_NARRATION);
			setTooltip(Tooltip.create(Component.translatable("smartshots.settings.pause_layout.tooltip")));
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			int w = getWidth();
			if (isHoveredOrFocused()) {
				Ui.rect(g, x, y, w, getHeight(), Theme.HOVER);
			}
			String pill = Component.translatable("smartshots.settings.pause_layout.open").getString();
			int pw = font.width(pill) + 16;
			int px = x + w - 8 - pw;
			int textW = px - x - 16;
			g.text(font, Ui.ellipsize(font, getMessage().getString(), textW), x + 8, y + 6, Theme.TEXT, false);
			String line = Component.translatable("smartshots.pause_editor.style."
				+ (SmartShotsConfig.get().pauseButtonStyle == SmartShotsConfig.PauseStyle.PREVIEW ? "preview" : "icon")).getString();
			g.text(font, Ui.ellipsize(font, line, textW), x + 8, y + 17, Theme.TEXT_FAINT, false);
			Ui.rect(g, px, y + 7, pw, 16, Theme.SURFACE_3);
			g.text(font, pill, px + 8, y + 11, Theme.TEXT, false);
		}
	}

	private static final class TitleLayoutRow extends net.minecraft.client.gui.components.Button {
		TitleLayoutRow(int x, int w, Screen parent) {
			super(x, 0, w, 30, Component.translatable("smartshots.settings.title_layout"),
				b -> Minecraft.getInstance().gui.setScreen(new PauseLayoutScreen(parent, true)), DEFAULT_NARRATION);
			setTooltip(Tooltip.create(Component.translatable("smartshots.settings.title_layout.tooltip")));
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			var font = Minecraft.getInstance().font;
			int x = getX();
			int y = getY();
			int w = getWidth();
			if (isHoveredOrFocused()) {
				Ui.rect(g, x, y, w, getHeight(), Theme.HOVER);
			}
			String pill = Component.translatable("smartshots.settings.pause_layout.open").getString();
			int pw = font.width(pill) + 16;
			int px = x + w - 8 - pw;
			int textW = px - x - 16;
			g.text(font, Ui.ellipsize(font, getMessage().getString(), textW), x + 8, y + 6, Theme.TEXT, false);
			String line = Component.translatable("smartshots.title_editor.mode."
				+ (SmartShotsConfig.get().titleButtonFree ? "free" : "row")).getString();
			g.text(font, Ui.ellipsize(font, line, textW), x + 8, y + 17, Theme.TEXT_FAINT, false);
			Ui.rect(g, px, y + 7, pw, 16, Theme.SURFACE_3);
			g.text(font, pill, px + 8, y + 11, Theme.TEXT, false);
		}
	}
}
