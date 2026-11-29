package cl.duoc.pedidos360.productos.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Configuración técnica de Kafka (no de negocio).
 * <p>
 * El productor (KafkaTemplate) lo crea Spring Boot a partir del bloque
 * {@code spring.kafka}
 * del application.yml: brokers, serializers, acks, idempotencia, lotes y
 * timeouts. Aquí solo
 * se activan los nombres de tópicos ({@link TecnomarketKafkaProperties}).
 * <p>
 * Los tópicos NO se declaran en este servicio: los crea y administra
 * Tecnomarket-kafka-admin
 * (los brokers tienen auto.create.topics.enable=false).
 */
@Configuration
@EnableConfigurationProperties(TecnomarketKafkaProperties.class)
public class KafkaMessagingConfig {
}