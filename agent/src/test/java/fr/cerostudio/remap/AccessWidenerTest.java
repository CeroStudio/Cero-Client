package fr.cerostudio.remap;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceClassVisitor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AccessWidenerTest {

    @Test
    void changingOnlyTheFlagsGivesTheSameClass() throws IOException {
        for (String name : new String[]{"java/lang/String", "java/util/HashMap", "java/util/concurrent/ConcurrentHashMap",
                "java/lang/invoke/MethodHandles$Lookup", "java/lang/Double", "java/util/function/Function",
                "java/util/stream/Collectors", "java/lang/Thread$State"}) {
            byte[] original = read(name);
            byte[] changed = original.clone();
            AccessWidener.widenInPlace(changed);
            assertNotEquals(text(original), text(changed), name);
            assertEquals(text(AccessWidener.widenClass(original)), text(changed), name);
        }
    }

    private static byte[] read(String name) throws IOException {
        try (InputStream in = ClassLoader.getSystemResourceAsStream(name + ".class")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private static String text(byte[] bytes) {
        StringWriter out = new StringWriter();
        new ClassReader(bytes).accept(new TraceClassVisitor(null, new Textifier(), new PrintWriter(out)), 0);
        return out.toString();
    }
}
