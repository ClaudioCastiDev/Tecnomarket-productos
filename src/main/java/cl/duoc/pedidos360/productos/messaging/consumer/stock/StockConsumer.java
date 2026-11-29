package cl.duoc.pedidos360.productos.messaging.consumer.stock;

import cl.duoc.pedidos360.productos.config.TecnomarketRabbitProperties;
import cl.duoc.pedidos360.productos.messaging.event.InventarioEvento;
import cl.duoc.pedidos360.productos.messaging.event.PedidoCreadoEvent;
import cl.duoc.pedidos360.productos.messaging.producer.InventarioEventPublisher;
import cl.duoc.pedidos360.productos.service.StockService;
import cl.duoc.pedidos360.productos.service.exception.EventoInvalidoException;
import cl.duoc.pedidos360.productos.service.exception.ProductoAmbiguoException;
import cl.duoc.pedidos360.productos.service.exception.ProductoNoEncontradoException;
import cl.duoc.pedidos360.productos.service.exception.StockInsuficienteException;
import cl.duoc.pedidos360.productos.service.exception.StockNoProcesableException;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/**
 * Consumidor del dominio STOCK: escucha la cola de stock y descuenta el
 * inventario por
 * cada pedido creado.
 *
 * <h2>Confirmación manual (ACK) y manejo de errores</h2>
 * El ACK es manual ({@code ackMode = "MANUAL"}): el mensaje solo sale de la
 * cola cuando
 * este método lo decide. Cada mensaje termina en uno de estos caminos:
 *
 * <table>
 * <tr>
 * <th>Situación</th>
 * <th>Tipo de error</th>
 * <th>Acción</th>
 * </tr>
 * <tr>
 * <td>Stock descontado, o pedido ya procesado (duplicado)</td>
 * <td>-</td>
 * <td>{@code basicAck}: el mensaje se elimina de la cola.</td>
 * </tr>
 * <tr>
 * <td>JSON ilegible, producto inexistente, nombre ambiguo, stock
 * insuficiente</td>
 * <td>Negocio (no recuperable)</td>
 * <td>{@code basicNack(requeue=false)}: RabbitMQ lo envía a la DLQ. Reintentar
 * no
 * cambiaría el resultado.</td>
 * </tr>
 * <tr>
 * <td>Base de datos caída u otro error inesperado</td>
 * <td>Técnico (recuperable)</td>
 * <td>Se reintenta: se vuelve a publicar en la misma cola con el encabezado
 * {@value #HEADER_REINTENTOS} incrementado y se confirma el original. Con
 * espera
 * creciente (1 s, 2 s, 3 s). Agotados los reintentos,
 * {@code basicNack(requeue=false)}
 * y va a la DLQ.</td>
 * </tr>
 * </table>
 *
 * Por qué no se usa {@code basicNack(requeue=true)} para reintentar: devuelve
 * el mensaje
 * al inicio de la cola de inmediato y sin contar intentos, lo que genera un
 * bucle
 * infinito si el error persiste.
 *
 * <h2>Resultado publicado en Kafka (tópico de inventario)</h2>
 * Además del ACK/NACK, el resultado del pedido se publica como
 * {@link InventarioEvento} para
 * que pedidos actualice su estado y mensajería haga analítica:
 * <table>
 * <tr>
 * <th>Situación</th>
 * <th>Evento en Kafka</th>
 * </tr>
 * <tr>
 * <td>Stock descontado</td>
 * <td>STOCK_DESCONTADO con el stock restante</td>
 * </tr>
 * <tr>
 * <td>Pedido duplicado</td>
 * <td>STOCK_DESCONTADO otra vez (ver abajo)</td>
 * </tr>
 * <tr>
 * <td>Stock insuficiente, producto inexistente o ambiguo</td>
 * <td>STOCK_RECHAZADO con el
 * motivo</td>
 * </tr>
 * <tr>
 * <td>JSON ilegible o evento sin pedidoId</td>
 * <td>Ninguno: no hay pedido a quien avisar</td>
 * </tr>
 * <tr>
 * <td>Error técnico (reintento)</td>
 * <td>Ninguno: el resultado todavía no se conoce</td>
 * </tr>
 * </table>
 * El duplicado se vuelve a publicar a propósito: si el servicio se cae después
 * de descontar y
 * antes de publicar, RabbitMQ reentrega el mensaje, llega como duplicado y el
 * resultado se
 * publica igual (entrega "al menos una vez"). Pedidos procesa el evento de
 * forma idempotente.
 * <p>
 * La publicación nunca interrumpe el flujo de RabbitMQ: si Kafka falla, se
 * registra en el log
 * y el mensaje se confirma o rechaza igual que siempre.
 * <p>
 * Toda la lógica de negocio está en {@link StockService}; esta clase solo
 * traduce el
 * resultado a operaciones de RabbitMQ y a eventos de Kafka.
 */
@Component
public class StockConsumer {

	/** Encabezado del mensaje que cuenta los reintentos ya hechos. */
	static final String HEADER_REINTENTOS = "x-reintentos";

	private static final Logger log = LoggerFactory.getLogger(StockConsumer.class);

	private final StockService stockService;
	private final RabbitTemplate rabbitTemplate;
	private final JsonMapper jsonMapper;
	private final TecnomarketRabbitProperties props;
	private final InventarioEventPublisher inventarioPublisher;

	public StockConsumer(StockService stockService, RabbitTemplate rabbitTemplate, JsonMapper jsonMapper,
			TecnomarketRabbitProperties props, InventarioEventPublisher inventarioPublisher) {
		this.stockService = stockService;
		this.rabbitTemplate = rabbitTemplate;
		this.jsonMapper = jsonMapper;
		this.props = props;
		this.inventarioPublisher = inventarioPublisher;
	}

