package cl.duoc.pedidos360.productos.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Nombres y parámetros de RabbitMQ leídos desde el bloque {@code tecnomarket.rabbit}
 * del application.yml (los mismos nombres que usan pedidos y mensajería). Ningún nombre
 * de exchange, cola o routing key queda escrito a mano en el código. Si falta un valor,
 * la aplicación no arranca (@Validated).
 */
@Validated
@ConfigurationProperties(prefix = "tecnomarket.rabbit")
public record TecnomarketRabbitProperties(
		@Valid @NotNull Exchanges exchanges,
		@Valid @NotNull Queues queues,
		@Valid @NotNull Queues dlqs,
		@Valid @NotNull RoutingKeys routingKeys,
		@Valid @NotNull Reintentos reintentos) {

	/** pedidos: exchange direct donde publica el backend de pedidos. dlx: dead letter exchange. */
	public record Exchanges(@NotBlank String pedidos, @NotBlank String dlx) {
	}

	/** Cola del caso de uso "descontar stock" (se usa también para su DLQ). */
	public record Queues(@NotBlank String stock) {
	}

	public record RoutingKeys(@NotBlank String stock) {
	}

	/** Política de reintento para errores técnicos (recuperables). */
	public record Reintentos(@Min(0) int maximo, @Min(0) long esperaMs) {
	}
}
