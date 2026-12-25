package com.roqhrcl.common.kafka;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.support.ProducerListener;

final class SafeProducerListener implements ProducerListener<Object, Object> {
    @Override
    public void onError(ProducerRecord<Object, Object> record, RecordMetadata metadata, Exception error) {
        LoggerFactory.getLogger(SafeProducerListener.class)
                .warn("KAFKA_SEND_FAILED cause={}", error.getClass().getSimpleName());
    }
}
