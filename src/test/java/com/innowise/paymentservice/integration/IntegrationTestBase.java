package com.innowise.paymentservice.integration;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.innowise.paymentservice.event.PaymentCompletedEvent;
import com.innowise.paymentservice.repository.PaymentRepository;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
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

    static final WireMockServer AUTH_SERVICE = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static final WireMockServer RANDOM_API = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    protected static final KeyPair SIGNING_KEY = generateKeyPair();

    private static final String KEY_ID = "payment-service-test-key";
    private static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(15);
    private static final String JWKS_PATH = "/.well-known/jwks.json";

    static {
        MONGO.start();
        KAFKA.start();
        AUTH_SERVICE.start();
        RANDOM_API.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", () -> MONGO.getReplicaSetUrl("payment_service"));
        registry.add("spring.data.mongodb.uri", () -> MONGO.getReplicaSetUrl("payment_service"));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> AUTH_SERVICE.baseUrl() + JWKS_PATH);
        registry.add("app.services.random-number-url", RANDOM_API::baseUrl);
        registry.add("app.recovery.event-resend-delay", () -> "PT1H");
        registry.add("app.recovery.pending-recheck-delay", () -> "PT1H");
        registry.add("app.recovery.pending-stale-duration", () -> "PT1S");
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
        AUTH_SERVICE.resetAll();
        RANDOM_API.resetAll();
        stubJwks();
    }

    protected RequestPostProcessor userToken(long userId) {
        return signedIn("USER", userId, "access", Instant.now().plus(ACCESS_TOKEN_TTL));
    }

    protected RequestPostProcessor adminToken(long userId) {
        return signedIn("ADMIN", userId, "access", Instant.now().plus(ACCESS_TOKEN_TTL));
    }

    protected RequestPostProcessor signedIn(String role, Long userId, String type, Instant expiresAt) {
        String token = signedToken(role, userId, type, expiresAt);
        return request -> {
            request.addHeader("Authorization", "Bearer " + token);
            return request;
        };
    }

    protected static String signedToken(String role, Long userId, String type, Instant expiresAt) {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issueTime(Date.from(expiresAt.minus(ACCESS_TOKEN_TTL)))
                .expirationTime(Date.from(expiresAt));
        if (userId != null) {
            builder.subject(String.valueOf(userId)).claim("user_id", userId);
        }
        if (role != null) {
            builder.claim("role", role);
        }
        if (type != null) {
            builder.claim("type", type);
        }
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(),
                    builder.build());
            jwt.sign(new RSASSASigner(SIGNING_KEY.getPrivate()));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private void stubJwks() {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) SIGNING_KEY.getPublic()).keyID(KEY_ID).build();
        AUTH_SERVICE.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
                        com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo(JWKS_PATH))
                .willReturn(com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"keys\":[" + jwk.toJSONString() + "]}")));
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
