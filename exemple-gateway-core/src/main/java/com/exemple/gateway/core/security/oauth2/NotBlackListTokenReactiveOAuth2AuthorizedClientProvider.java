package com.exemple.gateway.core.security.oauth2;

import java.text.ParseException;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.OAuth2AuthorizationContext;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientProvider;
import org.springframework.web.server.ResponseStatusException;

import com.hazelcast.core.HazelcastInstance;
import com.nimbusds.jwt.SignedJWT;

import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import reactor.core.publisher.Mono;

@RequiredArgsConstructor
public class NotBlackListTokenReactiveOAuth2AuthorizedClientProvider implements ReactiveOAuth2AuthorizedClientProvider {

    public static final String TOKEN_BLACK_LIST = "token.black_list";

    private final ReactiveOAuth2AuthorizedClientProvider delegate;

    private final HazelcastInstance hazelcastInstance;

    @Override
    @SneakyThrows(ParseException.class)
    public Mono<OAuth2AuthorizedClient> authorize(OAuth2AuthorizationContext context) {

        var authorizedClient = context.getAuthorizedClient();

        if (authorizedClient != null) {

            var signedJwt = SignedJWT.parse(authorizedClient.getAccessToken().getTokenValue());

            if (isTokenInBlackList(signedJwt)) {

                return Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Token revoked"));

            }

        }

        return delegate.authorize(context);
    }

    private boolean isTokenInBlackList(SignedJWT signedJwt) {

        return signedJwt.getPayload().toJSONObject().get("jti") != null
                && hazelcastInstance.getMap(TOKEN_BLACK_LIST).containsKey(signedJwt.getPayload().toJSONObject().get("jti"));
    }

}
