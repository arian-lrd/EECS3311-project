package ca.yorku.eecs3311.huntassist.evidence;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.domain.project.ProgramScope;
import ca.yorku.eecs3311.huntassist.testing.CapturedRequestService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CapturedRequestServiceTest {
    private final UUID projectId = UUID.randomUUID();
    private final CapturedRequestService service = new CapturedRequestService(new ProjectService(null) {
        @Override public ProgramScope scope(UUID id) {
            assertThat(id).isEqualTo(projectId);
            return new ProgramScope(List.of("shop.example.test"), List.of());
        }
    }, List.of(new HarTrafficImporter(), new BurpXmlTrafficImporter()));

    @Test
    void preservesExactUrlButReturnsNoHeadersBodyOrAmbiguousParameterNames() {
        String url = "https://shop.example.test/search?q=hello%20world&amp;x=1&amp;x=2&amp;na%6De=value&amp;other=a%2Bb#section";
        String xml = """
                <items><item><url>%s</url><method>GET</method><status>200</status>
                <request>Cookie: PRIVATE-COOKIE; Authorization: PRIVATE-TOKEN</request>
                <response>PRIVATE-BODY</response></item></items>
                """.formatted(url);
        var result = service.list(projectId, input(xml));
        assertThat(result.requests()).singleElement().satisfies(choice -> {
            assertThat(choice.sourceIndex()).isEqualTo(1);
            assertThat(choice.url()).isEqualTo(url.replace("&amp;", "&"));
            assertThat(choice.queryParameters()).containsExactly("q", "name", "other");
            assertThat(choice.limitation()).contains("Repeated query parameter");
            assertThat(choice.toString()).doesNotContain("PRIVATE");
        });
    }

    @Test
    void scopesAndCountsEveryRejectedEntryWithoutMakingRequests() {
        String har = """
                {"log":{"entries":[
                {"request":{"method":"POST","url":"https://shop.example.test/post"}},
                {"request":{"method":"GET","url":"https://outside.example.test/?q=1"}},
                {"request":{"method":"GET","url":"file:///etc/hosts"}},
                {"request":{"method":"GET","url":"https://user:password@shop.example.test/?q=1"}},
                {"request":{"method":"GET","url":"http://shop.example.test:70000/?q=1"}},
                {"request":{"method":"GET","url":"https://shop.example.test/?%FF=1"}},
                {"request":{"method":"GET","url":"https://shop.example.test/path?query=one%2Ftwo"}}
                ]}}
                """;
        var result = service.list(projectId, input(har));
        assertThat(result.totalEntries()).isEqualTo(7);
        assertThat(result.skippedUnsupported()).isEqualTo(1);
        assertThat(result.skippedOutOfScope()).isEqualTo(1);
        assertThat(result.skippedInvalid()).isEqualTo(4);
        assertThat(result.omitted()).isZero();
        assertThat(result.requests()).singleElement().satisfies(choice -> {
            assertThat(choice.sourceIndex()).isEqualTo(7);
            assertThat(choice.url()).endsWith("query=one%2Ftwo");
        });
    }

    @Test
    void reportsTruncationAndNoParameterCases() {
        StringBuilder xml = new StringBuilder("<items>");
        for (int index = 0; index < 203; index++) {
            xml.append("<item><method>GET</method><url>https://shop.example.test/path</url></item>");
        }
        xml.append("</items>");
        var result = service.list(projectId, input(xml.toString()));
        assertThat(result.requests()).hasSize(200);
        assertThat(result.omitted()).isEqualTo(3);
        assertThat(result.requests().getFirst().queryParameters()).isEmpty();
        assertThat(result.requests().getFirst().limitation()).contains("No unique query parameter");
    }

    @Test
    void rejectsOversizeAndExternalXmlWithoutReadingExternalResources() {
        byte[] oversize = new byte[16 * 1024 * 1024 + 1];
        assertThatThrownBy(() -> service.list(projectId, new ByteArrayInputStream(oversize)))
                .isInstanceOf(AppException.class).hasMessageContaining("16 MiB");
        assertThatThrownBy(() -> service.list(projectId,
                input("<!DOCTYPE items SYSTEM 'https://example.test/schema'><items/>")))
                .isInstanceOf(AppException.class).hasMessageContaining("entities");
        assertThatThrownBy(() -> service.list(projectId, input("not a capture")))
                .isInstanceOf(AppException.class).hasMessageContaining("Expected a Burp");
    }

    private static InputStream input(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }
}
