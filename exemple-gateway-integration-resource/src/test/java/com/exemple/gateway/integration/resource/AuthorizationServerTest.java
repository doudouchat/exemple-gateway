package com.exemple.gateway.integration.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.text.ParseException;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.codec.binary.Base64;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ActiveProfiles("test")
class AuthorizationServerTest {

    private static final Pattern LOCATION = Pattern.compile(".*code=([a-zA-Z0-9\\-_]*)(&state=)?(.*)?", Pattern.DOTALL);

    @LocalServerPort
    private int localPort;

    private RequestSpecification requestSpecification;

    @BeforeEach
    void before() {

        requestSpecification = RestAssured.given().port(localPort);

    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @TestMethodOrder(OrderAnnotation.class)
    class AuthorizationByCode {

        private String xAuthToken;

        private String code;

        private String accessToken;

        private String codeVerifier;

        @Test
        @Order(1)
        void login() {

            // When perform login

            Response response = requestSpecification
                    .contentType(ContentType.URLENC)
                    .formParams("username", "jean.dupond@gmail.com", "password", "123")
                    .post("/login");

            // Then check response

            assertAll(
                    () -> assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.FOUND.value()),
                    () -> assertThat(response.getHeader("X-Auth-Token")).isNotNull(),
                    () -> assertThat(response.getCookies()).isEmpty());

            xAuthToken = response.getHeader("X-Auth-Token");

        }

        @Test
        @Order(2)
        void authorize() {

            // Setup code verifier
            codeVerifier = UUID.randomUUID().toString();

            var digest = DigestUtils.sha256(codeVerifier);
            var codeChallenge = Base64.encodeBase64URLSafeString(digest);

            // When perform authorize
            Response response = requestSpecification
                    .redirects().follow(false)
                    .header("X-Auth-Token", xAuthToken)
                    .queryParam("response_type", "code")
                    .queryParam("client_id", "resource")
                    .queryParam("scope", "test:read test:update test:delete test:check test:create")
                    .queryParam("redirect_uri", "http://xxx")
                    .queryParam("code_challenge", codeChallenge)
                    .queryParam("code_challenge_method", "S256")
                    .get("/oauth/authorize");

            // Then check response

            assertAll(
                    () -> assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.FOUND.value()),
                    () -> assertThat(response.getHeader(HttpHeaders.LOCATION)).isNotNull());

            String location = response.getHeader(HttpHeaders.LOCATION);

            // And check location

            Matcher locationMatcher = LOCATION.matcher(location);
            assertThat(locationMatcher.lookingAt()).isTrue();

            code = locationMatcher.group(1);

            // And check state

            assertThat(code).isNotEmpty();

        }

        @Test
        @Order(3)
        void token() throws ParseException {

            // When perform get access token

            Map<String, String> params = Map.of(
                    "grant_type", "authorization_code",
                    "code", code,
                    "client_id", "resource",
                    "redirect_uri", "http://xxx",
                    "code_verifier", codeVerifier);

            Response response = requestSpecification
                    .header("Authorization", "Basic " + Base64.encodeBase64String("resource:secret".getBytes()))
                    .contentType(ContentType.URLENC)
                    .formParams(params)
                    .post("/oauth/token");

            // Then check response

            assertAll(
                    () -> assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.OK.value()),
                    () -> assertThat(response.jsonPath().getString("access_token")).isNotNull());

            accessToken = response.jsonPath().getString("access_token");

            // And check access token

