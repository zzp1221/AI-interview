package interview.common.security;

import interview.common.exception.BusinessException;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthInterceptorTest {
    private final AuthTokenService tokenService = new AuthTokenService("test-signing-secret-that-is-more-than-32-bytes", 1);
    private final AuthInterceptor interceptor = new AuthInterceptor(tokenService);

    @Test
    void requiresASignedSessionEvenWhenAnIdHeaderIsPresent() throws NoSuchMethodException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes");
        request.addHeader("X-User-Id", "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        Object handler = new HandlerMethod(this, Object.class.getMethod("toString"));

        assertThatThrownBy(() -> interceptor.preHandle(request, response, handler))
                .isInstanceOf(BusinessException.class);

        var cookie = tokenService.sessionCookie(2L, true);
        request.setCookies(new Cookie(cookie.getName(), cookie.getValue() + "x"));
        assertThatThrownBy(() -> interceptor.preHandle(request, response, handler))
                .isInstanceOf(BusinessException.class);

        request.setCookies(new Cookie(cookie.getName(), cookie.getValue()));
        assertThat(interceptor.preHandle(request, response, handler)).isTrue();
        assertThat(request.getAttribute(CurrentUserProvider.USER_ID_ATTRIBUTE)).isEqualTo(2L);
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
    }
}
