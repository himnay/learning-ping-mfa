package com.org.learningpingmfa.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Wires a {@link RestClient} whose every request is stamped with a bearer token obtained
 * via client_credentials against the "pingone-worker" registration (see application.yaml).
 * Spring Security's client manager caches the token and fetches a new one once it expires —
 * no manual token juggling needed in {@link com.org.learningpingmfa.client.PingOneMfaClient}.
 */
@Configuration
public class PingOneClientConfig {

    @Bean
    OAuth2AuthorizedClientManager pingOneAuthorizedClientManager(
            ClientRegistrationRepository clientRegistrationRepository,
            OAuth2AuthorizedClientService authorizedClientService) {

        OAuth2AuthorizedClientProvider authorizedClientProvider = OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials(clientCredentials -> clientCredentials.accessTokenResponseClient(tokenClient()))
                .build();

        AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(clientRegistrationRepository, authorizedClientService);
        manager.setAuthorizedClientProvider(authorizedClientProvider);
        return manager;
    }

    /** Spring Security's own token client, set up as by default, plus our timeouts. */
    private static RestClientClientCredentialsTokenResponseClient tokenClient() {
        RestClientClientCredentialsTokenResponseClient tokenClient = new RestClientClientCredentialsTokenResponseClient();
        tokenClient.setRestClient(RestClient.builder()
                .requestFactory(boundedTimeouts())
                .configureMessageConverters(converters -> converters
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build());
        return tokenClient;
    }

    /** Adds the worker token to each request, and forgets a token that PingOne answers with 401 so the next call fetches a new one. */
    @Bean
    OAuth2ClientHttpRequestInterceptor workerTokenInterceptor(
            OAuth2AuthorizedClientManager pingOneAuthorizedClientManager, OAuth2AuthorizedClientService authorizedClientService) {
        OAuth2ClientHttpRequestInterceptor interceptor = new OAuth2ClientHttpRequestInterceptor(pingOneAuthorizedClientManager);
        interceptor.setClientRegistrationIdResolver(request -> "pingone-worker");
        interceptor.setAuthorizationFailureHandler(
                OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(authorizedClientService));
        return interceptor;
    }

    /**
     * deviceAuthentications lives on PingOne's auth domain ({@code auth.pingone.com/{envId}/...}),
     * separate from the Management API domain used for device CRUD — see {@link #pingOneApiRestClient}.
     */
    @Bean
    RestClient pingOneAuthRestClient(OAuth2ClientHttpRequestInterceptor workerTokenInterceptor, PingOneProperties properties) {
        return RestClient.builder()
                .requestFactory(boundedTimeouts())
                .baseUrl(properties.authBaseUrl() + "/" + properties.environmentId())
                .requestInterceptor(workerTokenInterceptor)
                .build();
    }

    /** Device pairing/listing lives on the Management API domain ({@code api.pingone.com/environments/{envId}/...}). */
    @Bean
    RestClient pingOneApiRestClient(OAuth2ClientHttpRequestInterceptor workerTokenInterceptor, PingOneProperties properties) {
        return RestClient.builder()
                .requestFactory(boundedTimeouts())
                .baseUrl(properties.apiBaseUrl() + "/environments/" + properties.environmentId())
                .requestInterceptor(workerTokenInterceptor)
                .build();
    }

    /** Bounded connect/read timeouts — the JDK client's default read timeout is infinite, so a hung upstream would pin the calling thread. */
    private static JdkClientHttpRequestFactory boundedTimeouts() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(30));
        return factory;
    }
}
