package interview.modules.voiceinterview.config;

import interview.common.exception.BusinessException;
import interview.common.security.AuthTokenService;
import interview.modules.voiceinterview.handler.VoiceInterviewWebSocketHandler;
import interview.modules.voiceinterview.repository.VoiceInterviewSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Arrays;
import java.util.Map;

@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final VoiceInterviewWebSocketHandler voiceInterviewWebSocketHandler;
    private final AuthTokenService authTokenService;
    private final VoiceInterviewSessionRepository sessionRepository;

    @Value("${app.cors.allowed-origins:http://localhost:5173}")
    private String allowedOrigins;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(voiceInterviewWebSocketHandler, "/ws/voice-interview/{sessionId}")
                .addInterceptors(new OwnershipHandshake())
                .setAllowedOrigins(Arrays.stream(allowedOrigins.split(",")).map(String::trim).toArray(String[]::new));
    }

    private class OwnershipHandshake implements HandshakeInterceptor {
        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler handler, Map<String, Object> attributes) {
            if (!(request instanceof ServletServerHttpRequest servletRequest)) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            Long userId;
            try {
                userId = authTokenService.requireSessionUserId(servletRequest.getServletRequest());
            } catch (BusinessException e) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            String path = request.getURI().getPath();
            try {
                long sessionId = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                if (sessionRepository.findByIdAndUserId(sessionId, userId).isPresent()) {
                    return true;
                }
            } catch (NumberFormatException e) {
                response.setStatusCode(HttpStatus.BAD_REQUEST);
                return false;
            }
            response.setStatusCode(HttpStatus.NOT_FOUND);
            return false;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Exception exception) {
        }
    }
}

