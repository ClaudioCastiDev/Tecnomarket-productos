package cl.duoc.pedidos360.productos.messaging.event;

import java.time.LocalDateTime;

/**
 * Evento que publica el microservicio de pedidos al crear un pedido (JSON).
 * Es una copia del contrato definido en Tecnomarket-backend: si cambian los campos
 * allá, hay que cambiarlos aquí.
 */
public record PedidoCreadoEvent(
		Long pedidoId,
		String producto,
		Integer cantidad,
		String clienteSub,
		LocalDateTime fecha) {
}
