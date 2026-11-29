package cl.duoc.pedidos360.productos.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Nombres de Kafka leídos desde el bloque {@code tecnomarket.kafka} del
 * application.yml
 * (los mismos que declara Tecnomarket-kafka-admin). Igual que con RabbitMQ,
 * ningún nombre de
 * tópico queda escrito a mano en el código. Si falta, la aplicación no arranca
 * (@Validated).
 */
@Validated
@ConfigurationProperties(prefix = "tecnomarket.kafka")
public record TecnomarketKafkaProperties(@Valid @NotNull Topics topics) {

    /**
     * inventario: tópico donde este servicio publica el resultado del descuento de
     * stock.
     */
    public record Topics(@NotBlank String inventario) {
    }
}