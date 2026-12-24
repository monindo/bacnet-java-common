package com.monindo.protocol.bacnet.docs;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Documentation consistency of bacnet-common (see {@link DocChecks}). */
class DocsConsistencyTest {

    static final List<String> MANDATORY = List.of(
            "README.md", "AGENTS.md", "NOTICE", "LICENSE", "docs/README.md", "internal/README.md",
            "internal/bacnet/knowledge-base-consumption.md", "internal/bacnet/provenance.md",
            "docs/reference/dependency-licenses.md", "internal/bacnet/feature-matrix.md", "docs/explanation/architecture.md",
            "docs/reference/api-overview.md", "docs/reference/configuration.md", "internal/bacnet/building.md",
            "internal/bacnet/requirements-coverage.md", "internal/bacnet/requirement-status.csv",
            "internal/security/SECURITY_POLICY.md", "internal/security/SECURE_DEVELOPMENT_LIFECYCLE.md",
            "internal/security/SECURITY_REQUIREMENTS.md", "internal/security/SECURITY_ASSUMPTIONS.md",
            "internal/security/SECURITY_SCOPE.md", "internal/security/SECURITY_ARCHITECTURE.md",
            "internal/security/THREAT_MODEL.md", "internal/security/TRUST_BOUNDARIES.md", "internal/security/ATTACK_SURFACE.md",
            "internal/security/SECURITY_DESIGN_DECISIONS.md", "internal/security/SECURE_CODING_GUIDELINES.md",
            "internal/security/INPUT_VALIDATION.md", "internal/security/ERROR_HANDLING.md",
            "internal/security/RESOURCE_MANAGEMENT.md", "internal/security/DEPENDENCY_SECURITY.md",
            "internal/security/SECURITY_TEST_STRATEGY.md", "internal/security/SECURITY_TEST_RESULTS.md",
            "internal/security/STATIC_ANALYSIS.md", "internal/security/FUZZING_STRATEGY.md",
            "internal/security/SECURITY_VERIFICATION_MATRIX.md",
            "internal/compliance/IEC_62443_APPLICABILITY.md", "internal/compliance/IEC_62443_REQUIREMENTS_MAPPING.md",
            "internal/compliance/SECURITY_LEVEL_ASSESSMENT.md", "internal/compliance/SECURITY_ASSURANCE_CASE.md",
            "internal/compliance/RESIDUAL_RISKS.md",
            "internal/maintenance/VULNERABILITY_MANAGEMENT.md", "internal/maintenance/SECURITY_PATCH_MANAGEMENT.md",
            "internal/maintenance/SECURITY_UPDATE_POLICY.md", "internal/maintenance/SECURITY_INCIDENT_HANDLING.md",
            "internal/maintenance/SECURITY_RELEASE_CHECKLIST.md");


    @Test
    void mandatoryDocumentsExistAndAreIndexed() throws IOException {
        DocChecks.mandatoryDocumentsExistAndAreIndexed(MANDATORY);
    }

    @Test
    void linksAndPathsResolve() throws IOException {
        DocChecks.linksAndPathsResolve();
    }

    @Test
    void publicDocumentsStayPublic() throws IOException {
        DocChecks.publicDocumentsStayPublic();
    }

    @Test
    void changelogIsCurrent() throws IOException {
        DocChecks.changelogIsCurrent();
    }

    @Test
    void securityStatusesAgreeAcrossDocuments() throws IOException {
        DocChecks.securityStatusesAgreeAcrossDocuments();
    }

    @Test
    void javadocSnippetsAreTested() throws IOException {
        DocChecks.javadocSnippetsAreTested();
    }

    @Test
    void javadocCoversTheExportedPackages() throws IOException {
        DocChecks.javadocCoversTheExportedPackages();
    }

    @Test
    void javadocStaysPublic() throws IOException {
        DocChecks.javadocStaysPublic();
    }

    @Test
    void agentsCommandsMatchTheBuild() throws IOException {
        DocChecks.agentsCommandsMatchTheBuild(List.of("`mvn -B install`", "`mvn -B verify -Psecurity-scan`",
                        "-Dtest=RegistryDriftTest -Dbacnet.regen=true",
                        "-Dtest=RequirementsCoverageTest -Dbacnet.regen=true", "-Dbacnet.kb.optional=true"),
                List.of("src/test/java/com/monindo/protocol/bacnet/kb/RegistryDriftTest.java"));
    }
}
