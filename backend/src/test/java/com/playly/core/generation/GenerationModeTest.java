package com.playly.core.generation;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GenerationModeTest {
    @Test
    void economyCanRunWithOnlyGigachatConfigured() {
        var config = new MockEnvironment().withProperty("PLAYLY_CLOUDRU_CONFIGURED", "true");

        assertTrue(GenerationMode.ECONOM.configured(config));
        assertFalse(GenerationMode.BASE.configured(config));
        assertFalse(GenerationMode.PLUS.configured(config));
    }

    @Test
    void routerAiModesAlsoRequireGigachatForChecks() {
        var config = new MockEnvironment()
                .withProperty("PLAYLY_LLM_URL", "https://routerai.ru/api/v1/chat/completions");

        assertFalse(GenerationMode.BASE.configured(config));
        assertFalse(GenerationMode.PLUS.configured(config));
        assertFalse(GenerationMode.PREMIUM.configured(config));

        config.setProperty("PLAYLY_CLOUDRU_CONFIGURED", "true");
        assertTrue(GenerationMode.BASE.configured(config));
        assertFalse(GenerationMode.PLUS.configured(config));
        assertFalse(GenerationMode.PREMIUM.configured(config));

        config.setProperty("PLAYLY_EXTENDED_GENERATION_ENABLED", "true");
        assertTrue(GenerationMode.PLUS.configured(config));
        assertTrue(GenerationMode.PREMIUM.configured(config));
    }
}
