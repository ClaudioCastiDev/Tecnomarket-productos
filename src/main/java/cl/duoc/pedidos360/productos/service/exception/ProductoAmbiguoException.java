package cl.duoc.pedidos360.productos.service.exception;

/**
 * Hay más de un producto con el mismo nombre. Como el pedido identifica el producto
 * por nombre, no se puede saber a cuál descontar, así que no se descuenta a ninguno.
 */
public class ProductoAmbiguoException extends StockNoProcesableException {

	public ProductoAmbiguoException(String nombre, int coincidencias) {
		super("Hay " + coincidencias + " productos llamados '" + nombre + "'");
	}
}
