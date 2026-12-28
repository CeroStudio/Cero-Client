package fr.cerostudio;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Loads the classes of the game a little before it needs them, on other threads. The list comes from the
 * previous start of the same version. A wrong list only costs time: the game still loads what is missing.
 */
final class ClassPreloader {

    /** A few classes change from one start to the next: the file is not written again for them. */
    private static final int ENOUGH_NEW = 100;

    private final ClassLoader loader;
    private final Path file;
    private final Set<String> seen = Collections.synchronizedSet(new LinkedHashSet<>());
    private volatile boolean recording = true;
    private List<String> known = Collections.emptyList();

    ClassPreloader(ClassLoader loader, Path file) {
        this.loader = loader;
        this.file = file;
    }

    void start() {
        try {
            if (Files.exists(file)) known = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            System.err.println("[CeroClient] The list of classes cannot be read: " + e);
        }
        // One processor stays free for the game.
        int threads = known.isEmpty() ? 0 : Math.min(2, Runtime.getRuntime().availableProcessors() - 1);
        AtomicInteger next = new AtomicInteger();
        for (int i = 0; i < threads; i++) {
            Thread thread = new Thread(() -> {
                for (int at; (at = next.getAndIncrement()) < known.size(); ) load(known.get(at));
            }, "CeroClient class loading " + (i + 1));
            thread.setDaemon(true);
            thread.start();
        }
    }

    private void load(String name) {
        try {
            // Asking for the constructors makes Java check the class, without running any of its code.
            Class.forName(name, false, loader).getDeclaredConstructors();
        } catch (ClassNotFoundException | LinkageError | RuntimeException e) {
            // The game reports it if it really needs this class.
        }
    }

    void loaded(String name) {
        if (recording) seen.add(name);
    }

    /** The game is ready: keeps what it loaded for the next time. */
    void finish() {
        recording = false;
        List<String> names;
        synchronized (seen) {
            names = new ArrayList<>(seen);
        }
        Set<String> added = new LinkedHashSet<>(names);
        added.removeAll(new LinkedHashSet<>(known));
        if (!known.isEmpty() && added.size() < ENOUGH_NEW) return;
        Thread thread = new Thread(() -> save(names), "CeroClient class list");
        thread.setDaemon(true);
        thread.start();
    }

    private void save(List<String> names) {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.write(temporary, names, StandardCharsets.UTF_8);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("[CeroClient] The list of classes cannot be written: " + e);
        }
    }
}
