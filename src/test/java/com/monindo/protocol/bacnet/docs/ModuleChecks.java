package com.monindo.protocol.bacnet.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.kb.Kb;
import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Reads a repository's compiled module descriptor (tests run on the class path, so it is read from
 * {@code target/classes}). Shared by the three ModuleDescriptorTests through the bacnet-common test-jar.
 */
public final class ModuleChecks {

    private ModuleChecks() {
    }

    public static ModuleDescriptor descriptor(String module) {
        return ModuleFinder.of(Kb.basedir().resolve("target/classes")).find(module).orElseThrow().descriptor();
    }

    /** Exported package → target modules (empty for an unqualified export). */
    public static Map<String, Set<String>> exports(ModuleDescriptor d) {
        Map<String, Set<String>> m = new TreeMap<>();
        for (ModuleDescriptor.Exports e : d.exports()) {
            m.put(e.source(), e.targets());
        }
        return m;
    }

    /** Nothing opened; the given requires (plus nothing else); every source package is in the module. */
    public static void closedAndPackagesComplete(ModuleDescriptor d, Set<String> requires) throws IOException {
        assertThat(d.opens()).isEmpty();
        assertThat(d.isOpen()).isFalse();
        assertThat(d.requires().stream().map(ModuleDescriptor.Requires::name).collect(Collectors.toSet()))
                .isEqualTo(requires);
        Path src = Kb.basedir().resolve("src/main/java");
        Set<String> packages;
        try (Stream<Path> s = Files.walk(src.resolve("com"))) {
            packages = s.filter(p -> p.toString().endsWith(".java"))
                    .map(p -> src.relativize(p.getParent()).toString().replace('/', '.'))
                    .collect(Collectors.toSet());
        }
        assertThat(d.packages()).containsExactlyInAnyOrderElementsOf(packages);
    }
}
