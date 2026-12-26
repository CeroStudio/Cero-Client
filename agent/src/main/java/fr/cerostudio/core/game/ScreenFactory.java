package fr.cerostudio.core.game;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Creates an empty Minecraft screen that sends its events to {@link GameHooks}. With a real screen, the game
 * itself frees the cursor and stops the player. Its class extends the one of the game, which has another
 * name and other signatures in each version: it is generated at runtime.
 */
final class ScreenFactory {

    private static final String NAME = "fr.cerostudio.core.game.GeneratedScreen";
    private static final String HOOKS = Type.getInternalName(GameHooks.class);

    private final Constructor<?> constructor;
    private final Object title; // null up to 1.12.2

    ScreenFactory(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> parent = Reflect.type(loader, "net.minecraft.client.gui.screens.Screen", "net.minecraft.client.gui.GuiScreen");
        Class<?> component = Reflect.findType(loader, "net.minecraft.network.chat.Component");
        Class<?> event = Reflect.findType(loader, "net.minecraft.client.input.CharacterEvent");
        byte[] bytes = generate(parent, component, event);
        // The game loader is not the same class as the one visible from here: hence the reflection.
        Method define = Reflect.method(loader.getClass(), new Class<?>[]{String.class, byte[].class}, "defineGenerated");
        Class<?> type = (Class<?>) Reflect.call(define, loader, NAME, bytes);
        constructor = type.getConstructors()[0];
        title = component == null ? null : createTitle(loader, component);
    }

    private static Object createTitle(ClassLoader loader, Class<?> component) throws ReflectiveOperationException {
        Method literal = Reflect.findMethod(component, new Class<?>[]{String.class}, "literal"); // 1.19 and later
        if (literal != null) return Reflect.call(literal, null, "CeroClient");
        return Reflect.type(loader, "net.minecraft.network.chat.TextComponent").getConstructor(String.class).newInstance("CeroClient");
    }

    Object create() throws ReflectiveOperationException {
        return title == null ? constructor.newInstance() : constructor.newInstance(title);
    }

    /** @param component type of the title given to the constructor, or null if it has none */
    static byte[] generate(Class<?> parent, Class<?> component, Class<?> characterEvent) {
        String parentName = Type.getInternalName(parent);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, NAME.replace('.', '/'), null, parentName, null);

        String init = component == null ? "()V" : "(" + Type.getDescriptor(component) + ")V";
        MethodVisitor code = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", init, null, null);
        code.visitCode();
        code.visitVarInsn(Opcodes.ALOAD, 0);
        if (component != null) code.visitVarInsn(Opcodes.ALOAD, 1);
        code.visitMethodInsn(Opcodes.INVOKESPECIAL, parentName, "<init>", init, false);
        end(code, Opcodes.RETURN);

        boolean rendered = false;
        for (Method method : parent.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || Modifier.isFinal(method.getModifiers())) continue;
            Class<?>[] params = method.getParameterTypes();
            switch (method.getName()) {
                case "render":
                case "extractRenderState":
                case "func_73863_a":
                    code = override(writer, method);
                    if (params.length > 0 && !params[0].isPrimitive()) code.visitVarInsn(Opcodes.ALOAD, 1);
                    else code.visitInsn(Opcodes.ACONST_NULL);
                    hook(code, "screen", "(Ljava/lang/Object;)V");
                    end(code, Opcodes.RETURN);
                    rendered = true;
                    break;
                case "renderBackground": // the game would blur the world
                case "extractBackground":
                    end(override(writer, method), Opcodes.RETURN);
                    break;
                case "isPauseScreen":
                case "func_73868_f":
                case "shouldCloseOnEsc": // ScreenHost decides
                    code = override(writer, method);
                    code.visitInsn(Opcodes.ICONST_0);
                    end(code, Opcodes.IRETURN);
                    break;
                case "removed":
                case "func_146281_b":
                    code = override(writer, method);
                    code.visitVarInsn(Opcodes.ALOAD, 0);
                    code.visitMethodInsn(Opcodes.INVOKESPECIAL, parentName, method.getName(), "()V", false);
                    hook(code, "screenClosed", "()V");
                    end(code, Opcodes.RETURN);
                    break;
                case "func_73869_a":
                    code = override(writer, method);
                    code.visitVarInsn(Opcodes.ILOAD, 1);
                    hook(code, "typed", "(I)V");
                    end(code, Opcodes.RETURN);
                    break;
                default:
            }
        }
        if (!rendered) throw new IllegalStateException("méthode de dessin introuvable dans " + parent.getName());

        if (component != null) {
            // Inherited from an interface. The character is in an object from 1.21.9.
            String descriptor = characterEvent == null ? "(CI)Z" : "(" + Type.getDescriptor(characterEvent) + ")Z";
            code = writer.visitMethod(Opcodes.ACC_PUBLIC, "charTyped", descriptor, null, null);
            code.visitCode();
            if (characterEvent == null) {
                code.visitVarInsn(Opcodes.ILOAD, 1);
            } else {
                code.visitVarInsn(Opcodes.ALOAD, 1);
                code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, Type.getInternalName(characterEvent), "codepoint", "()I", false);
            }
            hook(code, "typed", "(I)V");
            code.visitInsn(Opcodes.ICONST_1);
            end(code, Opcodes.IRETURN);
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static MethodVisitor override(ClassWriter writer, Method method) {
        MethodVisitor code = writer.visitMethod(Opcodes.ACC_PUBLIC, method.getName(), Type.getMethodDescriptor(method), null, null);
        code.visitCode();
        return code;
    }

    private static void hook(MethodVisitor code, String name, String descriptor) {
        code.visitMethodInsn(Opcodes.INVOKESTATIC, HOOKS, name, descriptor, false);
    }

    private static void end(MethodVisitor code, int instruction) {
        code.visitInsn(instruction);
        code.visitMaxs(0, 0);
        code.visitEnd();
    }
}
