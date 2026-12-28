package org.sopt.hashi.auth.internal.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;

class AppleIdTokenVerifierTest {
    private static final String CLIENT = "app.hashi";
    private static final JWSHeader HEADER = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("apple-key").build();
    private static RSAKey key;
    private static AppleIdTokenVerifier verifier;

    @BeforeAll
    static void configureKeys() throws Exception {
        key = new RSAKeyGenerator(2048).keyID(HEADER.getKeyID()).generate();
        verifier = verifierUsing(new ImmutableJWKSet<>(new JWKSet(key.toPublicJWK())));
    }

    @Test
    void returnsCaseSensitiveSubjectAtStorageLimit() throws Exception {
        String subject = "A".repeat(254) + "b";
        assertThat(verifier.subject(sign(claims().subject(subject)))).isEqualTo(subject);
    }

    @Test
    void rejectsMalformedToken() {
        assertAuthFailure("not-a-jwt");
    }

    @Test
    void requiresRS256() throws Exception {
        var header = new JWSHeader.Builder(JWSAlgorithm.PS256).keyID(key.getKeyID()).build();
        assertAuthFailure(sign(claims(), header, key));
    }

    @Test
    void requiresSigningKeyIdentifier() throws Exception {
        assertAuthFailure(sign(claims(), new JWSHeader(JWSAlgorithm.RS256), key));
    }

    @Test
    void rejectsSignatureFromAnotherKey() throws Exception {
        var otherKey = new RSAKeyGenerator(2048).generate();
        assertAuthFailure(sign(claims(), HEADER, otherKey));
    }

    @Test
    void requiresAppleIssuer() throws Exception {
        assertAuthFailure(sign(claims().issuer("other-issuer")));
    }

    @Test
    void requiresExactlyTheNativeClientAudience() throws Exception {
        assertAuthFailure(sign(claims().audience("web-client")));
        assertAuthFailure(sign(claims().audience(List.of(CLIENT, "web-client"))));
    }

    @Test
    void requiresAnUnexpiredTokenEvenWithinClockSkew() throws Exception {
        assertAuthFailure(sign(claims().expirationTime(null)));
        assertAuthFailure(sign(claims().expirationTime(Date.from(Instant.now().minusSeconds(2)))));
    }

    @Test
    void requiresAStorableNonblankSubject() throws Exception {
        assertAuthFailure(sign(claims().subject(" ")));
        assertAuthFailure(sign(claims().subject("a".repeat(256))));
    }

    @Test
    void mapsUnavailableSigningKeysToProviderFailure() throws Exception {
        var unavailable = verifierUsing((selector, context) -> { throw new KeySourceException("unavailable"); });
        String token = sign(claims());
        assertThatThrownBy(() -> unavailable.subject(token)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(AuthErrorCode.APPLE_SERVER_ERROR));
    }

    private static AppleIdTokenVerifier verifierUsing(JWKSource<SecurityContext> keys) {
        var processor = new DefaultJWTProcessor<SecurityContext>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, keys));
        return new AppleIdTokenVerifier(CLIENT, processor);
    }

    private JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder().issuer(AppleProviderClient.ISSUER).audience(CLIENT)
                .subject("apple-user").expirationTime(Date.from(Instant.now().plusSeconds(300)));
    }

    private String sign(JWTClaimsSet.Builder claims) throws Exception {
        return sign(claims, HEADER, key);
    }

    private String sign(JWTClaimsSet.Builder claims, JWSHeader header, RSAKey signingKey) throws Exception {
        var token = new SignedJWT(header, claims.build());
        token.sign(new RSASSASigner(signingKey));
        return token.serialize();
    }

    private void assertAuthFailure(String token) {
        assertThatThrownBy(() -> verifier.subject(token)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(AuthErrorCode.APPLE_AUTH_FAILED));
    }
}
