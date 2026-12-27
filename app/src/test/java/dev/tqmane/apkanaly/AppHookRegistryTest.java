package dev.tqmane.apkanaly;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class AppHookRegistryTest {
    @Test
    public void moduleMetadataTargetsApi102AndUnifiedEntry() throws IOException {
        Properties props = new Properties();
        try (InputStream stream = resource("META-INF/xposed/module.prop")) {
            assertNotNull("META-INF/xposed/module.prop missing", stream);
            props.load(stream);
        }
        assertEquals("102", props.getProperty("minApiVersion"));
        assertEquals("102", props.getProperty("targetApiVersion"));
        assertEquals("true", props.getProperty("staticScope"));

        List<String> initEntries = readNonEmptyLines("META-INF/xposed/java_init.list");
        assertEquals(1, initEntries.size());
        assertEquals(ApkAnalyModule.class.getName(), initEntries.get(0));
    }

    @Test
    public void registeredHandlersAreUniqueAndPresentInScopeList() throws IOException {
        Set<String> scopes = new HashSet<>(readNonEmptyLines("META-INF/xposed/scope.list"));
        Set<String> slugs = new HashSet<>();
        Set<String> packages = new HashSet<>();

        for (AppHookHandler handler : AppHookRegistry.handlers()) {
            assertNotNull(handler);
            String slug = handler.slug();
            String pkg = handler.targetPackage();
            assertNotNull(slug);
            assertFalse("Handler slug must not be empty", slug.trim().isEmpty());
            assertNotNull(pkg);
            assertTrue("Invalid target package: " + pkg, pkg.contains("."));
            assertTrue("Duplicate handler slug: " + slug, slugs.add(slug));
            assertTrue("Duplicate target package: " + pkg, packages.add(pkg));
            assertTrue("scope.list missing package for " + slug + ": " + pkg, scopes.contains(pkg));
            assertSame(handler, AppHookRegistry.findBySlug(slug));
            assertSame(handler, AppHookRegistry.findByPackage(pkg));
        }
    }

    private static InputStream resource(String path) {
        return AppHookRegistryTest.class.getClassLoader().getResourceAsStream(path);
    }

    private static List<String> readNonEmptyLines(String path) throws IOException {
        List<String> lines = new ArrayList<>();
        try (InputStream stream = resource(path)) {
            assertNotNull("Missing resource: " + path, stream);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                        lines.add(trimmed);
                    }
                }
            }
        }
        return lines;
    }
}
