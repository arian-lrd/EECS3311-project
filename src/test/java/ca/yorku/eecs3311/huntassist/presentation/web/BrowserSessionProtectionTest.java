package ca.yorku.eecs3311.huntassist.presentation.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserSessionProtectionTest {
    @Test
    void makesVerifiedTokenAvailableWhenPostRendersAnotherForm() throws Exception {
        var registry = new TestRegistry();
        new BrowserSessionProtection().addInterceptors(registry);
        var get = request("GET");
        assertThat(registry.interceptor().preHandle(get, new MockHttpServletResponse(), new Object())).isTrue();
        var token = (String) get.getAttribute("csrfToken");
        assertThat(token).isNotBlank();

        var post = request("POST");
        post.setSession((MockHttpSession) get.getSession());
        post.setParameter("_csrf", token);
        assertThat(registry.interceptor().preHandle(post, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(post.getAttribute("csrfToken")).isEqualTo(token);

        post.removeParameter("_csrf");
        var rejected = new MockHttpServletResponse();
        assertThat(registry.interceptor().preHandle(post, rejected, new Object())).isFalse();
        assertThat(rejected.getStatus()).isEqualTo(403);
    }

    private static MockHttpServletRequest request(String method) {
        var request = new MockHttpServletRequest(method, "/projects/demo/source-review");
        request.addHeader("Host", "127.0.0.1:8765");
        return request;
    }

    private static class TestRegistry extends InterceptorRegistry {
        HandlerInterceptor interceptor() {
            return ((MappedInterceptor) getInterceptors().getFirst()).getInterceptor();
        }
    }
}
