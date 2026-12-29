package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.module.HudModule;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleApi;
import fr.cerostudio.api.module.ModuleCategory;
import fr.cerostudio.api.module.setting.Setting;
import fr.cerostudio.core.game.ScreenHost;
import fr.cerostudio.core.social.Social;
import fr.cerostudio.core.social.Worlds;
import org.w3c.dom.Element;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static fr.cerostudio.core.ui.Ui.CONTROL_HEIGHT;
import static fr.cerostudio.core.ui.Ui.tr;

/** Modules, their settings, the profiles and the themes. menu.xml places the parts drawn here. */
public final class MenuScreen extends UiScreen implements Layout.Parts {

    /** Parts that a layout file can use. */
    static final Set<String> PARTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "brand", "spacer", "text", "tab", "button", "icon-button", "search", "profiles", "content", "settings")));

    private static final int CARD_WIDTH = 150;
    private static final int CARD_HEIGHT = 124;
    private static final int GAP = 12;
    private static final int ENTRY_HEIGHT = 34;
    private static final int BRAND_SIZE = 28;

    private enum Page {
        ALL, HUD, GAME, FRIENDS, SKINS, PROFILES, THEMES
    }

    private Ui ui;
    private Page page = Page.ALL;
    private Module module;            // whose settings are shown
    private boolean settingsOpen;     // in the content, when the layout has no room for the settings
    private boolean settingsBeside;
    private final SettingsPanel settings = new SettingsPanel();
    private final FriendsPanel friends = new FriendsPanel();
    private final SkinsPanel skins = new SkinsPanel();
    private String search = "";
    private String profileName;       // null when no profile is being created
    private String deleting;          // profile waiting for a second click

    /** Where the player was when the menu was closed. */
    private static Page lastPage = Page.ALL;
    private static Module lastModule;
    private static boolean lastSettingsOpen;

    public MenuScreen() {
        open(lastPage);
        module = lastModule;
        settingsOpen = lastSettingsOpen;
    }

    /** The next menu opens on its first page. */
    static void forget() {
        lastPage = Page.ALL;
        lastModule = null;
        lastSettingsOpen = false;
    }

    /** Opens the settings of a module directly. */
    MenuScreen(Module module) {
        this.module = module;
        settingsOpen = true;
    }

    @Override
    public void onEscape() {
        if (profileName != null) profileName = null;
        else if (settings.back()) return;
        else if (settingsOpen && !settingsBeside) settingsOpen = false;
        else if (page == Page.FRIENDS && friends.back()) return;
        else super.onEscape();
    }

    @Override
    public void onClose() {
        friends.close();
    }

    private void open(Page target) {
        if (target != Page.FRIENDS) friends.close();
        if (target == Page.SKINS && page != target) skins.open();
        page = target;
        settingsOpen = false;
        deleting = null;
    }

    private void openSettings(Module target) {
        module = target;
        settingsOpen = true;
        settings.back();
    }

    @Override
    public void render(Ui ui) {
        this.ui = ui;
        if (module == null) module = CeroApi.modules().all().iterator().next();
        ui.themes().refresh();
        Theme theme = ui.theme();
        ui.canvas().fill(0, 0, ui.width(), ui.height(), 0, CeroApi.game().inWorld() || ui.hasScene() ? theme.veil : theme.background);
        Layout layout = ui.themes().layout();
        String shown = page.name().toLowerCase(Locale.ROOT);
        settingsBeside = layout.shows("settings", shown, ui.width());
        layout.render(this, shown, ui.width(), ui.height());
        lastPage = page;
        lastModule = module;
        lastSettingsOpen = settingsOpen;
    }

    // --- Parts of the layout ---

    private static Page page(Element part) {
        try {
            return Page.valueOf(part.getAttribute("page").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Page.ALL;
        }
    }

    private static String label(Element part) {
        String text = part.getAttribute("text");
        if (part.getTagName().equals("tab") && text.isEmpty()) text = "menu.page." + part.getAttribute("page");
        int unread = part.getAttribute("page").equals("friends") ? Social.unread() + Worlds.invitations() : 0;
        return unread > 0 ? tr(text) + " (" + unread + ")" : tr(text);
    }

    @Override
    public int width(Element part) {
        switch (part.getTagName()) {
            case "brand":
                return (int) (BRAND_SIZE + 10 + ui.canvas().textWidth("CeroClient", 16, true)) + 1;
            case "text":
                return ui.textWidth(label(part)) + 1;
            case "tab":
                return ui.textWidth(label(part)) + 24;
            case "button":
                return ui.buttonWidth(label(part));
            case "icon-button":
                return CONTROL_HEIGHT;
            case "spacer":
                return 0;
            default:
                return 160;
        }
    }

    @Override
    public int height(Element part) {
        switch (part.getTagName()) {
            case "button":
                return CONTROL_HEIGHT + 4;
            case "spacer":
                return 0;
            case "profiles":
            case "content":
            case "settings":
                return 160;
            default:
                return CONTROL_HEIGHT;
        }
    }

    @Override
    public void decorate(Element container, int x, int y, int width, int height) {
        Theme theme = ui.theme();
        if (container.getTagName().equals("panel")) {
            ui.canvas().fill(x, y, width, height, theme.radius, theme.panel);
            ui.canvas().outline(x, y, width, height, theme.radius, 1, theme.line);
        }
        switch (container.getAttribute("line")) {
            case "top":
                ui.canvas().fill(x, y, width, 1, 0, theme.line);
                break;
            case "bottom":
                ui.canvas().fill(x, y + height - 1, width, 1, 0, theme.line);
                break;
            case "left":
                ui.canvas().fill(x, y, 1, height, 0, theme.line);
                break;
            case "right":
                ui.canvas().fill(x + width - 1, y, 1, height, 0, theme.line);
                break;
            default:
        }
    }

    @Override
    public void draw(Element part, int x, int y, int width, int height) {
        Theme theme = ui.theme();
        switch (part.getTagName()) {
            case "brand":
                ui.canvas().logo(x, y + (height - BRAND_SIZE) / 2f, BRAND_SIZE);
                ui.label("CeroClient", x + BRAND_SIZE + 10, y, width, height, 16, true, theme.text);
                break;
            case "text":
                ui.label(label(part), x, y, width, height, theme.muted);
                break;
            case "tab":
                if (ui.entry("page:" + part.getAttribute("page"), label(part), page == page(part), x, y, width, height)) open(page(part));
                break;
            case "button":
                Ui.Style style = part.getAttribute("style").equals("primary") ? Ui.Style.PRIMARY : Ui.Style.OUTLINED;
                if (ui.button(id(part), label(part), x, y, width, height, style)) act(part);
                break;
            case "icon-button":
                boolean selected = !part.getAttribute("page").isEmpty() && page == page(part);
                if (ui.iconButton(id(part), part.getAttribute("icon"), x, y, Math.min(width, height), selected, theme.muted)) act(part);
                break;
            case "search":
                searchField(x, y, width);
                break;
            case "profiles":
                profiles(x, y, width, height);
                break;
            case "settings":
                settings.render(ui, module, null, x, y, width, height);
                break;
            case "content":
                content(x, y, width, height);
                break;
            default:
        }
    }

    private static String id(Element part) {
        String action = part.getAttribute("action");
        return action.isEmpty() ? "page:" + part.getAttribute("page") : action;
    }

    private void act(Element part) {
        switch (part.getAttribute("action")) {
            case "edit-hud":
                ScreenHost.open(new HudEditorScreen());
                break;
            case "close":
                ScreenHost.close();
                break;
            default:
                open(page(part));
        }
    }

    private void searchField(int x, int y, int width) {
        String before = search;
        search = ui.field("search", search, tr("menu.search"), x, y, width, 32);
        if (!search.equals(before) && (page == Page.FRIENDS || page == Page.SKINS || page == Page.PROFILES || page == Page.THEMES || settingsOpen)) open(Page.ALL);
    }

    private void content(int x, int y, int width, int height) {
        if (settingsOpen && !settingsBeside) settings.render(ui, module, () -> settingsOpen = false, x, y, width, height);
        else if (page == Page.FRIENDS) friends.render(ui, x, y, width, height);
        else if (page == Page.SKINS) skins.render(ui, x, y, width, height);
        else if (page == Page.PROFILES) profiles(x, y, width, height);
        else if (page == Page.THEMES) themes(x, y, width, height);
        else modules(x, y, width, height);
    }

    // --- Modules ---

    static String name(Module module) {
        return CeroApi.lang().get("module." + module.id(), module.id());
    }

    private void modules(int x, int y, int width, int height) {
        List<Module> modules = new ArrayList<>();
        for (Module candidate : CeroApi.modules().all()) {
            if (page == Page.HUD && candidate.category() != ModuleCategory.HUD) continue;
            if (page == Page.GAME && candidate.category() != ModuleCategory.GAME) continue;
            if (matches(name(candidate), search)) modules.add(candidate);
        }
        if (modules.isEmpty()) ui.label(tr("menu.no-result"), x, y, width, CONTROL_HEIGHT, ui.theme().muted);
        int columns = Math.max(1, (width + GAP) / (CARD_WIDTH + GAP));
        int cardWidth = (width - GAP * (columns - 1)) / columns;
        int rows = (modules.size() + columns - 1) / columns;
        int up = ui.scrollArea("modules " + page, x, y, width, height, rows * (CARD_HEIGHT + GAP) - GAP);
        for (int i = 0; i < modules.size(); i++) {
            card(modules.get(i), x + i % columns * (cardWidth + GAP), y + i / columns * (CARD_HEIGHT + GAP) - up, cardWidth);
        }
        ui.unclip();
    }

    private void card(Module item, int x, int y, int width) {
        Theme theme = ui.theme();
        String id = "module:" + item.id();
        ui.zone(id, x, y, width, CARD_HEIGHT);
        float hover = ui.animate("hover " + id, ui.hover(x, y, width, CARD_HEIGHT));
        float on = ui.animate("on " + id, item.isActive());
        ui.canvas().fill(x, y, width, CARD_HEIGHT, theme.cardRadius, Theme.mix(theme.card, theme.raised, hover));
        boolean selected = settingsBeside && item == module;
        ui.canvas().outline(x, y, width, CARD_HEIGHT, theme.cardRadius, 1, selected ? theme.text : theme.line);

        int color = Theme.mix(theme.muted, theme.text, on);
        ui.canvas().icon(item.id(), item.isActive(), x + 14, y + 14, 36, color);
        if (ui.iconButton("settings:" + item.id(), "settings", x + width - 38, y + 8, 30, false, theme.muted)) openSettings(item);
        ui.drawSwitch(id, item.isEnabled(), x + width - 14, y + CARD_HEIGHT - 34);
        int textWidth = width - 72;
        if (item.isBlocked()) ui.label(tr("menu.blocked"), x + 14, y + CARD_HEIGHT - 54, width - 28, 16, 11, false, theme.danger);
        String name = name(item);
        int split = split(name, textWidth);
        if (split < 0 || item.isBlocked()) {
            ui.label(name, x + 14, y + CARD_HEIGHT - 34, textWidth, 20, color);
        } else {
            ui.label(name.substring(0, split), x + 14, y + CARD_HEIGHT - 46, textWidth, 16, color);
            ui.label(name.substring(split + 1), x + 14, y + CARD_HEIGHT - 30, textWidth, 16, color);
        }
        if (ui.click(x, y, width, CARD_HEIGHT)) {
            item.setEnabled(!item.isEnabled());
            module = item;
        }
    }

    /** Last space where a name too long for one line can be cut, or -1. */
    private int split(String name, int width) {
        if (ui.textWidth(name) <= width) return -1;
        for (int i = name.lastIndexOf(' '); i > 0; i = name.lastIndexOf(' ', i - 1)) {
            if (ui.textWidth(name.substring(0, i)) <= width) return i;
        }
        return -1;
    }

    /** Ignores the case and the accents. */
    static boolean matches(String name, String search) {
        return simplify(name).contains(simplify(search.trim()));
    }

    private static String simplify(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    // --- Profiles ---

    private void profiles(int x, int y, int width, int height) {
        ModuleApi modules = CeroApi.modules();
        Theme theme = ui.theme();
        List<String> profiles = modules.profiles();
        int step = ENTRY_HEIGHT + 4;
        int up = ui.scrollArea("profiles", x, y, width, height, (profiles.size() + 1) * step);
        int rowY = y - up;
        for (String name : profiles) {
            boolean used = name.equals(modules.profile());
            boolean hovered = ui.hover(x, rowY, width, ENTRY_HEIGHT);
            boolean sure = name.equals(deleting);
            if (!used && (hovered || sure)) {
                int buttonX = x + width - ENTRY_HEIGHT;
                if (ui.iconButton("delete:" + name, sure ? "check" : "trash", buttonX, rowY, ENTRY_HEIGHT, sure, sure ? theme.danger : theme.muted)) {
                    if (sure) modules.deleteProfile(name);
                    deleting = sure ? null : name;
                }
                if (!hovered) deleting = null;
            }
            String label = sure ? tr("menu.delete-confirm") : name.equals(ModuleApi.DEFAULT_PROFILE) ? tr("menu.default-profile") : name;
            if (ui.entry("profile:" + name, label, used, x, rowY, used ? width : width - ENTRY_HEIGHT, ENTRY_HEIGHT)) {
                modules.useProfile(name);
                deleting = null;
            }
            rowY += step;
        }
        if (profileName == null) {
            if (ui.entry("new-profile", tr("menu.new-profile"), false, x, rowY, width, ENTRY_HEIGHT)) {
                profileName = "";
                ui.focus("profile-name");
            }
        } else {
            boolean valid = !profileName.isEmpty() && !profiles.contains(profileName);
            boolean create = ui.submitted("profile-name");
            profileName = ui.field("profile-name", profileName, tr("menu.profile-name"), x, rowY, width - ENTRY_HEIGHT - 4, 32)
                    .replaceAll("[^A-Za-z0-9_-]", "");
            create |= ui.iconButton("create-profile", valid ? "check" : "close", x + width - ENTRY_HEIGHT, rowY, ENTRY_HEIGHT, valid, theme.muted);
            if (create && valid) {
                modules.copyProfile(profileName); // starts from the current settings
                modules.useProfile(profileName);
            }
            if (create) profileName = null;
        }
        ui.unclip();
    }

    // --- Themes ---

    private void themes(int x, int y, int width, int height) {
        Themes themes = ui.themes();
        Theme shown = ui.theme();
        int footer = CONTROL_HEIGHT + 4 + 2 * 20;
        int columns = Math.max(1, (width + GAP) / (CARD_WIDTH + 40 + GAP));
        int cardWidth = (width - GAP * (columns - 1)) / columns;
        int cardHeight = 92;
        List<Map.Entry<String, Theme>> all = new ArrayList<>(themes.all().entrySet());
        int rows = (all.size() + columns - 1) / columns;
        int up = ui.scrollArea("themes", x, y, width, height - footer - GAP, rows * (cardHeight + GAP) - GAP);
        String chosen = null;
        for (int i = 0; i < all.size(); i++) {
            Theme theme = all.get(i).getValue();
            String id = all.get(i).getKey();
            int left = x + i % columns * (cardWidth + GAP);
            int top = y + i / columns * (cardHeight + GAP) - up;
            ui.zone("theme:" + id, left, top, cardWidth, cardHeight);
            boolean used = id.equals(themes.current());
            // Each card is drawn with its own theme.
            ui.canvas().fill(left, top, cardWidth, cardHeight, theme.cardRadius, theme.background | 0xFF000000);
            ui.canvas().fill(left, top, cardWidth, cardHeight, theme.cardRadius, theme.card);
            ui.canvas().outline(left, top, cardWidth, cardHeight, theme.cardRadius, used ? 2 : 1, used ? theme.text : shown.line);
            ui.label(CeroApi.lang().get("theme." + id, theme.name), left + 14, top + 12, cardWidth - 28, 18, Ui.TEXT_SIZE, true, theme.text);
            int[] colors = {theme.text, theme.muted, theme.accent};
            for (int c = 0; c < colors.length; c++) ui.canvas().fill(left + 14 + c * 28, top + cardHeight - 36, 22, 22, theme.controlRadius, colors[c]);
            if (ui.click(left, top, cardWidth, cardHeight)) chosen = id;
        }
        ui.unclip();
        int bottom = y + height - footer;
        String copy = tr("menu.copy-theme");
        if (ui.button("copy-theme", copy, x, bottom, ui.buttonWidth(copy), CONTROL_HEIGHT, Ui.Style.OUTLINED)) themes.copy();
        boolean wrong = !themes.problem().isEmpty();
        ui.label(wrong ? themes.problem() : tr("menu.theme-help"), x, bottom + CONTROL_HEIGHT + 6, width, 18, 12, false, wrong ? shown.danger : shown.muted);
        ui.label(themes.folder().toString().replace(System.getProperty("user.home"), "~"), x, bottom + CONTROL_HEIGHT + 24, width, 18, 12, false, shown.muted);
        if (chosen != null) themes.use(chosen);
    }

    static String settingName(Setting<?> setting) {
        return CeroApi.lang().get("setting." + setting.id(), setting.id());
    }
}
