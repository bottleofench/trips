package com.tbank.trips.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI tripsOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("Trips Saga API")
                .description("Оркестрация бронирования поездки (перелёт, отель, страховка, трансфер) "
                        + "с компенсациями при сбое")
                .version("2.0.0"));
    }
}
