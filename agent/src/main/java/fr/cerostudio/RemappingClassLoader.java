package fr.cerostudio;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.capability.CapabilitySet;
import fr.cerostudio.api.mod.ModContainer;
import fr.cerostudio.api.mod.ModLoader;
import fr.cerostudio.api.player.PlayerIdentity;
import fr.cerostudio.core.CeroClientMod;
import fr.cerostudio.service.CeroMixinService;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.MixinService;
import fr.cerostudio.remap.AccessWidener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class RemappingClassLoader extends URLClassLoader {

    static {
        registerAsParallelCapable(); // the game loads classes from several threads
    }

    private final String mcVersion;
    private IMixinTransformer mixinTransformer;
    private final ZipFile gameJar; // the last one of the class path, read without going through all the others
    private final ClassPreloader preloader;

    public RemappingClassLoader(URL[] urls, ClassLoader parent, String mcVersion, PlayerIdentity identity) {
        super(urls, parent);
        this.mcVersion = mcVersion;
        Path jar = file(urls[urls.length - 1]);
        gameJar = open(jar);
        preloader = new ClassPreloader(this, jar.resolveSibling("cero-classes.txt"));

        System.out.println("[CeroClassLoader] Starting Mixin in ClassLoader mode for " + mcVersion + "...");
        Thread.currentThread().setContextClassLoader(this);

        CapabilitySet capabilities = CapabilitySet.resolve(mcVersion);
        CeroApi.bootstrap(capabilities, new ModLoader(), identity);

        CeroMixinService.bind(this);
        MixinBootstrap.init();

        List<String> mixinConfigs = MixinConfigs.resolve(capabilities);
        System.out.println("[CeroClassLoader] Famille " + capabilities.family() + ", mixins : " + mixinConfigs);
        for (String mixinConfig : mixinConfigs) {
            Mixins.addConfiguration(mixinConfig);
        }

        Object service = MixinService.getService();
        if (service instanceof CeroMixinService) {
            this.mixinTransformer = ((CeroMixinService) service).getTransformer();
        }

        if (this.mixinTransformer != null) {
            System.out.println("[CeroClassLoader] Mixin engine hooked successfully!");
            CeroApi.services().register(IMixinTransformer.class, this.mixinTransformer);
        } else {
            System.err.println("[CeroClassLoader] Error: the Mixin transformer is not available.");
        }

        CeroApi.mods().load(ModContainer.clientOnly("cero-client", "CeroClient", new CeroClientMod()));
        preloader.start();
    }

    private static Path file(URL url) {
        try {
            return Paths.get(url.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static ZipFile open(Path jar) {
        try {
            return new ZipFile(jar.toFile());
        } catch (IOException e) {
            return null; // the usual way still works
        }
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> loadedClass = findLoadedClass(name);
            if (loadedClass != null) return loadedClass;

            if (name.startsWith("fr.cerostudio.api.")) {
                Class<?> c = getParent().loadClass(name);
                if (resolve) resolveClass(c);
                return c;
            }

            if (name.startsWith("net.minecraft.") ||
                    name.startsWith("com.mojang.") ||
                    name.startsWith("fr.cerostudio.")) {
                try {
                    Class<?> c = findClass(name);
                    if (resolve) resolveClass(c);
                    return c;
                } catch (ClassNotFoundException e) {
                    return getParent().loadClass(name);
                }
            }

            try {
                return getParent().loadClass(name);
            } catch (ClassNotFoundException e) {
                Class<?> c = findClass(name);
                if (resolve) resolveClass(c);
                return c;
            }
        }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String path = name.replace('.', '/') + ".class";
        
        byte[] bytes = readResourceBytes(path);
        if (bytes == null) throw new ClassNotFoundException(name);
        if (!name.startsWith("fr.cerostudio.") && !name.equals("module-info")) AccessWidener.widenInPlace(bytes);
        bytes = transformWithMixin(name, bytes);

        int lastDotIndex = name.lastIndexOf('.');
        if (lastDotIndex != -1) {
            String packageName = name.substring(0, lastDotIndex);
            if (getPackage(packageName) == null) {
                try {
                    definePackage(packageName, null, null, null, null, null, null, null);
                } catch (IllegalArgumentException e) {
                    // Another thread was faster.
                }
            }
        }
        Class<?> type = defineClass(name, bytes, 0, bytes.length);
        preloader.loaded(name);
        return type;
    }

    /** The title screen is there, see GameHooks. */
    public void gameReady() {
        preloader.finish();
    }

    /** Adds a class generated for the running version, see ScreenFactory. */
    public Class<?> defineGenerated(String name, byte[] bytes) {
        return defineClass(name, bytes, 0, bytes.length);
    }

    public byte[] readResourceBytes(String path) {
        try {
            if (gameJar != null && (path.startsWith("net/minecraft/") || path.startsWith("com/mojang/"))) {
                ZipEntry entry = gameJar.getEntry(path);
                if (entry != null) {
                    try (InputStream is = gameJar.getInputStream(entry)) {
                        return readAll(is, (int) entry.getSize());
                    }
                }
            }
            try (InputStream is = this.getResourceAsStream(path)) {
                return is == null ? null : readAll(is, 8192);
            }
        } catch (IOException e) {
            return null;
        }
    }

    private static byte[] readAll(InputStream is, int size) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(size, 32));
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private byte[] transformWithMixin(String name, byte[] bytes) {
        if (name.startsWith("fr.cerostudio.")) return bytes;

        if (mixinTransformer != null) {
            try {
                byte[] result = mixinTransformer.transformClassBytes(name, name, bytes);
                return result != null ? result : bytes;
            } catch (Exception e) {
                System.err.println("[CeroClassLoader] Mixin transformation error for " + name);
                e.printStackTrace();
            }
        }
        return bytes;
    }
}