	@RabbitListener(id = "stock-consumer", queues = "${tecnomarket.rabbit.queues.stock}", ackMode = "MANUAL")
	public void onPedidoCreado(Message message, Channel channel) throws IOException {
		long tag = message.getMessageProperties().getDeliveryTag();
		String messageId = message.getMessageProperties().getMessageId();
		PedidoCreadoEvent evento = null;

		try {
			evento = leer(message);
			StockService.Resultado resultado = stockService.descontar(evento);
			publicarDescontado(evento);
			channel.basicAck(tag, false);
			log.info("Stock {}: pedidoId={} producto='{}' cantidad={} messageId={}", resultado,
					evento.pedidoId(), evento.producto(), evento.cantidad(), messageId);

		} catch (StockNoProcesableException e) {
			// Error de negocio: no tiene sentido reintentar -> DLQ, y se avisa el rechazo
			// por Kafka.
			publicarRechazo(evento, e);
			channel.basicNack(tag, false, false);
			log.warn("Mensaje enviado a la DLQ (error de negocio): {} messageId={}", e.getMessage(), messageId);

		} catch (RuntimeException e) {
			// Error técnico: puede resolverse solo (ej. la BD vuelve) -> reintento
			// limitado.
			reintentarOEnviarADlq(message, channel, tag, e);
		}
	}

	// ------------------------------------------------------------- Kafka

	private void publicarDescontado(PedidoCreadoEvent evento) {
		try {
			Integer stockRestante = stockService.stockActual(evento.producto()).orElse(null);
			inventarioPublisher.publicar(InventarioEvento.descontado(evento, stockRestante));
		} catch (RuntimeException e) {
			// Ni Kafka ni la consulta del stock deben cambiar el resultado del mensaje de
			// RabbitMQ.
			log.error("No se pudo publicar el resultado del pedido {} en Kafka: {}", evento.pedidoId(), e.getMessage());
		}
	}

	private void publicarRechazo(PedidoCreadoEvent evento, StockNoProcesableException causa) {
		InventarioEvento.Motivo motivo = motivo(causa);
		if (evento == null || evento.pedidoId() == null || motivo == null) {
			return; // JSON ilegible o evento incompleto: no hay un pedido a quien avisar
		}
		try {
			inventarioPublisher.publicar(InventarioEvento.rechazado(evento, motivo, causa.getMessage()));
		} catch (RuntimeException e) {
			log.error("No se pudo publicar el rechazo del pedido {} en Kafka: {}", evento.pedidoId(), e.getMessage());
		}
	}

	/**
	 * Error de negocio -> motivo del evento. null para EventoInvalidoException (no
	 * se publica).
	 */
	private static InventarioEvento.Motivo motivo(StockNoProcesableException causa) {
		if (causa instanceof StockInsuficienteException) {
			return InventarioEvento.Motivo.STOCK_INSUFICIENTE;
		}
		if (causa instanceof ProductoNoEncontradoException) {
			return InventarioEvento.Motivo.PRODUCTO_NO_ENCONTRADO;
		}
		if (causa instanceof ProductoAmbiguoException) {
			return InventarioEvento.Motivo.PRODUCTO_AMBIGUO;
		}
		return null;
	}

	// ---------------------------------------------------------- RabbitMQ

	private PedidoCreadoEvent leer(Message message) {
		try {
			return jsonMapper.readValue(message.getBody(), PedidoCreadoEvent.class);
		} catch (JacksonException e) {
			throw new EventoInvalidoException("el cuerpo no es un PedidoCreadoEvent en JSON");
		}
	}

	private void reintentarOEnviarADlq(Message message, Channel channel, long tag, RuntimeException causa)
			throws IOException {
		MessageProperties propiedades = message.getMessageProperties();
		int intento = reintentosPrevios(propiedades) + 1;
		int maximo = props.reintentos().maximo();

		if (intento > maximo) {
			channel.basicNack(tag, false, false);
			log.error("Mensaje enviado a la DLQ tras {} reintentos: {} messageId={}", maximo,
					causa.getMessage(), propiedades.getMessageId());
			return;
		}

		log.warn("Error técnico, reintento {}/{}: {} messageId={}", intento, maximo, causa.getMessage(),
				propiedades.getMessageId());
		esperar(intento);
		try {
			// Se publica una copia con el contador actualizado al final de la misma cola
			// (exchange por defecto "" + nombre de la cola) y luego se confirma el
			// original.
			propiedades.setHeader(HEADER_REINTENTOS, intento);
			rabbitTemplate.send("", props.queues().stock(), message);
			channel.basicAck(tag, false);
		} catch (RuntimeException errorAlReenviar) {
			// Si ni siquiera se puede reenviar, se devuelve el original a la cola para no
			// perderlo.
			channel.basicNack(tag, false, true);
			log.error("No se pudo reprogramar el reintento, el mensaje vuelve a la cola: {}",
					errorAlReenviar.getMessage());
		}
	}

	private static int reintentosPrevios(MessageProperties propiedades) {
		Object valor = propiedades.getHeaders().get(HEADER_REINTENTOS);
		return valor instanceof Number numero ? numero.intValue() : 0;
	}

	/** Espera creciente: espera-ms x número de intento. */
	private void esperar(int intento) {
		long ms = props.reintentos().esperaMs() * intento;
		if (ms <= 0) {
			return;
		}
		try {
			Thread.sleep(ms);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}