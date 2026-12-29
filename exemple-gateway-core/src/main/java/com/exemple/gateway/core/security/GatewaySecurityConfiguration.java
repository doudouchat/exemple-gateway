package com.exemple.gateway.core.security;

import java.util.Arrays;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity.CsrfSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.LogoutSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.RequestCacheSpec;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.csrf.CookieServerCsrfTokenRepository;
import org.springframework.security.web.server.csrf.CsrfWebFilter;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.server.savedrequest.WebSessionServerRequestCache;
import org.springframework.security.web.server.util.matcher.AndServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.NegatedServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.OrServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.PathPatternParserServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;

import com.exemple.gateway.core.security.oauth2.NotBlackListTokenReactiveOAuth2AuthorizedClientProvider;
import com.hazelcast.core.HazelcastInstance;

import lombok.RequiredArgsConstructor;

@Configuration
@ComponentScan(basePackages = "com.exemple.gateway.core.security")
@RequiredArgsConstructor
public class GatewaySecurityConfiguration {

    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(ServerHttpSecurity http, Customizer<CsrfSpec> csrfCustomizer) {

        return http
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .cors(Customizer.withDefaults())
                .csrf(csrfCustomizer)
                .anonymous(Customizer.withDefaults())
                .requestCache((RequestCacheSpec requestCache) -> {

                    var webSessionServerRequestCache = new WebSessionServerRequestCache();
                    webSessionServerRequestCache.setSaveRequestMatcher(new AndServerWebExchangeMatcher(
                            ServerWebExchangeMatchers.pathMatchers(HttpMethod.GET, "/**"),
                            _ -> ServerWebExchangeMatcher.MatchResult.match()));

                    requestCache.requestCache(webSessionServerRequestCache);
                })
                .oauth2Login(Customizer.withDefaults())
                .oauth2Client(Customizer.withDefaults())
                .logout(LogoutSpec::disable)
                .build();
    }

    @Bean
    public ReactiveOAuth2AuthorizedClientManager authorizedClientManager(
            ReactiveClientRegistrationRepository clientRegistrationRepository,
            ServerOAuth2AuthorizedClientRepository authorizedClientRepository,
            HazelcastInstance hazelcastInstance) {

        ReactiveOAuth2AuthorizedClientProvider authorizedClientProvider = ReactiveOAuth2AuthorizedClientProviderBuilder.builder()
                .authorizationCode()
                .refreshToken()
                .clientCredentials()
                .build();

        var authorizedClientManager = new DefaultReactiveOAuth2AuthorizedClientManager(clientRegistrationRepository, authorizedClientRepository);
        authorizedClientManager.setAuthorizedClientProvider(
                new NotBlackListTokenReactiveOAuth2AuthorizedClientProvider(authorizedClientProvider, hazelcastInstance));

        return authorizedClientManager;
    }

    @Profile("browser")
    public static class GatewaySecurityConfigurationCsrf {

        private final ServerWebExchangeMatcher requireCsrfProtectionMatcher;

        public GatewaySecurityConfigurationCsrf(@Value("${gateway.security.csrf.excludes:[]}") String[] excludesCsrf) {

            requireCsrfProtectionMatcher = new AndServerWebExchangeMatcher(CsrfWebFilter.DEFAULT_CSRF_MATCHER,
                    new NegatedServerWebExchangeMatcher(new OrServerWebExchangeMatcher(
                            Arrays.stream(excludesCsrf).map(PathPatternParserServerWebExchangeMatcher::new).map(ServerWebExchangeMatcher.class::cast)
                                    .toList())));
        }

        @Bean
        public Customizer<CsrfSpec> csrf() {

            return (CsrfSpec csrf) -> csrf.csrfTokenRepository(CookieServerCsrfTokenRepository.withHttpOnlyFalse())
                    .csrfTokenRequestHandler(new ServerCsrfTokenRequestAttributeHandler())
                    .requireCsrfProtectionMatcher(requireCsrfProtectionMatcher);
        }
    }

    @Profile("!browser")
    public static class GatewaySecurityConfigurationDisableCsrf {

        @Bean
        public Customizer<CsrfSpec> csrf() {

            return CsrfSpec::disable;
        }
    }
}
