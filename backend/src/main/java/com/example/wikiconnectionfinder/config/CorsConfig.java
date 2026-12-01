package com.example.wikiconnectionfinder.config;

import java.net.URI;
import java.util.Arrays;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class CorsConfig implements WebMvcConfigurer {
    private final String[] allowedOrigins;

    CorsConfig(@Value("${app.cors.allowed-origins}") String configuredOrigins) {
        allowedOrigins = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .map(CorsConfig::requireHttpOrigin)
                .distinct()
                .toArray(String[]::new);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/wiki-con-finder/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST")
                .allowedHeaders("Accept", "Content-Type")
                .allowCredentials(false);
    }

    private static String requireHttpOrigin(String origin) {
        try {
            URI uri = URI.create(origin);
            if (("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && (uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) {
                return origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
            }
        } catch (IllegalArgumentException ignored) {
            // Return the same configuration error without echoing invalid values.
        }
        throw new IllegalArgumentException("WIKILINK_ALLOWED_ORIGINS must contain exact HTTP or HTTPS origins");
    }
}
