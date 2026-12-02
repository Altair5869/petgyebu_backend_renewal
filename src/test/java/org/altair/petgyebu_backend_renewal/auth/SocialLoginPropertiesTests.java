package org.altair.petgyebu_backend_renewal.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class SocialLoginPropertiesTests {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaultsToEmptyConfigAndRealProviderEndpoints() {
        runner.run(context -> {
            SocialLoginProperties props = context.getBean(SocialLoginProperties.class);
            assertThat(props.kakao().appId()).isEmpty();
            assertThat(props.kakao().baseUrl()).isEqualTo(URI.create("https://kapi.kakao.com"));
            assertThat(props.google().clientIds()).isEmpty();
            assertThat(props.google().jwkSetUri())
                    .isEqualTo(URI.create("https://www.googleapis.com/oauth2/v3/certs"));
        });
    }

    @Test
    void trimsValuesAndDropsBlankClientIds() {
        runner.withPropertyValues(
                        "petgyebu.social.kakao.app-id= 123 ",
                        "petgyebu.social.google.client-ids=a.apps.googleusercontent.com, ,b.apps.googleusercontent.com ")
                .run(context -> {
                    SocialLoginProperties props = context.getBean(SocialLoginProperties.class);
                    assertThat(props.kakao().appId()).isEqualTo("123");
                    assertThat(props.google().clientIds())
                            .containsExactly("a.apps.googleusercontent.com", "b.apps.googleusercontent.com");
                });
    }

    @Test
    void emptyEnvironmentValuesBindAsEmpty() {
        runner.withPropertyValues("petgyebu.social.kakao.app-id=", "petgyebu.social.google.client-ids=")
                .run(context -> {
                    SocialLoginProperties props = context.getBean(SocialLoginProperties.class);
                    assertThat(props.kakao().appId()).isEmpty();
                    assertThat(props.google().clientIds()).isEmpty();
                });
    }

    @Test
    void appleDefaultsToEmptyConfigAndRealEndpoints() {
        runner.run(context -> {
            SocialLoginProperties.Apple apple = context.getBean(SocialLoginProperties.class).apple();
            assertThat(apple.clientId()).isEmpty();
            assertThat(apple.teamId()).isEmpty();
            assertThat(apple.keyId()).isEmpty();
            assertThat(apple.privateKey()).isEmpty();
            assertThat(apple.jwkSetUri()).isEqualTo(URI.create("https://appleid.apple.com/auth/keys"));
            assertThat(apple.baseUrl()).isEqualTo(URI.create("https://appleid.apple.com"));
        });
    }

    @Test
    void appleValuesAreStrippedAndPrivateKeyIsHiddenFromToString() {
        runner.withPropertyValues(
                        "petgyebu.social.apple.client-id= com.altair.petgyebu ",
                        "petgyebu.social.apple.team-id= TEAM123456 ",
                        "petgyebu.social.apple.key-id= KEY1234567 ",
                        "petgyebu.social.apple.private-key= SECRET-PEM-BODY ")
                .run(context -> {
                    SocialLoginProperties.Apple apple = context.getBean(SocialLoginProperties.class).apple();
                    assertThat(apple.clientId()).isEqualTo("com.altair.petgyebu");
                    assertThat(apple.teamId()).isEqualTo("TEAM123456");
                    assertThat(apple.keyId()).isEqualTo("KEY1234567");
                    assertThat(apple.privateKey()).isEqualTo("SECRET-PEM-BODY");
                    assertThat(apple.toString()).contains("com.altair.petgyebu").doesNotContain("SECRET-PEM-BODY");
                });
    }

    @Test
    void demoPasswordDefaultsToEmpty() {
        runner.run(context -> assertThat(context.getBean(SocialLoginProperties.class).demo().password()).isEmpty());
    }

    @Test
    void demoPasswordIsStrippedAndHiddenFromToString() {
        runner.withPropertyValues("petgyebu.social.demo.password= SECRET-DEMO-PASSWORD ").run(context -> {
            SocialLoginProperties.Demo demo = context.getBean(SocialLoginProperties.class).demo();
            assertThat(demo.password()).isEqualTo("SECRET-DEMO-PASSWORD");
            assertThat(demo.toString()).doesNotContain("SECRET-DEMO-PASSWORD");
        });
    }

    @Test
    void tossDefaultsToUnconfiguredAndRealEndpoint() {
        runner.run(context -> {
            SocialLoginProperties.Toss toss = context.getBean(SocialLoginProperties.class).toss();
            assertThat(toss.certificate()).isEmpty();
            assertThat(toss.privateKey()).isEmpty();
            assertThat(toss.configured()).isFalse();
            assertThat(toss.baseUrl()).isEqualTo(URI.create("https://apps-in-toss-api.toss.im"));
        });
    }

    @Test
    void tossBlankValuesAreNotConfiguredAndSecretsAreHiddenFromToString() {
        runner.withPropertyValues("petgyebu.social.toss.certificate=   ",
                "petgyebu.social.toss.private-key=SECRET-KEY-BODY").run(context -> {
                    SocialLoginProperties.Toss toss = context.getBean(SocialLoginProperties.class).toss();
                    assertThat(toss.configured()).isFalse();
                    assertThat(toss.toString()).doesNotContain("SECRET-KEY-BODY");
                });
        runner.withPropertyValues("petgyebu.social.toss.certificate= SECRET-CERT-BODY ",
                "petgyebu.social.toss.private-key= SECRET-KEY-BODY ").run(context -> {
                    SocialLoginProperties.Toss toss = context.getBean(SocialLoginProperties.class).toss();
                    assertThat(toss.certificate()).isEqualTo("SECRET-CERT-BODY");
                    assertThat(toss.configured()).isTrue();
                    assertThat(toss.toString()).isEqualTo("Toss[baseUrl=https://apps-in-toss-api.toss.im]");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SocialLoginProperties.class)
    static class PropertiesConfig {
    }
}
