package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.config.ModConfig;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Themes given with CeroClient, and those of the player in cero/themes/&lt;name&gt;: theme.xml for the colors, and
 * optionally menu.xml for the layout and icons/{regular,fill}/&lt;name&gt;.svg. A file with a mistake
 * is ignored, with a message: the menu must always open.
 */
public final class Themes {

    private static final List<String> BUILT_IN = Arrays.asList("cero", "gray", "black");
    private static final String THEME_FILE = "theme.xml";
    private static final String LAYOUT_FILE = "menu.xml";
    private static final long CHECK_DELAY_MS = 1000;

    private final Path folder;
    private final ModConfig config;
    private final Icons icons;
    private final Set<String> parts;
    private final Map<String, Theme> all = new LinkedHashMap<>();
    private String current;
    private Theme theme;
    private Layout layout;
    private String problem = "";
    private long version;
    private long nextCheck;

    Themes(Path folder, ModConfig config, Icons icons, Set<String> parts) {
        this.folder = folder;
        this.config = config;
        this.icons = icons;
        this.parts = parts;
        current = config.get("theme", BUILT_IN.get(0));
        reload();
    }

    public static Themes create(Icons icons) {
        ModConfig config = CeroApi.config().of("interface");
        return new Themes(config.file().getParent().resolveSibling("themes"), config, icons, MenuScreen.PARTS);
    }

    Theme theme() {
        return theme;
    }

    Layout layout() {
        return layout;
    }

    String current() {
        return current;
    }

    Map<String, Theme> all() {
        return all;
    }

    /** What is wrong in the files of the player, or an empty text. */
    String problem() {
        return problem;
    }

    Path folder() {
        return folder;
    }

    void use(String id) {
        current = id;
        config.set("theme", id);
        config.save();
        reload();
    }

    /** Copies the current theme to a new folder, for the player to change it. */
    void copy() {
        String id;
        int number = 1;
        do {
            id = "theme-" + number++;
        } while (Files.exists(folder.resolve(id)));
        try {
            Path target = folder.resolve(id);
            Files.createDirectories(target);
            String colors = read(current, THEME_FILE);
            if (colors == null) colors = builtIn("themes/" + BUILT_IN.get(0) + ".xml");
            String name = "Theme " + (number - 1);
            Files.write(target.resolve(THEME_FILE), colors.replaceFirst("(<theme\\s+)name=\"[^\"]*\"", "$1name=\"" + name + "\"").getBytes(StandardCharsets.UTF_8));
            String menu = read(current, LAYOUT_FILE);
            Files.write(target.resolve(LAYOUT_FILE), (menu == null ? builtIn("menu.xml") : menu).getBytes(StandardCharsets.UTF_8));
            use(id);
        } catch (IOException e) {
            problem = e.toString();
        }
    }

    /** Takes the changes of the files into account while the menu is open. */
    void refresh() {
        long now = System.currentTimeMillis();
        if (now < nextCheck) return;
        nextCheck = now + CHECK_DELAY_MS;
        if (fingerprint() != version) reload();
    }

    private void reload() {
        version = fingerprint();
        problem = "";
        all.clear();
        for (String id : ids()) {
            try {
                all.put(id, Theme.parse(read(id, THEME_FILE)));
            } catch (Exception e) {
                report(id, THEME_FILE, e);
            }
        }
        if (!all.containsKey(current)) current = BUILT_IN.get(0);
        theme = all.get(current);
        icons.useTheme(BUILT_IN.contains(current) ? null : folder.resolve(current).resolve("icons"));
        try {
            String custom = read(current, LAYOUT_FILE);
            layout = Layout.parse(custom == null ? builtIn("menu.xml") : custom, parts);
        } catch (Exception e) {
            report(current, LAYOUT_FILE, e);
            try {
                layout = Layout.parse(builtIn("menu.xml"), parts);
            } catch (Exception unexpected) {
                throw new IllegalStateException(unexpected);
            }
        }
    }

    private void report(String id, String file, Exception e) {
        problem = id + "/" + file + " : " + e.getMessage();
        System.err.println("[CeroClient] Theme ignored, " + problem);
    }

    private List<String> ids() {
        List<String> ids = new ArrayList<>(BUILT_IN);
        List<String> custom = new ArrayList<>();
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> folders = Files.newDirectoryStream(folder)) {
                for (Path theme : folders) {
                    String id = theme.getFileName().toString();
                    if (Files.isRegularFile(theme.resolve(THEME_FILE)) && !BUILT_IN.contains(id)) custom.add(id);
                }
            } catch (IOException e) {
                System.err.println("[CeroClient] Unreadable themes folder: " + e);
            }
        }
        custom.sort(null);
        ids.addAll(custom);
        return ids;
    }

    /** Changes when a theme is added, removed or modified. */
    private long fingerprint() {
        long result = 1;
        for (String id : ids()) {
            result = result * 31 + id.hashCode();
            for (String file : new String[]{THEME_FILE, LAYOUT_FILE}) {
                result = result * 31 + folder.resolve(id).resolve(file).toFile().lastModified();
            }
        }
        return result;
    }

    /** Null if the theme has no such file. */
    private String read(String id, String file) throws IOException {
        if (BUILT_IN.contains(id)) return file.equals(THEME_FILE) ? builtIn("themes/" + id + ".xml") : null;
        Path path = folder.resolve(id).resolve(file);
        return Files.isRegularFile(path) ? new String(Files.readAllBytes(path), StandardCharsets.UTF_8) : null;
    }

    private static String builtIn(String path) throws IOException {
        try (InputStream in = CeroApi.class.getResourceAsStream("/cero/ui/" + path)) {
            if (in == null) throw new IOException("missing file: " + path);
            return new String(Icons.readAll(in), StandardCharsets.UTF_8);
        }
    }
}
