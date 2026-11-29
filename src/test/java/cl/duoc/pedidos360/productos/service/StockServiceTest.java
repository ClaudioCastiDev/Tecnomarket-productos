package cl.duoc.pedidos360.productos.service;

import cl.duoc.pedidos360.productos.messaging.event.PedidoCreadoEvent;
import cl.duoc.pedidos360.productos.model.Producto;
import cl.duoc.pedidos360.productos.repository.ProductoRepository;
import cl.duoc.pedidos360.productos.service.exception.EventoInvalidoException;
import cl.duoc.pedidos360.productos.service.exception.ProductoAmbiguoException;
import cl.duoc.pedidos360.productos.service.exception.ProductoNoEncontradoException;
import cl.duoc.pedidos360.productos.service.exception.StockInsuficienteException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Prueba el descuento de stock contra una base de datos real (H2 del perfil
 * local).
 * Cada test crea su propio producto con nombre único, para no depender de los
 * demás.
 */
@SpringBootTest
@ActiveProfiles("local")
class StockServiceTest {

	private static final AtomicLong PEDIDO_ID = new AtomicLong(1000);

	@Autowired
	private StockService service;

	@Autowired
	private ProductoRepository productos;

	private Producto crearProducto(String nombre, int stock) {
		return productos.save(new Producto(nombre, 9990, stock));
	}

	private static String nombreUnico() {
		return "Producto " + UUID.randomUUID();
	}

	private static PedidoCreadoEvent pedido(long pedidoId, String producto, int cantidad) {
		return new PedidoCreadoEvent(pedidoId, producto, cantidad, "user-sub", LocalDateTime.now());
	}

	private int stockActual(Producto p) {
		return productos.findById(p.getId()).orElseThrow().getStock();
	}

	@Test
	void descuentaElStock_ignorandoMayusculasYEspacios() {
		String nombre = nombreUnico();
		Producto p = crearProducto(nombre, 10);

		var resultado = service.descontar(pedido(PEDIDO_ID.incrementAndGet(), "  " + nombre.toUpperCase() + " ", 3));

		assertThat(resultado).isEqualTo(StockService.Resultado.DESCONTADO);
		assertThat(stockActual(p)).isEqualTo(7);
	}

	@Test
	void mismoPedidoDosVeces_descuentaUnaSolaVez() {
		Producto p = crearProducto(nombreUnico(), 10);
		PedidoCreadoEvent evento = pedido(PEDIDO_ID.incrementAndGet(), p.getNombre(), 4);

		assertThat(service.descontar(evento)).isEqualTo(StockService.Resultado.DESCONTADO);
		assertThat(service.descontar(evento)).isEqualTo(StockService.Resultado.DUPLICADO);
		assertThat(stockActual(p)).isEqualTo(6);
	}

	@Test
	void productoInexistente_lanzaErrorDeNegocio() {
		assertThatThrownBy(() -> service.descontar(pedido(PEDIDO_ID.incrementAndGet(), nombreUnico(), 1)))
				.isInstanceOf(ProductoNoEncontradoException.class);
	}

	@Test
	void stockInsuficiente_noDescuentaNada() {
		Producto p = crearProducto(nombreUnico(), 2);
		long pedidoId = PEDIDO_ID.incrementAndGet();

		assertThatThrownBy(() -> service.descontar(pedido(pedidoId, p.getNombre(), 5)))
				.isInstanceOf(StockInsuficienteException.class);
		assertThat(stockActual(p)).isEqualTo(2);

		// Como falló, el pedido NO quedó marcado como procesado (la transacción se
		// revirtió):
		// si se reprocesa con una cantidad que alcanza, ahora sí descuenta.
		assertThat(service.descontar(pedido(pedidoId, p.getNombre(), 2)))
				.isEqualTo(StockService.Resultado.DESCONTADO);
		assertThat(stockActual(p)).isZero();
	}

	@Test
	void nombreRepetido_noDescuentaANinguno() {
		String nombre = nombreUnico();
		Producto a = crearProducto(nombre, 10);
		Producto b = crearProducto(nombre, 10);

		assertThatThrownBy(() -> service.descontar(pedido(PEDIDO_ID.incrementAndGet(), nombre, 1)))
				.isInstanceOf(ProductoAmbiguoException.class);
		assertThat(stockActual(a)).isEqualTo(10);
		assertThat(stockActual(b)).isEqualTo(10);
	}

	@Test
	void eventoIncompleto_lanzaEventoInvalido() {
		assertThatThrownBy(() -> service.descontar(new PedidoCreadoEvent(null, "x", 1, "s", null)))
				.isInstanceOf(EventoInvalidoException.class);
		assertThatThrownBy(() -> service.descontar(pedido(PEDIDO_ID.incrementAndGet(), " ", 1)))
				.isInstanceOf(EventoInvalidoException.class);
		assertThatThrownBy(() -> service.descontar(pedido(PEDIDO_ID.incrementAndGet(), "x", 0)))
				.isInstanceOf(EventoInvalidoException.class);
	}

	@Test
	void stockActual_devuelveElStockDespuesDelDescuento() {
		Producto p = crearProducto(nombreUnico(), 10);
		service.descontar(pedido(PEDIDO_ID.incrementAndGet(), p.getNombre(), 3));

		assertThat(service.stockActual("  " + p.getNombre().toLowerCase() + " ")).contains(7);
	}

	@Test
	void stockActual_deProductoInexistente_estaVacio() {
		assertThat(service.stockActual(nombreUnico())).isEmpty();
	}
}
