package com.org.learningpingmfa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The client secret is sent to {@code authBaseUrl} and the token to both addresses, so a typing mistake
 * must not send them elsewhere: only PingOne's own domains over HTTPS are accepted, and localhost for tests.
 */
@ConfigurationProperties(prefix = "ping")
public record PingOneProperties(String environmentId, String authBaseUrl, String apiBaseUrl) {

    public PingOneProperties {
        requirePingOne("ping.auth-base-url", authBaseUrl, "auth");
        requirePingOne("ping.api-base-url", apiBaseUrl, "api");
    }

    private static void requirePingOne(String property, String url, String host) {
        if (url == null || !url.matches("https://" + host + "\\.pingone\\.(com|eu|asia|ca)|http://localhost:\\d+")) {
            throw new IllegalArgumentException(property + " must be https://" + host
                    + ".pingone.com, .eu, .asia or .ca, without a path, but is: " + url);
        }
    }
}
