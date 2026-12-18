package com.aria.companion.client.render;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.junit.jupiter.api.Test;

/**
 * Dedicated-server / {@link Dist#CLIENT} isolation audit for Wave 1 client rendering classes.
 */
class ClientRenderDistIsolationTest {

    private static final Set<String> EXPECTED_CLIENT_RENDER_CLASSES = Set.of(
            "AriaModelLayers.java",
            "CompanionAppearanceId.java",
            "CompanionAppearanceResolver.java",
            "EmberCompanionModel.java");

    private static final Set<String> ALLOWED_TOP_LEVEL_CLIENT_FILES = Set.of(
            "AriaClientMod.java",
            "game/McClientHooks.java",
            "game/AriaCompanionClientRenderer.java");

    @Test
    void allClientRenderAndHookClassesDeclareOnlyInDistClientInSourceAndBytecode() throws Exception {
        Path mainJavaRoot = resolveMainJavaRoot();
        Path renderDir = mainJavaRoot.resolve("client/render");
        assertTrue(Files.isDirectory(renderDir), "Missing client/render directory: " + renderDir);

        List<Path> auditedFiles = new ArrayList<>();
        List<String> discoveredRenderNames = new ArrayList<>();
        try (Stream<Path> stream = Files.list(renderDir)) {
            stream.filter(p -> p.toString().endsWith(".java"))
                    .sorted()
                    .forEach(p -> {
                        auditedFiles.add(p);
                        discoveredRenderNames.add(p.getFileName().toString());
                    });
        }

        assertTrue(
                discoveredRenderNames.containsAll(EXPECTED_CLIENT_RENDER_CLASSES),
                "Expected client/render classes missing. Found: " + discoveredRenderNames);

        auditedFiles.add(mainJavaRoot.resolve("game/AriaCompanionClientRenderer.java"));
        auditedFiles.add(mainJavaRoot.resolve("game/McClientHooks.java"));

        for (Path sourceFile : auditedFiles) {
            assertTrue(Files.isRegularFile(sourceFile), "Missing audited source file: " + sourceFile);
            String stripped = EmberCompanionRendererTest.stripJavaComments(
                    Files.readString(sourceFile, StandardCharsets.UTF_8));
            assertTrue(
                    stripped.contains("@OnlyIn(Dist.CLIENT)"),
                    "Missing @OnlyIn(Dist.CLIENT) in source: " + sourceFile);

            String relPath = mainJavaRoot.relativize(sourceFile).toString().replace('\\', '/');
            String fqcn = "com.aria.companion." + relPath.substring(0, relPath.length() - ".java".length()).replace('/', '.');
            Class<?> clazz = Class.forName(fqcn);
            OnlyIn onlyIn = clazz.getAnnotation(OnlyIn.class);
            assertNotNull(onlyIn, "Missing runtime-visible @OnlyIn annotation on compiled class: " + fqcn);
            assertEquals(Dist.CLIENT, onlyIn.value(), "Expected @OnlyIn(Dist.CLIENT) on compiled class: " + fqcn);
        }
    }

    @Test
    void commonAndServerSourcesHaveZeroClientRenderOrMinecraftClientReferences() throws Exception {
        Path mainJavaRoot = resolveMainJavaRoot();
        List<String> violations = new ArrayList<>();
        int auditedCommonCount = 0;

        try (Stream<Path> walk = Files.walk(mainJavaRoot)) {
            List<Path> javaFiles = walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .sorted()
                    .toList();
            for (Path javaFile : javaFiles) {
                String rel = mainJavaRoot.relativize(javaFile).toString().replace('\\', '/');
                if (rel.startsWith("client/") || ALLOWED_TOP_LEVEL_CLIENT_FILES.contains(rel)) {
                    continue;
                }
                auditedCommonCount++;
                String code = EmberCompanionRendererTest.stripJavaComments(
                        Files.readString(javaFile, StandardCharsets.UTF_8));
                if (code.contains("com.aria.companion.client.render")) {
                    violations.add(rel + " references com.aria.companion.client.render");
                }
                if (code.contains("net.minecraft.client.")) {
                    violations.add(rel + " references net.minecraft.client.*");
                }
            }
        }

        assertTrue(auditedCommonCount >= 50, "Expected at least 50 common/server Java files, audited: " + auditedCommonCount);
        assertTrue(violations.isEmpty(), "Dedicated-server client leak violations in source:\n" + String.join("\n", violations));
    }

    @Test
    void commonAndServerCompiledClassesHaveZeroClientBytecodeReferences() throws Exception {
        Path classesRoot = resolveMainClassesRoot();
        assertTrue(Files.isDirectory(classesRoot), "Missing compiled main classes directory: " + classesRoot);

        List<String> violations = new ArrayList<>();
        int auditedClassCount = 0;

        try (Stream<Path> walk = Files.walk(classesRoot)) {
            List<Path> classFiles = walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".class"))
                    .sorted()
                    .toList();
            for (Path classFile : classFiles) {
                String rel = classesRoot.relativize(classFile).toString().replace('\\', '/');
                if (rel.startsWith("client/")
                        || rel.startsWith("AriaClientMod")
                        || rel.startsWith("game/McClientHooks")
                        || rel.startsWith("game/AriaCompanionClientRenderer")) {
                    continue;
                }
                auditedClassCount++;
                List<String> utf8Pool = EmberCompanionRendererTest.extractConstantPoolUtf8(Files.readAllBytes(classFile));
                for (String entry : utf8Pool) {
                    if (entry.contains("com/aria/companion/client/render/") || entry.contains("net/minecraft/client/")) {
                        violations.add(rel + " bytecode constant pool references: " + entry);
                        break;
                    }
                }
            }
        }

        assertTrue(auditedClassCount >= 50, "Expected at least 50 compiled common/server classes, audited: " + auditedClassCount);
        assertTrue(violations.isEmpty(), "Dedicated-server client leak violations in bytecode:\n" + String.join("\n", violations));
    }

    @Test
    void mcClientHooksWiresBothLayerDefinitionsAndEntityRenderer() throws Exception {
        Path hooksSrc = resolveMainJavaRoot().resolve("game/McClientHooks.java");
        String code = EmberCompanionRendererTest.stripJavaComments(Files.readString(hooksSrc, StandardCharsets.UTF_8));
        assertTrue(
                code.contains("AriaModelLayers::registerLayerDefinitions"),
                "McClientHooks must register AriaModelLayers::registerLayerDefinitions on modEventBus");
        assertTrue(
                code.contains("AriaCompanionClientRenderer::registerRenderers"),
                "McClientHooks must register AriaCompanionClientRenderer::registerRenderers on modEventBus");
    }

    private static Path resolveMainJavaRoot() {
        Path fromMod = Path.of("src/main/java/com/aria/companion").normalize();
        if (Files.isDirectory(fromMod)) {
            return fromMod;
        }
        return Path.of("mod/src/main/java/com/aria/companion").normalize();
    }

    private static Path resolveMainClassesRoot() {
        Path fromMod = Path.of("build/classes/java/main/com/aria/companion").normalize();
        if (Files.isDirectory(fromMod)) {
            return fromMod;
        }
        return Path.of("mod/build/classes/java/main/com/aria/companion").normalize();
    }
}
