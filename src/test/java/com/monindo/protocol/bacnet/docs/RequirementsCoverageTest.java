package com.monindo.protocol.bacnet.docs;

import org.junit.jupiter.api.Test;

/** Traceability of bacnet-common (see {@link RequirementsCoverage}). */
class RequirementsCoverageTest {

    @Test
    void traceabilityIsConsistentAndTheMatrixIsCurrent() throws Exception {
        RequirementsCoverage.check();
    }
}
