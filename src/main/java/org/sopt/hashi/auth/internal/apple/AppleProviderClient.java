package org.sopt.hashi.auth.internal.apple;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.JWTProcessor;
import java.security.interfaces.ECPrivateKey;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Exchanges a native authorization code with Apple and returns the verified account subject. */
public class AppleProviderClient {
    static final String ISSUER = "https://appleid.apple.com";
    private final AppleProperties properties;
    private final ECDSASigner signer;
    private final RestClient rest;
    private final JWTProcessor<SecurityContext> verifier;

    AppleProviderClient(AppleProperties properties, ECPrivateKey signingKey,
                        RestClient rest, JWTProcessor<SecurityContext> verifier) throws JOSEException {
        this.properties = properties;
        this.signer = new ECDSASigner(signingKey);
        if (!signer.supportedJWSAlgorithms().contains(JWSAlgorithm.ES256)) {
            throw new IllegalArgumentException("Apple signing key must support ES256");
        }
        this.rest = rest;
        this.verifier = verifier;
    }

    public String exchange(String authorizationCode) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("client_id", properties.appClientId());
        form.add("client_secret", clientSecret());
        form.add("grant_type", "authorization_code");
        form.add("code", authorizationCode);
        TokenResponse tokens;
        try {
            tokens = rest.post().uri("/auth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(TokenResponse.class);
        } catch (HttpClientErrorException.BadRequest e) {
            AppleError error;
            try {
                error = e.getResponseBodyAs(AppleError.class);
            } catch (RestClientException invalidError) {
                throw upstreamFailed();
            }
            if (error != null && "invalid_grant".equals(error.error())) {
                throw authFailed();
            }
            throw upstreamFailed();
        } catch (RestClientException e) {
            throw upstreamFailed();
        }
        if (tokens == null || !StringUtils.hasText(tokens.idToken())) {
            throw upstreamFailed();
        }
        return verifySubject(tokens.idToken());
    }

    private String clientSecret() {
        Instant now = Instant.now();
        var secret = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(properties.keyId()).build(),
                new JWTClaimsSet.Builder().issuer(properties.teamId()).subject(properties.appClientId()).audience(ISSUER)
                        .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).build());
        try {
            secret.sign(signer);
        } catch (JOSEException e) {
            throw new BusinessException(AuthErrorCode.APPLE_AUTH_UNAVAILABLE);
        }
        return secret.serialize();
    }

    private String verifySubject(String token) {
        try {
            var jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || !StringUtils.hasText(jwt.getHeader().getKeyID())) {
                throw authFailed();
            }
            var claims = verifier.process(jwt, null);
            if (!ISSUER.equals(claims.getIssuer()) || !List.of(properties.appClientId()).equals(claims.getAudience())
                    || claims.getExpirationTime() == null || !claims.getExpirationTime().after(new Date())
                    || !StringUtils.hasText(claims.getSubject())
                    || claims.getSubject().length() > 255) {
                throw authFailed();
            }
            return claims.getSubject();
        } catch (ParseException | BadJOSEException e) {
            throw authFailed();
        } catch (JOSEException e) {
            // JWKS transport or key processor failure. Never propagate token-bearing HTTP exceptions.
            throw upstreamFailed();
        }
    }

    private static BusinessException authFailed() {
        return new BusinessException(AuthErrorCode.APPLE_AUTH_FAILED);
    }

    private static BusinessException upstreamFailed() {
        return new BusinessException(AuthErrorCode.APPLE_SERVER_ERROR);
    }

    private record TokenResponse(@JsonProperty("id_token") String idToken) {
        @Override public String toString() { return "TokenResponse[redacted]"; }
    }
    private record AppleError(String error) { }
}
