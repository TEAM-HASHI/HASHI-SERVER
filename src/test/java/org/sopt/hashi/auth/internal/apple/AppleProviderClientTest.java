package org.sopt.hashi.auth.internal.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

class AppleProviderClientTest {
    private static final String CLIENT = "app.hashi";
    private static final String ISSUER = AppleProviderClient.ISSUER;
    private RSAKey issuerKey;
    private AppleProviderClient provider;
    private MockRestServiceServer server;
    private ECDSAVerifier teamVerifier;

    @BeforeEach
    void setup() throws Exception {
        var builder = RestClient.builder().baseUrl(ISSUER);
        server = MockRestServiceServer.bindTo(builder).build();
        issuerKey = new RSAKeyGenerator(2048).keyID("issuer").generate();
        var verifier = new DefaultJWTProcessor<SecurityContext>();
        verifier.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256,
                new ImmutableJWKSet<>(new JWKSet(issuerKey.toPublicJWK()))));
        var teamKey = new ECKeyGenerator(Curve.P_256).generate();
        String pkcs8 = Base64.getMimeEncoder().encodeToString(teamKey.toECPrivateKey().getEncoded());
        var signingKey = AppleProviderConfig.parseKey(("-----BEGIN PRIVATE KEY-----\n" + pkcs8
                + "\n-----END PRIVATE KEY-----").getBytes(StandardCharsets.US_ASCII));
        provider = new AppleProviderClient(new AppleProperties("TEAM", "kid", CLIENT, "bucket", "key", "region"),
                signingKey, builder.build(), verifier);
        teamVerifier = new ECDSAVerifier(teamKey.toECPublicKey());
    }

    @Test
    void nativeCodeExchangeValidatesReturnedTokenAndSignsClientSecretWithP8() throws Exception {
        String idToken = token("apple-user", CLIENT, ISSUER, 300, issuerKey);
        server.expect(requestTo(ISSUER + "/auth/token")).andExpect(request -> {
            var form = readForm((MockClientHttpRequest) request);
            assertThat(form.getFirst("code")).isEqualTo("authorization-code");
            assertThat(form.getFirst("grant_type")).isEqualTo("authorization_code");
            assertThat(form).doesNotContainKey("redirect_uri");
            assertThat(form.getFirst("client_id")).isEqualTo(CLIENT);
            try {
                var secret = SignedJWT.parse(form.getFirst("client_secret"));
                assertThat(secret.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.ES256);
                assertThat(secret.getHeader().getKeyID()).isEqualTo("kid");
                assertThat(secret.verify(teamVerifier)).isTrue();
                assertThat(secret.getJWTClaimsSet().getIssuer()).isEqualTo("TEAM");
                assertThat(secret.getJWTClaimsSet().getSubject()).isEqualTo(CLIENT);
                assertThat(secret.getJWTClaimsSet().getAudience()).isEqualTo(List.of(ISSUER));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }).andRespond(withSuccess(response(idToken), MediaType.APPLICATION_JSON));
        assertThat(provider.exchange("authorization-code")).isEqualTo("apple-user");
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"issuer", "audience", "subject", "expired", "signature"})
    void rejectsInvalidAppleToken(String invalid) throws Exception {
        var signingKey = invalid.equals("signature") ? new RSAKeyGenerator(2048).keyID("issuer").generate() : issuerKey;
        String idToken = token(invalid.equals("subject") ? " " : "apple-user", invalid.equals("audience") ? "another-client" : CLIENT,
                invalid.equals("issuer") ? "another-issuer" : ISSUER,
                invalid.equals("expired") ? -180 : 300, signingKey);
        server.expect(requestTo(ISSUER + "/auth/token")).andRespond(withSuccess(response(idToken), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> provider.exchange("code"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.APPLE_AUTH_FAILED));
    }

    @Test
    void expiredOrConsumedAuthorizationCodeFailsAuthentication() {
        server.expect(requestTo(ISSUER + "/auth/token"))
                .andRespond(withBadRequest().body("{\"error\":\"invalid_grant\"}").contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> provider.exchange("code"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.APPLE_AUTH_FAILED));
    }

    @Test
    void providerCredentialFailureIsNotReturnedAsInvalidUserLogin() {
        server.expect(requestTo(ISSUER + "/auth/token"))
                .andRespond(withBadRequest().body("{\"error\":\"invalid_client\"}").contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> provider.exchange("code"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.APPLE_SERVER_ERROR);
                    assertThat(ex.getCause()).isNull();
                });
    }

    private static MultiValueMap<String, String> readForm(MockClientHttpRequest request) {
        var params = UriComponentsBuilder.newInstance().query(request.getBodyAsString()).build().getQueryParams();
        var decoded = new org.springframework.util.LinkedMultiValueMap<String, String>();
        params.forEach((key, values) -> values.forEach(value ->
                decoded.add(key, UriUtils.decode(value, StandardCharsets.UTF_8))));
        return decoded;
    }

    private static String response(String idToken) {
        return "{\"id_token\":\"" + idToken + "\",\"refresh_token\":\"refresh-secret\"}";
    }

    private String token(String sub, String audience, String issuer, int expiresIn, RSAKey key)
            throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(sub).audience(audience).issuer(issuer)
                .expirationTime(Date.from(Instant.now().plusSeconds(expiresIn))).build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }
}
