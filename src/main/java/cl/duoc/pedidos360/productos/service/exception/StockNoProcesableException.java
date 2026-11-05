package cl.duoc.pedidos360.productos.service.exception;

/**
 * Error de NEGOCIO al procesar un pedido: reintentar no lo arregla (el producto no
 * existe, no hay stock suficiente, el evento viene incompleto...).
 * El consumidor lo envía directo a la DLQ, sin reintentos.
 */
public abstract class StockNoProcesableException extends RuntimeException {

	protected StockNoProcesableException(String mensaje) {
		super(mensaje);
	}
}
