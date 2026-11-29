package cl.duoc.pedidos360.productos.service;

import cl.duoc.pedidos360.productos.messaging.event.PedidoCreadoEvent;
import cl.duoc.pedidos360.productos.model.PedidoProcesado;
import cl.duoc.pedidos360.productos.model.Producto;
import cl.duoc.pedidos360.productos.repository.PedidoProcesadoRepository;
import cl.duoc.pedidos360.productos.repository.ProductoRepository;
import cl.duoc.pedidos360.productos.service.exception.EventoInvalidoException;
import cl.duoc.pedidos360.productos.service.exception.ProductoAmbiguoException;
import cl.duoc.pedidos360.productos.service.exception.ProductoNoEncontradoException;
import cl.duoc.pedidos360.productos.service.exception.StockInsuficienteException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Lógica de negocio del stock. NO conoce RabbitMQ: recibe un evento ya leído y
 * responde con un resultado o con una excepción. El consumidor
 * ({@code StockConsumer}) traduce eso a ACK, reintento o DLQ.
 * <p>
 * Excepciones:
 * <ul>
 * <li>Subclases de {@code StockNoProcesableException}: errores de negocio, no
 * se
 * reintentan.</li>
 * <li>Cualquier otra (por ejemplo, {@code DataAccessException} si la BD no
 * responde): errores técnicos, se reintentan.</li>
 * </ul>
 */
@Service
public class StockService {

	public enum Resultado {
		/** Se descontó el stock. */
		DESCONTADO,
		/**
		 * El pedido ya se había procesado antes (mensaje duplicado): no se toca el
		 * stock.
		 */
		DUPLICADO
	}

	private final ProductoRepository productos;
	private final PedidoProcesadoRepository procesados;

	public StockService(ProductoRepository productos, PedidoProcesadoRepository procesados) {
		this.productos = productos;
		this.procesados = procesados;
	}

	/**
	 * Descuenta del stock la cantidad del pedido. Todo ocurre en una transacción:
	 * si
	 * algo falla, ni el descuento ni el registro de idempotencia quedan guardados.
	 */
	@Transactional
	public Resultado descontar(PedidoCreadoEvent evento) {
		validar(evento);

		if (procesados.existsById(evento.pedidoId())) {
			return Resultado.DUPLICADO;
		}

		String nombre = evento.producto().trim();
		List<Producto> coincidencias = productos.findByNombreIgnoreCase(nombre);
		if (coincidencias.isEmpty()) {
			throw new ProductoNoEncontradoException(nombre);
		}
		if (coincidencias.size() > 1) {
			throw new ProductoAmbiguoException(nombre, coincidencias.size());
		}

		Producto producto = coincidencias.get(0);
		if (productos.descontarStock(producto.getId(), evento.cantidad()) == 0) {
			throw new StockInsuficienteException(producto.getNombre(), evento.cantidad(), producto.getStock());
		}

		procesados.save(new PedidoProcesado(evento.pedidoId(), producto.getId(), evento.cantidad(),
				LocalDateTime.now()));
		return Resultado.DESCONTADO;
	}

	/**
	 * Stock actual de un producto, buscado por nombre igual que en
	 * {@link #descontar}. Se usa
	 * para informar el stock restante en el evento de Kafka. Vacío si el producto
	 * no existe o
	 * el nombre es ambiguo. Solo lectura: no modifica nada.
	 */
	@Transactional(readOnly = true)
	public Optional<Integer> stockActual(String nombre) {
		if (nombre == null || nombre.isBlank()) {
			return Optional.empty();
		}
		List<Producto> coincidencias = productos.findByNombreIgnoreCase(nombre.trim());
		return coincidencias.size() == 1 ? Optional.of(coincidencias.get(0).getStock()) : Optional.empty();
	}

	private void validar(PedidoCreadoEvent evento) {
		if (evento == null) {
			throw new EventoInvalidoException("mensaje vacío");
		}
		if (evento.pedidoId() == null) {
			throw new EventoInvalidoException("falta pedidoId");
		}
		if (evento.producto() == null || evento.producto().isBlank()) {
			throw new EventoInvalidoException("falta producto");
		}
		if (evento.cantidad() == null || evento.cantidad() < 1) {
			throw new EventoInvalidoException("cantidad debe ser mayor que 0");
		}
	}
}
