package cl.duoc.pedidos360.productos.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * Registro de los pedidos cuyo stock ya se descontó (idempotencia).
 * <p>
 * RabbitMQ garantiza entrega "al menos una vez": un mismo mensaje puede llegar dos
 * veces (por ejemplo, si el servicio se cae después de descontar pero antes del ACK).
 * Antes de descontar se revisa esta tabla, y se inserta en la misma transacción que
 * el descuento, así un pedido nunca descuenta stock dos veces.
 */
@Entity
@Table(name = "pedidos_procesados")
public class PedidoProcesado {

	@Id
	@Column(name = "pedido_id")
	private Long pedidoId;

	@Column(name = "producto_id", nullable = false)
	private Long productoId;

	@Column(nullable = false)
	private Integer cantidad;

	@Column(name = "procesado_en", nullable = false)
	private LocalDateTime procesadoEn;

	protected PedidoProcesado() {
		// requerido por JPA
	}

	public PedidoProcesado(Long pedidoId, Long productoId, Integer cantidad, LocalDateTime procesadoEn) {
		this.pedidoId = pedidoId;
		this.productoId = productoId;
		this.cantidad = cantidad;
		this.procesadoEn = procesadoEn;
	}

	public Long getPedidoId() {
		return pedidoId;
	}

	public Long getProductoId() {
		return productoId;
	}

	public Integer getCantidad() {
		return cantidad;
	}

	public LocalDateTime getProcesadoEn() {
		return procesadoEn;
	}
}
