package interview.common.security;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Component
public class CurrentUserProvider {

    public static final String USER_ID_ATTRIBUTE = "userId";

    public Long getRequiredUserId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                && attributes.getRequest().getAttribute(USER_ID_ATTRIBUTE) instanceof Long userId) {
            return userId;
        }
        throw new BusinessException(ErrorCode.UNAUTHORIZED, "未登录或登录已过期");
    }
}
