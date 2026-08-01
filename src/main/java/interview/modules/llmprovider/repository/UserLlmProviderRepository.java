package interview.modules.llmprovider.repository;

import interview.modules.llmprovider.model.UserLlmProviderEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserLlmProviderRepository extends JpaRepository<UserLlmProviderEntity, Long> {

    List<UserLlmProviderEntity> findAllByUserId(Long userId);

    Optional<UserLlmProviderEntity> findByUserIdAndProviderId(Long userId, String providerId);

    void deleteByUserIdAndProviderId(Long userId, String providerId);
}
