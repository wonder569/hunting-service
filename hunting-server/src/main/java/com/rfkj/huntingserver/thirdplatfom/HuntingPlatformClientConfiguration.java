package com.rfkj.huntingserver.thirdplatfom;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class HuntingPlatformClientConfiguration {
    @Bean
    RestClient.Builder thirdPlatformRestClientBuilder() {
        return RestClient.builder();
    }

    @Bean
    HuntingPlatformClient huntingPlatformClient(
            RestClient.Builder thirdPlatformRestClientBuilder,
            @Value("${app.hunting-platform-url}") String baseUrl,
            @Value("${app.hunting-platform-token}") String token) {
        RestClient restClient = thirdPlatformRestClientBuilder
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", "Bearer " + token)
                .build();
        return new HuntingPlatformClient(restClient);
    }
}
