package org.sopt.hashi.auth.internal.apple;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AppleProviderConfigTest {
    @Test
    void disabledAppleLoginStartsWithoutKeySettingsOrAwsAccess() {
        new ApplicationContextRunner().withUserConfiguration(AppleProviderConfig.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(AppleProviderClient.class);
        });
    }
}