            var payload = SignedJWT.parse(accessToken).getJWTClaimsSet();
            assertAll(
                    () -> assertThat(payload.getJWTID()).isNotNull(),
                    () -> assertThat(payload.getSubject()).isEqualTo("jean.dupond@gmail.com"),
                    () -> assertThat(payload.getAudience()).contains("resource"),
                    () -> assertThat(payload.getStringListClaim("scope")).containsExactlyInAnyOrder("test:read", "test:update", "test:delete",
                            "test:check", "test:create"));

        }

        @Test
        @Order(4)
        void post() {

            Map<String, Object> body = Map.of("value", UUID.randomUUID());

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .contentType(ContentType.JSON)
                    .body(body)
                    .post("/ws/test");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.CREATED.value());
        }

        @Test
        @Order(4)
        void get() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .get("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.OK.value());
        }

        @Test
        @Order(4)
        void head() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .head("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.NO_CONTENT.value());

        }

        @Test
        @Order(4)
        void delete() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .delete("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.NO_CONTENT.value());

        }

        @Test
        @Order(4)
        void patch() {

            Map<String, Object> patch = Map.of(
                    "op", "replace",
                    "path", "/value",
                    "value", UUID.randomUUID());

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .contentType(ContentType.JSON)
                    .body(Collections.singletonList(patch))
                    .patch("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.NO_CONTENT.value());

        }

        @Test
        @Order(4)
        void options() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .options("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.OK.value());

        }

    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @TestMethodOrder(OrderAnnotation.class)
    class AuthorizationByCredentials {

        private String accessToken;

        @Test
        @Order(0)
        void credentials() throws ParseException {

            // Given client credentials

            Map<String, String> params = Map.of("grant_type", "client_credentials", "scope",
                    "test:create test:read test:update test:delete test:check");

            // When perform get access token

            Response response = requestSpecification
                    .header("Authorization", "Basic " + Base64.encodeBase64String("resource:secret".getBytes()))
                    .formParams(params)
                    .post("/oauth/token");

            // Then check response

            assertAll(
                    () -> assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.OK.value()),
                    () -> assertThat(response.jsonPath().getString("access_token")).isNotNull());

            accessToken = response.jsonPath().getString("access_token");

            // And check access token

            var payload = SignedJWT.parse(accessToken).getJWTClaimsSet();
            assertAll(
                    () -> assertThat(payload.getJWTID()).isNotNull(),
                    () -> assertThat(payload.getSubject()).isEqualTo("resource"),
                    () -> assertThat(payload.getAudience()).contains("resource"),
                    () -> assertThat(payload.getStringListClaim("scope")).contains("test:create"));

        }

        @Test
        @Order(1)
        void post() {

            Map<String, Object> body = Map.of("value", UUID.randomUUID());

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .contentType(ContentType.JSON)
                    .body(body)
                    .post("/ws/test");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.CREATED.value());
        }

        @Test
        @Order(1)
        void get() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .get("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.OK.value());
        }

        @Test
        @Order(1)
        void head() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .head("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.NO_CONTENT.value());

        }

        @Test
        @Order(1)
        void delete() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .delete("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.NO_CONTENT.value());

        }

        @Test
        @Order(1)
        void patch() {

            Map<String, Object> patch = Map.of(
                    "op", "replace",
                    "path", "/value",
                    "value", UUID.randomUUID());

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .contentType(ContentType.JSON)
                    .body(Collections.singletonList(patch))
                    .patch("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.NO_CONTENT.value());

        }

        @Test
        @Order(1)
        void options() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .options("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.OK.value());

        }

    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @TestMethodOrder(OrderAnnotation.class)
    class Unautorized {

        private String accessToken;

        @BeforeAll
        void createAccessToken() throws JOSEException {

            RSAKey rasKey = new RSAKeyGenerator(2048).keyUse(KeyUse.SIGNATURE).generate();

            var payload = new JWTClaimsSet.Builder()
                    .jwtID(UUID.randomUUID().toString())
                    .build();

            var token = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).build(),
                    payload);
            token.sign(new RSASSASigner(rasKey));

            accessToken = token.serialize();

        }

        @Test
        @Order(4)
        void postUnauthorized() {

            Map<String, Object> body = Map.of("value", UUID.randomUUID());

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .contentType(ContentType.JSON)
                    .body(body)
                    .post("/ws/test");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        }

        @Test
        @Order(4)
        void getUnauthorized() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .get("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        }

        @Test
        @Order(4)
        void headUnautorized() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .head("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        }

        @Test
        @Order(4)
        void deleteUnautorized() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .delete("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        }

        @Test
        @Order(4)
        void patchUnautorized() {

            Map<String, Object> patch = Map.of(
                    "op", "replace",
                    "path", "/value",
                    "value", UUID.randomUUID());

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .contentType(ContentType.JSON)
                    .body(Collections.singletonList(patch))
                    .patch("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        }

        @Test
        @Order(4)
        void optionsUnautorized() {

            Response response = requestSpecification
                    .header("Authorization", "Bearer " + accessToken)
                    .queryParam("debug", "true")
                    .options("/ws/test/{id}", "123");

            assertThat(response.getStatusCode()).as(response.getBody().asPrettyString()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        }

    }
}
