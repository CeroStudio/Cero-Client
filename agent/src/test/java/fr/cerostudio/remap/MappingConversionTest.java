package fr.cerostudio.remap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MappingConversionTest {

    @TempDir
    Path dir;
    private Path jar;
    private Path tiny;

    /** Writes a jar with class "a" { int b; a c; }. */
    @BeforeEach
    void createJar() throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "a", null, "java/lang/Object", null);
        writer.visitField(0, "b", "I", null, null).visitEnd();
        writer.visitField(0, "c", "La;", null, null).visitEnd();
        writer.visitEnd();
        jar = dir.resolve("in.jar");
        tiny = dir.resolve("out.tiny");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("a.class"));
            zip.write(writer.toByteArray());
        }
    }

    private Path write(String name, String... lines) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.write(file, Arrays.asList(lines), StandardCharsets.UTF_8);
    }

    private void assertTiny(String... expected) throws IOException {
        List<String> lines = Files.readAllLines(tiny, StandardCharsets.UTF_8);
        assertEquals(Arrays.asList(expected), lines);
    }

    @Test
    void proguard() throws IOException {
        Path input = write("client.txt",
                "# comment",
                "net.minecraft.Foo -> a:",
                "    int count -> b",
                "    net.minecraft.Foo[] items -> c",
                "    12:14:void <init>() -> <init>",
                "    20:25:net.minecraft.Bar make(int,net.minecraft.Foo[][],java.lang.String) -> d",
                "net.minecraft.Bar -> e:");

        ProguardToTiny.main(new String[]{input.toString(), tiny.toString()});

        assertTiny(
                "v1\tofficial\tnamed",
                "CLASS\ta\tnet/minecraft/Foo",
                "FIELD\ta\tI\tb\tcount",
                "FIELD\ta\t[La;\tc\titems",
                "METHOD\ta\t(I[[La;Ljava/lang/String;)Le;\td\tmake",
                "CLASS\te\tnet/minecraft/Bar");
    }

    @Test
    void legacySrg() throws IOException {
        Path srg = write("joined.srg",
                "PK: ./ net/minecraft/src",
                "CL: a net/minecraft/Foo",
                "FD: a/b net/minecraft/Foo/field_1_a",
                "FD: a/missing net/minecraft/Foo/field_2_b",
                "MD: a/d (La;)V net/minecraft/Foo/func_3_a (Lnet/minecraft/Foo;)V");

        LegacySrgToTiny.convert(srg.toString(), jar.toString(), tiny.toString());

        assertTiny(
                "v1\tofficial\tnamed",
                "CLASS\ta\tnet/minecraft/Foo",
                "FIELD\ta\tI\tb\tfield_1_a",
                "METHOD\ta\t(La;)V\td\tfunc_3_a");
    }

    @Test
    void mcpTsrg() throws IOException {
        write("mcp/config/joined.tsrg",
                "a net/minecraft/Foo",
                "\tb field_1_a",
                "\tc field_2_b",
                "\td (La;)V func_3_a");
        write("mcp/config/fields.csv", "searge,name,side,desc", "field_1_a,count,0,");

        McpToTiny.convert(dir.resolve("mcp").toString(), jar.toString(), tiny.toString());

        assertTiny(
                "v1\tofficial\tnamed",
                "CLASS\ta\tnet/minecraft/Foo",
                "FIELD\ta\tI\tb\tcount",
                "FIELD\ta\tLa;\tc\tfield_2_b",
                "METHOD\ta\t(La;)V\td\tfunc_3_a");
    }

    @Test
    void mcpWithoutTsrgFails() throws IOException {
        Files.createDirectories(dir.resolve("empty"));
        assertThrows(FileNotFoundException.class,
                () -> McpToTiny.convert(dir.resolve("empty").toString(), jar.toString(), tiny.toString()));
    }
}
