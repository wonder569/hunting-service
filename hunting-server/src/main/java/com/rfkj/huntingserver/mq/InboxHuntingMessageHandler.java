package com.rfkj.huntingserver.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

/** Default: preserve the exact payload before acknowledging. No business format is assumed. */
public class InboxHuntingMessageHandler implements HuntingMessageHandler {
    private final RocketMqInboxRepo inbox;
    private final RocketMqProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    public InboxHuntingMessageHandler(RocketMqInboxRepo inbox, RocketMqProperties properties) { this.inbox = inbox; this.properties = properties; }
    @Override public void handle(HuntingMessage message) throws Exception {
        String dedupKey = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                mapper.writeValueAsBytes(new String[]{properties.getConsumerGroup(), message.topic(), message.messageId()})));
        if (inbox.existsByDedupKey(dedupKey)) return;
        var entity = new RocketMqInboxMessage();
        entity.setDedupKey(dedupKey); entity.setMessageId(message.messageId());
        entity.setConsumerGroup(properties.getConsumerGroup()); entity.setTopic(message.topic()); entity.setTag(message.tag());
        entity.setMessageKeys(mapper.writeValueAsString(message.keys()));
        entity.setMessageProperties(mapper.writeValueAsString(message.properties()));
        entity.setBody(message.body()); entity.setDeliveryAttempt(message.deliveryAttempt());
        entity.setReceivedAt(Instant.now()); entity.setStatus("RECEIVED");
        try { inbox.saveAndFlush(entity); }
        catch (DataIntegrityViolationException e) {
            // saveAndFlush's repository transaction has already rolled back before this check.
            if (!inbox.existsByDedupKey(dedupKey)) throw e;
        }
    }
}
