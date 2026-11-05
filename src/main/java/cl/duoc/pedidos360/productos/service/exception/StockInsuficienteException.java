package cl.duoc.pedidos360.productos.service.exception;

/** El producto existe, pero no tiene stock suficiente para la cantidad pedida. */
public class StockInsuficienteException extends StockNoProcesableException {

	public StockInsuficienteException(String nombre, int pedido, int disponible) {
		super("Stock insuficiente de '" + nombre + "': se piden " + pedido + " y hay " + disponible);
	}
}
