package interview.modules.user;

import interview.common.result.Result;
import interview.common.security.AuthTokenService;
import interview.modules.user.model.UserAuthDTO.AuthResponse;
import interview.modules.user.model.UserAuthDTO.LoginRequest;
import interview.modules.user.model.UserAuthDTO.RegisterRequest;
import interview.modules.user.service.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class UserAuthController {

    private final UserAuthService userAuthService;
    private final AuthTokenService authTokenService;

    @PostMapping("/ai/interview/login")
    public Result<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest,
                                      HttpServletResponse response) {
        AuthResponse auth = userAuthService.login(request);
        writeSessionCookie(auth.user().id(), httpRequest, response);
        return Result.success(auth);
    }

    @PostMapping("/ai/interview/registant")
    public Result<AuthResponse> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest,
                                         HttpServletResponse response) {
        AuthResponse auth = userAuthService.register(request);
        writeSessionCookie(auth.user().id(), httpRequest, response);
        return Result.success(auth);
    }

    @GetMapping("/ai/interview/session")
    public Result<Boolean> session() {
        return Result.success(true);
    }

    @PostMapping("/ai/interview/logout")
    public Result<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        writeSessionCookie(null, request, response);
        return Result.success();
    }

    private void writeSessionCookie(Long userId, HttpServletRequest request, HttpServletResponse response) {
        boolean secure = request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
        response.addHeader(HttpHeaders.SET_COOKIE, authTokenService.sessionCookie(userId, secure).toString());
    }

}
