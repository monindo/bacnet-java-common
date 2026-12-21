package com.monindo.protocol.bacnet.kb;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The generated enumerations and datatypes match the KB registries. With {@code -Dbacnet.regen=true} the files are rewritten
 * instead (then review the diff and rebuild).
 */
@Requirement({"REQ-ENC-008", "SEC-BUILD-003"})
class RegistryDriftTest {

    @Test
    void generatedSourcesMatchTheRegistries() throws IOException {
        Map<String, String> generated = RegistryGenerator.generateAll(Kb.dir());
        Path dir = Kb.basedir().resolve("src/main/java").resolve(RegistryGenerator.PACKAGE.replace('.', '/'));
        boolean regen = Boolean.getBoolean("bacnet.regen");
        for (Map.Entry<String, String> e : generated.entrySet()) {
            Path file = dir.resolve(e.getKey());
            if (regen) {
                Files.writeString(file, e.getValue(), StandardCharsets.UTF_8);
            } else {
                assertThat(Files.readString(file, StandardCharsets.UTF_8))
                        .as("%s drifted from the KB: run mvn test -Dtest=RegistryDriftTest -Dbacnet.regen=true",
                                e.getKey())
                        .isEqualTo(e.getValue());
            }
        }
        assertThat(generated).hasSize(6);
    }

    @Test
    void generatedDatatypesMatchTheRegistries() throws IOException {
        Map<String, String> generated = DatatypeGenerator.generateAll(Kb.dir());
        Path dir = Kb.basedir().resolve("src/main/java").resolve(RegistryGenerator.PACKAGE.replace('.', '/'))
                .resolve("type");
        boolean regen = Boolean.getBoolean("bacnet.regen");
        for (Map.Entry<String, String> e : generated.entrySet()) {
            Path file = dir.resolve(e.getKey());
            if (regen) {
                Files.writeString(file, e.getValue(), StandardCharsets.UTF_8);
            } else {
                assertThat(Files.readString(file, StandardCharsets.UTF_8))
                        .as("%s drifted from the KB: run mvn test -Dtest=RegistryDriftTest -Dbacnet.regen=true",
                                e.getKey())
                        .isEqualTo(e.getValue());
            }
        }
    }

    @Test
    void generatedEdeUnitNamesMatchTheRegistry() throws IOException {
        String generated = RegistryGenerator.generateEdeUnits(Kb.dir());
        Path file = Kb.basedir().resolve("src/main/java").resolve(RegistryGenerator.EDE_PACKAGE.replace('.', '/'))
                .resolve(RegistryGenerator.EDE_UNITS);
        if (Boolean.getBoolean("bacnet.regen")) {
            Files.writeString(file, generated, StandardCharsets.UTF_8);
        } else {
            assertThat(Files.readString(file, StandardCharsets.UTF_8))
                    .as("%s drifted from the KB: run mvn test -Dtest=RegistryDriftTest -Dbacnet.regen=true",
                            RegistryGenerator.EDE_UNITS)
                    .isEqualTo(generated);
        }
    }

    @Test
    void generatedJsonFormsMatchTheRegistries() throws IOException {
        Path dir = Kb.basedir().resolve("src/main/java/com/monindo/protocol/bacnet/json");
        boolean regen = Boolean.getBoolean("bacnet.regen");
        for (Map.Entry<String, String> e : DatatypeGenerator.generateJson(Kb.dir()).entrySet()) {
            Path file = dir.resolve(e.getKey());
            if (regen) {
                Files.writeString(file, e.getValue(), StandardCharsets.UTF_8);
            } else {
                assertThat(Files.readString(file, StandardCharsets.UTF_8))
                        .as("%s drifted from the KB: run mvn test -Dtest=RegistryDriftTest -Dbacnet.regen=true",
                                e.getKey())
                        .isEqualTo(e.getValue());
            }
        }
    }
}
