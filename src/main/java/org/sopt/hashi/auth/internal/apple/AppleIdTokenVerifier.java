package org.sopt.hashi.auth.internal.apple;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.JWTProcessor;
import java.text.ParseException;
import java.util.Date;
import java.util.List;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.util.StringUtils;

final class AppleIdTokenVerifier {
    private final String clientId;
    private final JWTProcessor<SecurityContext> verifier;

    AppleIdTokenVerifier(String clientId, JWTProcessor<SecurityContext> verifier) {
        this.clientId = clientId;
        this.verifier = verifier;
    }

    String subject(String token) {
        try {
            var jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || !StringUtils.hasText(jwt.getHeader().getKeyID())) {
                throw new BusinessException(AuthErrorCode.APPLE_AUTH_FAILED);
            }
            var claims = verifier.process(jwt, null);
            if (!AppleProviderClient.ISSUER.equals(claims.getIssuer()) || !List.of(clientId).equals(claims.getAudience())
                    || claims.getExpirationTime() == null || !claims.getExpirationTime().after(new Date())
                    || !StringUtils.hasText(claims.getSubject())
                    || claims.getSubject().length() > 255) {
                throw new BusinessException(AuthErrorCode.APPLE_AUTH_FAILED);
            }
            return claims.getSubject();
        } catch (ParseException | BadJOSEException e) {
            throw new BusinessException(AuthErrorCode.APPLE_AUTH_FAILED);
        } catch (JOSEException e) {
            // JWKS transport or key processor failure. Never propagate token-bearing HTTP exceptions.
            throw new BusinessException(AuthErrorCode.APPLE_SERVER_ERROR);
        }
    }
}
