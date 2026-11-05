package cl.duoc.pedidos360.productos.service.exception;

/** No existe ningún producto con el nombre que trae el pedido. */
public class ProductoNoEncontradoException extends StockNoProcesableException {

	public ProductoNoEncontradoException(String nombre) {
		super("No existe un producto llamado '" + nombre + "'");
	}
}
