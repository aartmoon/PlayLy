package com.playly.core.generation;

import org.springframework.core.env.Environment;

import java.net.URI;

public enum GenerationMode {
    ECONOM, BASE, PLUS, PREMIUM;

    public boolean configured(Environment config) {
        if (!present(config, "PLAYLY_JUDGE_CONFIGURED") && !present(config, "PLAYLY_JUDGE_URL")) return false;
        return switch (this) {
            case ECONOM -> present(config, "PLAYLY_CLOUDRU_CONFIGURED") || present(config, "PLAYLY_CLOUDRU_API_KEY");
            case BASE -> present(config, "PLAYLY_LEGACY_LLM_CONFIGURED") || present(config, "PLAYLY_LLM_URL");
            case PLUS, PREMIUM -> routerAi(config.getProperty("PLAYLY_LLM_URL", ""));
        };
    }

    private static boolean routerAi(String url) {
        try {
            var endpoint = URI.create(url);
            return "https".equalsIgnoreCase(endpoint.getScheme()) && "routerai.ru".equalsIgnoreCase(endpoint.getHost());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static boolean present(Environment config, String name) {
        return !config.getProperty(name, "").isBlank();
    }
}
