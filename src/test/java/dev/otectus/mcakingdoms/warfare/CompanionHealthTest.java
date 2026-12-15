package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.compat.CompanionHealthService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CompanionHealthTest {
    @Test
    void companionRowsReportSupportedVersionsAbsentFallbacksAndUnsupportedRefusalsCleanly() {
        assertEquals(17, CompanionHealthService.SUPPORTED_COMPANIONS.size());
        var recruitsDesc = CompanionHealthService.SUPPORTED_COMPANIONS.stream()
                .filter(d -> "recruits".equals(d.modId())).findFirst().orElseThrow();

        var absent = CompanionHealthService.evaluateRow(recruitsDesc, false, "");
        assertEquals(CompanionHealthService.HealthStatus.ABSENT_NATIVE_FALLBACK, absent.status());
        assertEquals("mcakingdoms_native", absent.authoritativeOwner());

        var supported = CompanionHealthService.evaluateRow(recruitsDesc, true, "1.15.2");
        assertEquals(CompanionHealthService.HealthStatus.ACTIVE, supported.status());
        assertEquals("recruits", supported.authoritativeOwner());

        var unsupportedOld = CompanionHealthService.evaluateRow(recruitsDesc, true, "1.14.0");
        assertEquals(CompanionHealthService.HealthStatus.REFUSED_UNSUPPORTED, unsupportedOld.status());
        assertEquals("warfare.mcakingdoms.companion.unsupported_version", unsupportedOld.refusalReasonKey());
        assertEquals("mcakingdoms_native", unsupportedOld.authoritativeOwner());

        var ctcDesc = CompanionHealthService.SUPPORTED_COMPANIONS.stream()
                .filter(d -> "customtradecurrency".equals(d.modId())).findFirst().orElseThrow();
        assertEquals(CompanionHealthService.HealthStatus.REFUSED_UNSUPPORTED,
                CompanionHealthService.evaluateRow(ctcDesc, true, "0.8.0").status());
        assertEquals(CompanionHealthService.HealthStatus.ACTIVE,
                CompanionHealthService.evaluateRow(ctcDesc, true, "0.8.1").status());
    }
}
