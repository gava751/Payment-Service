package com.innoboard.paymentservice.integration;

import com.innoboard.paymentservice.event.PaymentCompletedEvent;
import com.innoboard.paymentservice.repository.PaymentRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.ObjectMapper;

import static org.awaitility.Awaitility.await;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
public abstract class IntegrationTestBase {

    private static final String PAYMENT_EVENTS_TOPIC = "payment-events";

    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0");

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.0.0");

    static {
        MONGO.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", () -> MONGO.getReplicaSetUrl("payment_service"));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected MongoTemplate mongoTemplate;

    @Autowired
    protected PaymentRepository paymentRepository;

    @Autowired
    protected ObjectMapper objectMapper;

    public List<PaymentCompletedEvent> consumePaymentCompletedEvents(Predicate<PaymentCompletedEvent> matches) {
        Properties props = new Properties();
        props.put("bootstrap.servers", KAFKA.getBootstrapServers());
        props.put("group.id", "it-consumer-" + UUID.randomUUID());
        props.put("auto.offset.reset", "earliest");
        props.put("enable.auto.commit", "false");
        props.put("key.deserializer", StringDeserializer.class.getName());
        props.put("value.deserializer", StringDeserializer.class.getName());

        List<PaymentCompletedEvent> values = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(PAYMENT_EVENTS_TOPIC));
            await()
                    .atMost(Duration.ofSeconds(45))
                    .pollInterval(Duration.ofMillis(500))
                    .until(() -> {
                        for (ConsumerRecord<String, String> record
                                : consumer.poll(Duration.ofMillis(500)).records(PAYMENT_EVENTS_TOPIC)) {
                            values.add(objectMapper.readValue(record.value(), PaymentCompletedEvent.class));
                        }
                        return values.stream().anyMatch(matches);
                    });
        }
        return values.stream().filter(matches).toList();
    }

    @BeforeEach
    void clearPayments() {
        mongoTemplate.remove(new Query(), "payments");
    }
}
