package interview.common.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI interviewOpenApi(
            @Value("${app.openapi.title:AI Interview API}") String title,
            @Value("${app.openapi.version:v1}") String version,
            @Value("${app.openapi.description:AI 面试平台后端接口文档}") String description
    ) {
        return new OpenAPI().info(new Info()
                .title(title)
                .version(version)
                .description(description)
                .license(new License().name("AGPL-3.0")));
    }
}
