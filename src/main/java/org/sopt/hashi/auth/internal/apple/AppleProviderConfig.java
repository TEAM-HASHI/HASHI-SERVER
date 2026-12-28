package org.sopt.hashi.auth.internal.apple;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "apple.enabled", havingValue = "true")
@EnableConfigurationProperties(AppleProperties.class)
class AppleProviderConfig {

    @Bean
    AppleProviderClient appleProviderClient(AppleProperties properties) throws IOException, GeneralSecurityException, JOSEException {
        ECPrivateKey key;
        try (var s3 = S3Client.builder().region(Region.of(properties.keyRegion()))
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(15))).build()) {
            key = loadSigningKey(s3, properties);
        }
        var source = JWKSourceBuilder.<SecurityContext>create(
                        URI.create(AppleProviderClient.ISSUER + "/auth/keys").toURL(),
                        new DefaultResourceRetriever(2000, 5000, 65536))
                .cache(true).rateLimited(true).refreshAheadCache(false).build();
        var verifier = new DefaultJWTProcessor<SecurityContext>();
        verifier.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, source));

        var transport = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(transport);
        factory.setReadTimeout(Duration.ofSeconds(5));
        var rest = RestClient.builder().baseUrl(AppleProviderClient.ISSUER).requestFactory(factory)
                .defaultStatusHandler(HttpStatusCode::is3xxRedirection, (request, response) -> {
                    throw new IOException("Unexpected Apple redirect");
                }).build();
        return new AppleProviderClient(properties, key, rest, verifier);
    }

    static ECPrivateKey loadSigningKey(S3Client s3, AppleProperties properties) throws IOException, GeneralSecurityException {
        var object = GetObjectRequest.builder()
                .bucket(properties.keyBucket()).key(properties.keyObject()).build();
        try (var input = s3.getObject(object)) {
            byte[] bytes = input.readNBytes(8193);
            try {
                if (bytes.length > 8192) {
                    throw new IllegalArgumentException("Apple signing key is too large");
                }
                return parseKey(bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    static ECPrivateKey parseKey(byte[] pem) throws GeneralSecurityException {
        String body = new String(pem, StandardCharsets.US_ASCII).strip();
        String begin = "-----BEGIN PRIVATE KEY-----";
        String end = "-----END PRIVATE KEY-----";
        if (!body.startsWith(begin) || !body.endsWith(end)) {
            throw new IllegalArgumentException("Apple signing key must use PKCS#8 PEM");
        }
        byte[] der = Base64.getMimeDecoder().decode(body.substring(begin.length(), body.length() - end.length()));
        try {
            return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der));
        } finally {
            Arrays.fill(der, (byte) 0);
        }
    }
}
