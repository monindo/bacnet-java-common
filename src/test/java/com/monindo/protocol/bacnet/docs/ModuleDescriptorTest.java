package com.monindo.protocol.bacnet.docs;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The JPMS boundary of bacnet-common: the API, diagnostics and node packages are exported to everyone; the codec,
 * transport, network, APDU, TSM, support and node-internal packages only to the project's client and server modules; nothing is
 * opened; the module requires only {@code java.base}.
 */
class ModuleDescriptorTest {

    @Test
    void onlyTheApiIsExportedAndTheInternalsOnlyToTheSiblings() throws IOException {
        ModuleDescriptor d = ModuleChecks.descriptor("com.monindo.protocol.bacnet.common");
        Set<String> siblings = Set.of("com.monindo.protocol.bacnet.client", "com.monindo.protocol.bacnet.server");
        Map<String, Set<String>> expected = Map.ofEntries(
                Map.entry("com.monindo.protocol.bacnet", Set.of()),
                Map.entry("com.monindo.protocol.bacnet.diagnostics", Set.of()),
                Map.entry("com.monindo.protocol.bacnet.ede", Set.of()),
                Map.entry("com.monindo.protocol.bacnet.json", Set.of()),
                Map.entry("com.monindo.protocol.bacnet.link", Set.of()),
                Map.entry("com.monindo.protocol.bacnet.node", Set.of()),
                Map.entry("com.monindo.protocol.bacnet.type", Set.of()),
                Map.entry("com.monindo.protocol.bacnet.codec", siblings),
                Map.entry("com.monindo.protocol.bacnet.network", siblings),
                Map.entry("com.monindo.protocol.bacnet.transport", siblings),
                Map.entry("com.monindo.protocol.bacnet.transport.sc", siblings),
                Map.entry("com.monindo.protocol.bacnet.apdu", siblings),
                Map.entry("com.monindo.protocol.bacnet.tsm", siblings),
                Map.entry("com.monindo.protocol.bacnet.support", siblings),
                Map.entry("com.monindo.protocol.bacnet.node.internal", siblings));
        assertThat(ModuleChecks.exports(d)).isEqualTo(expected);
        ModuleChecks.closedAndPackagesComplete(d, Set.of("java.base"));
    }
}
