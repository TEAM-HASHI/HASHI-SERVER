package org.sopt.hashi.auth.internal.token;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration(proxyBeanMethods = false)
@Import({RefreshTokenStore.class, AuthRedisWrites.class})
public class RefreshTokenTestConfiguration {
}
