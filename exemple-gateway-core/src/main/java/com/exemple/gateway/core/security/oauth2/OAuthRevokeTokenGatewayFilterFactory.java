package com.exemple.gateway.core.security.oauth2;

import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebSession;

import reactor.core.publisher.Mono;

@Component
public class OAuthRevokeTokenGatewayFilterFactory extends AbstractGatewayFilterFactory<Object> {

    @Override
    public GatewayFilter apply(Object config) {

        return (ServerWebExchange exchange, GatewayFilterChain chain) -> chain.filter(exchange).then(Mono.defer(() -> {
            if (exchange.getResponse().getStatusCode().is2xxSuccessful()) {
                return exchange.getSession().flatMap(WebSession::invalidate).then(chain.filter(exchange));
            }
            return Mono.empty();
        }));
    }
}
