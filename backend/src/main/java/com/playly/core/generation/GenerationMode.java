package com.playly.core.generation;

import org.springframework.core.env.Environment;

public enum GenerationMode {
    ECONOM, BASE, PLUS, PREMIUM;

    public boolean configured(Environment config) {
        if (!present(config, "PLAYLY_JUDGE_CONFIGURED") && !present(config, "PLAYLY_JUDGE_URL")) return false;
        return switch (this) {
            case ECONOM -> present(config, "PLAYLY_CLOUDRU_CONFIGURED") || present(config, "PLAYLY_CLOUDRU_API_KEY");
            case BASE -> present(config, "PLAYLY_DEEPSEEK_CONFIGURED") || present(config, "PLAYLY_DEEPSEEK_API_KEY")
                    || present(config, "PLAYLY_LEGACY_LLM_CONFIGURED") || present(config, "PLAYLY_LLM_URL");
            case PLUS, PREMIUM -> present(config, "PLAYLY_ANTHROPIC_CONFIGURED") || present(config, "PLAYLY_ANTHROPIC_API_KEY");
        };
    }

    private static boolean present(Environment config, String name) {
        return !config.getProperty(name, "").isBlank();
    }
}
