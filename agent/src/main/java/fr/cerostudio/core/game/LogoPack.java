package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * From 1.14, a resource pack in memory that adds the logo to the fonts of the game, our capes, and the look of the buttons.
 * It goes above the packs chosen by the player, and is not in their list.
 */
final class LogoPack implements InvocationHandler {

    private static final String NAME = "cero";
    private static final String FONT = "{\"providers\":[{\"type\":\"bitmap\",\"file\":\"cero:font/logo.png\",\"ascent\":8,\"height\":9,"
            + "\"chars\":[\"" + NameLogo.LETTER + "\"]}]}";

    /** Made while the game runs: the skin and the cape just chosen, the pictures of the HUD. Read when they are first drawn. */
    static final Map<String, byte[]> MADE = new java.util.concurrent.ConcurrentHashMap<>();

    private final Map<String, byte[]> files = new LinkedHashMap<>();
    private final Object other; // answers what a pack must say about itself
    private final Class<?> idType;

    private LogoPack(ClassLoader loader, Object other) throws ReflectiveOperationException, IOException {
        this.other = other;
        idType = Reflect.type(loader, "net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation");
        // "uniform" is the font of the option that forces Unicode.
        for (String font : new String[]{"default", "uniform"}) files.put("minecraft:font/" + font + ".json", FONT.getBytes(StandardCharsets.UTF_8));
        files.put("cero:textures/font/logo.png", read(CeroApi.class.getResourceAsStream("/cero/font/logo.png")));
        for (String cape : Capes.KNOWN) files.put("cero:textures/capes/" + cape + ".png", read(Capes.file(cape)));
    }

    private static byte[] read(InputStream file) throws IOException {
        try (InputStream in = file) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int count; (count = in.read(buffer)) > 0; ) out.write(buffer, 0, count);
            return out.toByteArray();
        }
    }

    /** The packs of the game with this one. */
    static List<Object> addTo(List<?> packs) throws ReflectiveOperationException, IOException {
        List<Object> all = new ArrayList<>(packs);
        if (all.isEmpty()) return all;
        ClassLoader loader = LogoPack.class.getClassLoader();
        Class<?> type = Reflect.type(loader, "net.minecraft.server.packs.PackResources", "net.minecraft.server.packs.Pack");
        all.add(Proxy.newProxyInstance(loader, new Class<?>[]{type}, new LogoPack(loader, all.get(0))));
        return all;
    }

    static void addToManager(Object manager) throws ReflectiveOperationException, IOException {
        Object game = ((Map<?, ?>) Reflect.get(Reflect.field(manager.getClass(), "namespacedPacks"), manager)).get("minecraft");
        List<Object> all = addTo((List<?>) Reflect.get(Reflect.field(game.getClass(), "fallbacks"), game));
        Class<?> type = Reflect.type(LogoPack.class.getClassLoader(), "net.minecraft.server.packs.Pack");
        Reflect.call(Reflect.method(manager.getClass(), new Class<?>[]{type}, "add"), manager, all.get(all.size() - 1));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        switch (method.getName()) {
            case "getNamespaces":
                return isClient(args[0]) ? new HashSet<>(Arrays.asList("minecraft", NAME)) : Collections.emptySet();
            case "hasResource":
                return file(args[0], args[1]) != null;
            case "getResource":
                byte[] file = file(args[0], args[1]);
                if (method.getReturnType() != InputStream.class) return file == null ? null : supplier(method.getReturnType(), file);
                if (file == null) throw new FileNotFoundException(String.valueOf(args[1]));
                return new ByteArrayInputStream(file);
            case "getRootResource":
                if (method.getReturnType() == InputStream.class) throw new FileNotFoundException(String.valueOf(args[0]));
                return null;
            case "getResources":
                return list(args);
            case "listResources":
                give(args);
                return null;
            case "getMetadataSection":
            case "close":
                return null;
            case "packId":
            case "getName":
            case "toString":
                return NAME;
            case "knownPackInfo":
                return Optional.empty();
            case "isBuiltin":
                return true;
            case "hashCode":
                return System.identityHashCode(proxy);
            case "equals":
                return proxy == args[0];
            default:
                try {
                    return method.invoke(other, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
        }
    }

    private static boolean isClient(Object packType) {
        return ((Enum<?>) packType).name().equals("CLIENT_RESOURCES");
    }

    private byte[] file(Object packType, Object id) {
        if (!isClient(packType)) return null;
        byte[] file = files.get(id.toString());
        if (file == null) file = Widgets.file(id.toString());
        return file != null ? file : MADE.get(id.toString());
    }

    private List<String> names() {
        List<String> names = new ArrayList<>(files.keySet());
        for (String name : Widgets.names()) names.add(name);
        return names;
    }

    private static Object supplier(Class<?> type, byte[] file) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "get":
                    return new ByteArrayInputStream(file);
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    return NAME;
            }
        });
    }

    /** The constructor is no longer public from 1.21. */
    static Object id(Class<?> type, String text) throws ReflectiveOperationException {
        Method parse = Reflect.findMethod(type, new Class<?>[]{String.class}, "parse");
        return parse != null ? Reflect.call(parse, null, text) : type.getConstructor(String.class).newInstance(text);
    }

    /** Up to 1.18.2: type, namespace (not in 1.14), folder, depth, filter on the name of the file. */
    @SuppressWarnings("unchecked")
    private Collection<Object> list(Object[] args) throws ReflectiveOperationException {
        List<Object> found = new ArrayList<>();
        if (!isClient(args[0])) return found;
        String namespace = args.length == 5 ? args[1] + ":" : "";
        String folder = args[args.length - 3] + "/";
        Predicate<String> filter = (Predicate<String>) args[args.length - 1];
        for (String file : names()) {
            String path = file.substring(file.indexOf(':') + 1);
            if (file.startsWith(namespace) && path.startsWith(folder) && filter.test(path.substring(path.lastIndexOf('/') + 1))) found.add(id(idType, file));
        }
        return found;
    }

    /** Later: type, namespace, folder, and who receives the files. */
    @SuppressWarnings("unchecked")
    private void give(Object[] args) throws ReflectiveOperationException {
        if (!isClient(args[0])) return;
        Class<?> supplier = Reflect.type(LogoPack.class.getClassLoader(), "net.minecraft.server.packs.resources.IoSupplier");
        for (String file : names()) {
            if (file.startsWith(args[1] + ":" + args[2] + "/")) {
                ((BiConsumer<Object, Object>) args[3]).accept(id(idType, file), supplier(supplier, files.containsKey(file) ? files.get(file) : Widgets.file(file)));
            }
        }
    }
}
