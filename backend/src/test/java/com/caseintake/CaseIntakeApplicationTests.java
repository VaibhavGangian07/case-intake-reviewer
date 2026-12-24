package com.caseintake;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Smoke test: the Spring application context starts. Runs offline, without a key.
 */
@SpringBootTest
class CaseIntakeApplicationTests {

    @Test
    void contextLoads() {
        // Passes when the context starts without errors.
    }
}
