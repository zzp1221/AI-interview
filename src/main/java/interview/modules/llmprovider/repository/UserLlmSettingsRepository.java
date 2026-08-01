package interview.modules.llmprovider.repository;

import interview.modules.llmprovider.model.UserLlmSettingsEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserLlmSettingsRepository extends JpaRepository<UserLlmSettingsEntity, Long> {
}
