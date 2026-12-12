package org.sopt.hashi.auth.internal.apple;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("apple")
record AppleProperties(
        @NotBlank String teamId, @NotBlank String keyId, @NotBlank String appClientId,
        @NotBlank String keyBucket, @NotBlank String keyObject, @NotBlank String keyRegion) { }
