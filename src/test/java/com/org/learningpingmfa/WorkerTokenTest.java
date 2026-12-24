package com.org.learningpingmfa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Runs the whole application against a fake PingOne on localhost, to test what the other tests mock
 * away: fetching the worker token, sending it, and what happens when PingOne refuses either.
 */
@SpringBootTest
@AutoConfigureMockMvc
class WorkerTokenTest {

    private static final HttpServer PING_ONE = startPingOne();
    private static final AtomicInteger TOKENS_ISSUED = new AtomicInteger();

    /** How the fake token endpoint answers: 200 with a token, or an error status. */
    private static volatile int tokenStatus;
    private static volatile String tokenErrorBody;
    /** The only token the fake device API accepts. */
    private static volatile String validToken;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OAuth2AuthorizedClientService authorizedClientService;

    @DynamicPropertySource
    static void pingOneAddress(DynamicPropertyRegistry registry) {
        String baseUrl = "http://localhost:" + PING_ONE.getAddress().getPort();
        registry.add("PING_ENVIRONMENT_ID", () -> "env-1");
        registry.add("ping.auth-base-url", () -> baseUrl);
        registry.add("ping.api-base-url", () -> baseUrl);
    }

    @BeforeEach
    void forgetTheCachedToken() {
        authorizedClientService.removeAuthorizedClient("pingone-worker", "anonymousUser");
        TOKENS_ISSUED.set(0);
        tokenStatus = 200;
        tokenErrorBody = "{\"error\": \"invalid_client\"}";
        validToken = "token-1";
    }

    @AfterAll
    static void stopPingOne() {
        PING_ONE.stop(0);
    }

    @Test
    void theWorkerTokenComesFromTheConfiguredAuthDomainAndIsReused() throws Exception {
        mockMvc.perform(get("/api/mfa/users/user-1/devices")).andExpect(status().isOk()).andExpect(content().json("[]"));
        mockMvc.perform(get("/api/mfa/users/user-1/devices")).andExpect(status().isOk());

        assertThat(TOKENS_ISSUED).hasValue(1);
    }

    /** 400 or 401: wrong client ID or secret. 404: wrong environment ID, which must not look like an unknown user. */
    @ParameterizedTest
    @ValueSource(ints = {400, 401, 404, 500})
    void beingRefusedAWorkerTokenIsABadGateway(int statusFromPingOne) throws Exception {
        tokenStatus = statusFromPingOne;

        mockMvc.perform(get("/api/mfa/users/user-1/devices"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value("PingOne did not issue a worker token to this service"));
    }

    @Test
    void aTokenThatPingOneNoLongerAcceptsIsReplacedOnTheNextCall() throws Exception {
        mockMvc.perform(get("/api/mfa/users/user-1/devices")).andExpect(status().isOk());

        validToken = "token-2";   // token-1 was revoked before it expired
        mockMvc.perform(get("/api/mfa/users/user-1/devices")).andExpect(status().isBadGateway());
        mockMvc.perform(get("/api/mfa/users/user-1/devices")).andExpect(status().isOk());
        assertThat(TOKENS_ISSUED).hasValue(2);
    }

    @Test
    void ifPingOneRefusesEveryTokenEachCallAsksForOnlyOne() throws Exception {
        validToken = "none";

        mockMvc.perform(get("/api/mfa/users/user-1/devices")).andExpect(status().isBadGateway());
        assertThat(TOKENS_ISSUED).hasValue(1);
        mockMvc.perform(get("/api/mfa/users/user-1/devices")).andExpect(status().isBadGateway());
        assertThat(TOKENS_ISSUED).hasValue(2);
    }

    /** A 404 from PingOne's own error format has no OAuth "error" field, and a proxy may answer with HTML. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"code\": \"NOT_FOUND\", \"message\": \"no such environment\"}", "<html>Bad gateway</html>"})
    void anErrorThatIsNotInOAuthFormatIsABadGatewayToo(String body) throws Exception {
        tokenStatus = 404;
        tokenErrorBody = body;

        mockMvc.perform(get("/api/mfa/users/user-1/devices"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value("PingOne did not issue a worker token to this service"));
    }

    private static HttpServer startPingOne() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/env-1/as/token", exchange -> {
                if (tokenStatus == 200) {
                    respond(exchange, 200, """
                            {"access_token": "token-%d", "token_type": "Bearer", "expires_in": 3600}"""
                            .formatted(TOKENS_ISSUED.incrementAndGet()));
                } else {
                    respond(exchange, tokenStatus, tokenErrorBody);
                }
            });
            server.createContext("/environments/env-1/users/user-1/devices", exchange -> {
                boolean accepted = ("Bearer " + validToken).equals(exchange.getRequestHeaders().getFirst("Authorization"));
                respond(exchange, accepted ? 200 : 401, accepted ? """
                        {"_embedded": {"devices": []}}""" : "{}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (var out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
