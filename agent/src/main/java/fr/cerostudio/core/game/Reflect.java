package fr.cerostudio.core.game;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Access to Minecraft without compiling against it. Every lookup takes the possible names of a member:
 * Mojang names, or SRG names up to 1.12.2. All the names go through this class, so a loader with
 * other names (Fabric) only has to translate them here.
 */
public final class Reflect {

    private Reflect() {}

    public static Class<?> type(ClassLoader loader, String... names) throws ClassNotFoundException {
        Class<?> type = findType(loader, names);
        if (type == null) throw new ClassNotFoundException(String.join("|", names));
        return type;
    }

    public static Class<?> findType(ClassLoader loader, String... names) {
        for (String name : names) {
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException ignored) {
                // try the next name
            }
        }
        return null;
    }

    public static Field field(Class<?> owner, String... names) throws NoSuchFieldException {
        Field field = findField(owner, names);
        if (field == null) throw new NoSuchFieldException(owner.getName() + "." + String.join("|", names));
        return field;
    }

    public static Field findField(Class<?> owner, String... names) {
        for (String name : names) {
            for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
                try {
                    Field field = c.getDeclaredField(name);
                    field.setAccessible(true);
                    return field;
                } catch (NoSuchFieldException ignored) {
                    // try the next class or name
                }
            }
        }
        return null;
    }

    /** Finds a method without parameters. */
    public static Method method(Class<?> owner, String... names) throws NoSuchMethodException {
        return method(owner, new Class<?>[0], names);
    }

    public static Method method(Class<?> owner, Class<?>[] params, String... names) throws NoSuchMethodException {
        Method method = findMethod(owner, params, names);
        if (method == null) throw new NoSuchMethodException(owner.getName() + "." + String.join("|", names));
        return method;
    }

    public static Method findMethod(Class<?> owner, Class<?>[] params, String... names) {
        for (String name : names) {
            for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
                try {
                    return accessible(c.getDeclaredMethod(name, params));
                } catch (NoSuchMethodException ignored) {
                    // try the next class or name
                }
            }
            try {
                return accessible(owner.getMethod(name, params)); // inherited from an interface
            } catch (NoSuchMethodException ignored) {
                // try the next name
            }
        }
        return null;
    }

    private static Method accessible(Method method) {
        method.setAccessible(true);
        return method;
    }

    public static Object get(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void set(Field field, Object target, Object value) {
        try {
            field.set(target, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Object call(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(method + " a échoué", e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    public static int callInt(Method method, Object target, Object... args) {
        return ((Number) call(method, target, args)).intValue();
    }
}
