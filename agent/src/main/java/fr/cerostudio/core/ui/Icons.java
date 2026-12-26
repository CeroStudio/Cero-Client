package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;

import java.awt.geom.Path2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Icons in SVG: those of the theme first, then ours (Phosphor). The icon of a module has its id as a name. */
public final class Icons {

    private static final String DEFAULT = "module";

    private final Map<String, Path2D> loaded = new HashMap<>();
    private Path folder;
    private int version;

    /** Changes with the theme: what was drawn with the old icons must be painted again. */
    int version() {
        return version;
    }

    /** @param folder icons of the theme, or null */
    void useTheme(Path folder) {
        version++;
        this.folder = folder;
        loaded.clear();
    }

    Path2D get(String name, boolean filled) {
        return loaded.computeIfAbsent((filled ? "fill/" : "regular/") + name, this::load);
    }

    private Path2D load(String path) {
        try {
            String svg = read(path);
            if (svg == null) svg = read(path.substring(0, path.indexOf('/') + 1) + DEFAULT);
            return svg == null ? new Path2D.Double() : Svg.parse(svg);
        } catch (IOException | RuntimeException e) {
            System.err.println("[CeroClient] Icône illisible (" + path + ") : " + e);
            return new Path2D.Double();
        }
    }

    private String read(String path) throws IOException {
        if (folder != null && Files.isRegularFile(folder.resolve(path + ".svg"))) {
            return new String(Files.readAllBytes(folder.resolve(path + ".svg")), StandardCharsets.UTF_8);
        }
        try (InputStream in = CeroApi.class.getResourceAsStream("/cero/icons/" + path + ".svg")) {
            return in == null ? null : new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }
}
