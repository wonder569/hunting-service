package com.rfkj.huntingserver.thirdplatfom;

import org.springframework.web.client.RestClient;


public class HuntingPlatformClient {


    private final RestClient restClient;

    public HuntingPlatformClient(RestClient restClient) {
        this.restClient = restClient;
    }

    public <T> T get(String path, Class<T> responseType) {
        return restClient.get()
                .uri(path)
                .retrieve()
                .body(responseType);
    }

    public <B, T> T post(String path, B requestBody, Class<T> responseType) {
        return restClient.post()
                .uri(path)
                .body(requestBody)
                .retrieve()
                .body(responseType);
    }
}
