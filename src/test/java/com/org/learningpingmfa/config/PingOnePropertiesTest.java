package com.org.learningpingmfa.config;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PingOnePropertiesTest {

    @ParameterizedTest
    @ValueSource(strings = {"com", "eu", "asia", "ca"})
    void acceptsTheAddressesOfARegion(String region) {
        assertThatNoException().isThrownBy(() ->
                new PingOneProperties("env-1", "https://auth.pingone." + region, "https://api.pingone." + region));
    }

    /** The client secret would go to this address. */
    @ParameterizedTest
    @ValueSource(strings = {
        "", "http://auth.pingone.eu", "https://auth.pingone.eu.example", "https://auth.pingone.eu@example.test",
        "https://auth-pingone.eu", "https://api.pingone.eu", "https://auth.pingone.eu/", "http://localhost.example:80"
    })
    void refusesAnyOtherAuthAddress(String url) {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new PingOneProperties("env-1", url, "https://api.pingone.eu"));
    }

    @Test
    void refusesAnApiAddressOutsidePingOne() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new PingOneProperties("env-1", "https://auth.pingone.eu", "https://api.example.test"));
    }
}
