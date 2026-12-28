package com.exemple.gateway.core.security.csrf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AccessToken.TokenType;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.ActiveProfiles;

import com.exemple.gateway.core.GatewayServerTestConfiguration;
import com.exemple.gateway.core.common.LoggingFilter;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import io.restassured.RestAssured;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import lombok.extern.slf4j.Slf4j;
import okhttp3.mockwebserver.MockResponse;

@Slf4j
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@ActiveProfiles("browser")
class AddCsrfTokenTest extends GatewayServerTestConfiguration {

    @Autowired
    private SessionRepository<Session> repository;

    @Autowired
    private RSASSASigner signer;

    private String xsrfToken;

    private Session session;

    private RequestSpecification requestSpecification;

    @BeforeAll
    void session() throws JOSEException {

        String jwtId = UUID.randomUUID().toString();
        var payload = new JWTClaimsSet.Builder()
                .jwtID(jwtId)
                .claim("user_name", "john_doe")
                .audience("test")
                .claim("scope", new String[] { "account:read" })
                .build();

        SignedJWT accessToken = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), payload);
        accessToken.sign(signer);

        // And create session
        session = repository.createSession();
        OAuth2AuthorizedClient authorizedClient = new OAuth2AuthorizedClient(
                ClientRegistration.withRegistrationId("exemple-user")
                        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                        .clientId("client-user")
                        .redirectUri("/")
                        .authorizationUri("/")
                        .tokenUri("/")
                        .build(),
                "john doe",
                new OAuth2AccessToken(TokenType.BEARER, accessToken.serialize(), Instant.now(), Instant.now().plusSeconds(3_600L)));
        session.setAttribute(
                "org.springframework.security.oauth2.client.web.server.WebSessionServerOAuth2AuthorizedClientRepository.AUTHORIZED_CLIENTS",
                Map.of("exemple-user", authorizedClient));
        repository.save(session);

    }

    @BeforeEach
    void init() {

        requestSpecification = RestAssured.given().filters(new LoggingFilter(LOG)).port(this.localPort);

    }

    @Test
    @Order(0)
    void getWithoutXsrfToken() throws InterruptedException {

        // Given mock server
        apiServer.enqueue(new MockResponse().setResponseCode(200));

        // When perform post
        Response response = requestSpecification
                .cookie("JSESSIONID", session.getId())
                .get("/Exemple/resource/123");

        // Then check response
        assertAll(
                () -> assertThat(response.getStatusCode()).as(response.getBody().prettyPrint()).isEqualTo(HttpStatus.OK.value()),
                () -> assertThat(response.cookie("XSRF-TOKEN")).as("XSRF-TOKEN must not be missing").isNotEmpty());

        xsrfToken = response.cookie("XSRF-TOKEN");

        // and check api
        var request = apiServer.takeRequest();
        assertAll(
                () -> assertThat(request.getHeader("Cookie")).as("Cookie must be missing").isNullOrEmpty(),
                () -> assertThat(request.getHeader("X-XSRF-TOKEN")).as("X-XSRF-TOKEN must be missing").isNullOrEmpty());
    }

    @Test
    @Order(1)
    void putWithXsrfToken() throws InterruptedException {

        // Given mock server
        apiServer.enqueue(new MockResponse().setResponseCode(204));

        // When perform post
        Response response = requestSpecification
                .cookie("JSESSIONID", session.getId())
                .cookie("XSRF-TOKEN", xsrfToken)
                .header("X-XSRF-TOKEN", xsrfToken)
                .put("/Exemple/resource/123");

        // Then check response
        assertAll(
                () -> assertThat(response.getStatusCode()).as(response.getBody().prettyPrint()).isEqualTo(HttpStatus.NO_CONTENT.value()),
                () -> assertThat(response.cookie("XSRF-TOKEN")).as("XSRF-TOKEN must be missing").isNullOrEmpty());

        // and check api
        var request = apiServer.takeRequest();
        assertAll(
                () -> assertThat(request.getHeader("Cookie")).as("Cookie must be missing").isNullOrEmpty(),
                () -> assertThat(request.getHeader("X-XSRF-TOKEN")).as("X-XSRF-TOKEN must be missing").isNullOrEmpty());
    }

    @Test
    @Order(1)
    void putWithoutXsrfToken() {

        // Given mock server
        apiServer.enqueue(new MockResponse().setResponseCode(204));

        // When perform post
        Response response = requestSpecification
                .cookie("JSESSIONID", session.getId())
                .put("/Exemple/resource/123");

        // Then check response
        assertThat(response.getStatusCode()).as(response.getBody().prettyPrint()).isEqualTo(HttpStatus.FORBIDDEN.value());

    }

    @Test
    @Order(1)
    void putWithBadXsrfToken() {

        // Given mock server
        apiServer.enqueue(new MockResponse().setResponseCode(204));

        // When perform post
        Response response = requestSpecification
                .cookie("JSESSIONID", session.getId())
                .cookie("XSRF-TOKEN", xsrfToken)
                .header("X-XSRF-TOKEN", "bad token")
                .put("/Exemple/resource/123");

        // Then check response
        assertThat(response.getStatusCode()).as(response.getBody().prettyPrint()).isEqualTo(HttpStatus.FORBIDDEN.value());

    }

}
