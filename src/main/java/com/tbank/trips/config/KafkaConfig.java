package com.tbank.trips.config;

import com.tbank.trips.messaging.Topics;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {
    @Bean
    KafkaAdmin.NewTopics topics() {
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name(Topics.FLIGHT).partitions(3).replicas(1).build(),
                TopicBuilder.name(Topics.HOTEL).partitions(3).replicas(1).build(),
                TopicBuilder.name(Topics.INSURANCE).partitions(3).replicas(1).build(),
                TopicBuilder.name(Topics.TRANSFER).partitions(3).replicas(1).build(),
                TopicBuilder.name(Topics.REPLIES).partitions(3).replicas(1).build(),
                TopicBuilder.name(Topics.DLT).partitions(1).replicas(1).build());
    }

    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<String, String> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (rec, ex) -> new TopicPartition(Topics.DLT, -1));
        // optimistic lock и прочие временные ошибки: 5 повторов, потом в DLT
        return new DefaultErrorHandler(recoverer, new FixedBackOff(500L, 5));
    }
}