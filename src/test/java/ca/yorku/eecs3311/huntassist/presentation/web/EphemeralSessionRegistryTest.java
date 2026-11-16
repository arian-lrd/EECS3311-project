package ca.yorku.eecs3311.huntassist.presentation.web;

import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EphemeralSessionRegistryTest {
    @Test
    void bindsStateToSessionAndWorkspaceAndEmptyReplacementClearsTheOldValue() {
        EphemeralSessionRegistry registry = new EphemeralSessionRegistry();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        EphemeralBrowserSession captured = EphemeralBrowserSession.fromHeaders(
                Map.of("Authorization", "Bearer private-registry-secret"));

        registry.put("browser-one", first, captured);

        assertThat(registry.get("browser-one", first)).isSameAs(captured);
        assertThat(registry.get("browser-one", second).isEmpty()).isTrue();
        assertThat(registry.get("browser-two", first).isEmpty()).isTrue();

        registry.put("browser-one", first, EphemeralBrowserSession.empty());
        assertThat(registry.get("browser-one", first).isEmpty()).isTrue();

        registry.put("browser-one", first, captured);
        registry.clear("browser-one", first);
        assertThat(registry.get("browser-one", first).isEmpty()).isTrue();
    }
}
