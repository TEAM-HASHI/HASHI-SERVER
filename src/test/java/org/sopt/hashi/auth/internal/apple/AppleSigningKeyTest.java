package org.sopt.hashi.auth.internal.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

class AppleSigningKeyTest {
    private static final AppleProperties PROPERTIES = new AppleProperties("team", "key", "app.hashi",
            "private-bucket", "prod/apple.p8", "ap-northeast-2");

    @Test
    void readsOnlyConfiguredObjectAndParsesItsEcSigningKey() throws Exception {
        var key = new ECKeyGenerator(Curve.P_256).generate().toECPrivateKey();
        var pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder().encodeToString(key.getEncoded())
                + "\n-----END PRIVATE KEY-----";
        var s3 = mock(S3Client.class);
        var object = GetObjectRequest.builder().bucket("private-bucket").key("prod/apple.p8").build();
        when(s3.getObject(object)).thenReturn(new ResponseInputStream<>(GetObjectResponse.builder().build(),
                new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII))));
        assertThat(AppleProviderConfig.loadSigningKey(s3, PROPERTIES).getEncoded()).isEqualTo(key.getEncoded());
        verify(s3).getObject(object);
    }

    @Test
    void rejectsPublicKeyOrMalformedPem() {
        assertThatThrownBy(() -> AppleProviderConfig.parseKey("public data".getBytes(StandardCharsets.US_ASCII)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsOversizedS3ObjectsBeforeDecoding() {
        var s3 = mock(S3Client.class);
        var object = GetObjectRequest.builder().bucket(PROPERTIES.keyBucket()).key(PROPERTIES.keyObject()).build();
        when(s3.getObject(object)).thenReturn(new ResponseInputStream<>(GetObjectResponse.builder().build(),
                new ByteArrayInputStream(new byte[8193])));

        assertThatThrownBy(() -> AppleProviderConfig.loadSigningKey(s3, PROPERTIES))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("too large");
    }
}
