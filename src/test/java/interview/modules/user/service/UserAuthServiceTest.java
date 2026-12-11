package interview.modules.user.service;

import interview.infrastructure.mapper.KnowledgeBaseMapper;
import interview.modules.knowledgebase.repository.KnowledgeBaseRepository;
import interview.modules.user.model.UserEntity;
import interview.modules.user.model.UserAuthDTO.LoginRequest;
import interview.modules.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserAuthServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @InjectMocks
    private UserAuthService userAuthService;

    @Test
    void upgradesLegacyPasswordHashesAfterSuccessfulLogin() throws Exception {
        byte[] salt = "fixed-test-salt".getBytes(StandardCharsets.UTF_8);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(salt);
        byte[] legacyHash = digest.digest("correct-horse".getBytes(StandardCharsets.UTF_8));
        UserEntity user = userWithHash(Base64.getEncoder().encodeToString(salt)
                + ":" + Base64.getEncoder().encodeToString(legacyHash));
        when(userRepository.findByUsername("candidate")).thenReturn(Optional.of(user));
        when(knowledgeBaseRepository.findByUserIdOrderByUploadedAtDesc(7L)).thenReturn(java.util.List.of());
        when(knowledgeBaseMapper.toListItemDTOList(java.util.List.of())).thenReturn(java.util.List.of());

        userAuthService.login(new LoginRequest("candidate", "correct-horse"));

        assertThat(user.getPasswordHash()).startsWith("pbkdf2-sha256:210000:");
        verify(userRepository).save(user);
    }

    @Test
    void rejectsIncorrectPasswordWithoutChangingTheStoredHash() {
        UserEntity user = userWithHash("c2FsdA==:3X3XIjCuhPImnDDagF1qCSZVTzQ=");
        when(userRepository.findByUsername("candidate")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> userAuthService.login(new LoginRequest("candidate", "incorrect")))
                .hasMessage("用户名或密码错误");
        assertThat(user.getPasswordHash()).isEqualTo("c2FsdA==:3X3XIjCuhPImnDDagF1qCSZVTzQ=");
    }

    private UserEntity userWithHash(String hash) {
        UserEntity user = new UserEntity();
        user.setId(7L);
        user.setUsername("candidate");
        user.setPasswordHash(hash);
        return user;
    }
}
