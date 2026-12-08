package com.rfkj.huntingserver.utils;

import org.apache.rocketmq.client.apis.message.MessageView;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.ByteBuffer;
import java.util.Objects;

public class JSONUtil {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static <T> T getFromMsgView(MessageView message, Class<T> targetType)
            throws JacksonException {
        Objects.requireNonNull(message, "message must not be null");
        Objects.requireNonNull(targetType, "targetType must not be null");
        ByteBuffer body = message.getBody().asReadOnlyBuffer();
        byte[] bodyBytes = new byte[body.remaining()];
        body.get(bodyBytes);
        return MAPPER.readValue(bodyBytes, targetType);
    }

    public static <T> T getFromJson(String json, Class<T> targetType)
            throws JacksonException {
        Objects.requireNonNull(json, "json must not be null");
        Objects.requireNonNull(targetType, "targetType must not be null");
        return MAPPER.readValue(json, targetType);
    }
}
