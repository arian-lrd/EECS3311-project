package ca.yorku.eecs3311.huntassist.testing.browser;

import ca.yorku.eecs3311.huntassist.application.AppException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EphemeralBrowserSessionTest {
    @Test
    void filtersCapturedStateToApprovedHostsAndCollectsSecretsForRedaction() {
        String state = """
                {"cookies":[
                  {"name":"site","value":"site-secret","domain":".kcay.ca","path":"/","expires":-1,"httpOnly":true,"secure":true,"sameSite":"Lax"},
                  {"name":"idp","value":"identity-secret","domain":"identity.test","path":"/","expires":-1,"httpOnly":true,"secure":true,"sameSite":"Lax"}],
                 "origins":[
                  {"origin":"https://app.kcay.ca","localStorage":[{"name":"token","value":"local-secret"}]},
                  {"origin":"https://identity.test","localStorage":[{"name":"token","value":"foreign-local-secret"}]}]}
                """;

        EphemeralBrowserSession session = EphemeralBrowserSession.fromStorageState(state,
                host -> host.equals("app.kcay.ca"), "app.kcay.ca");

        assertThat(session.hasCapturedBrowserState()).isTrue();
        assertThat(session.redactionValues()).contains("site-secret", "local-secret")
                .doesNotContain("identity-secret", "foreign-local-secret");
    }

    @Test
    void rejectsMalformedOrUnredactablyLargeStateAndUnsafeHeaders() {
        assertThatThrownBy(() -> EphemeralBrowserSession.fromStorageState("not-json"))
                .isInstanceOf(AppException.class).hasMessageContaining("not valid browser state");
        assertThatThrownBy(() -> EphemeralBrowserSession.fromHeaders(
                Map.of("Authorization", "Bearer secret\r\nInjected: yes")))
                .isInstanceOf(AppException.class);

        StringBuilder state = new StringBuilder("{\"cookies\":[],\"origins\":[{\"origin\":\"https://kcay.ca\",\"localStorage\":[");
        for (int index = 0; index < 513; index++) {
            if (index == 300) {
                state.append("]},{\"origin\":\"https://app.kcay.ca\",\"localStorage\":[");
            } else if (index > 0) state.append(',');
            state.append("{\"name\":\"k").append(index).append("\",\"value\":\"secret-")
                    .append(index).append("\"}");
        }
        state.append("]}]}");

        assertThatThrownBy(() -> EphemeralBrowserSession.fromStorageState(state.toString()))
                .isInstanceOf(AppException.class).hasMessageContaining("too many values");
        assertThatThrownBy(() -> EphemeralBrowserSession.empty()
                .withRedactionValues(java.util.List.of("x".repeat(8_193))))
                .isInstanceOf(AppException.class).hasMessageContaining("too large to redact");
    }

    @Test
    void mergesOnlyPrivateSupportedHeadersAndTransientRedactionValues() {
        EphemeralBrowserSession session = EphemeralBrowserSession.fromHeaders(
                Map.of("authorization", "Bearer header-secret", "cookie", "sid=cookie-secret"))
                .withRedactionValues(java.util.List.of("csrf-secret"));

        assertThat(session.headers()).containsEntry("Authorization", "Bearer header-secret")
                .containsEntry("Cookie", "sid=cookie-secret");
        assertThat(session.redactionValues()).contains("header-secret", "cookie-secret", "csrf-secret");
        assertThat(session.toString()).doesNotContain("header-secret", "cookie-secret", "csrf-secret");
    }
}
