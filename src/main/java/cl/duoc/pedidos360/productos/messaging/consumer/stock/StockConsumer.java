package cl.duoc.pedidos360.productos.messaging.consumer.stock;

import cl.duoc.pedidos360.productos.config.TecnomarketRabbitProperties;
import cl.duoc.pedidos360.productos.messaging.event.PedidoCreadoEvent;
import cl.duoc.pedidos360.productos.service.StockService;
import cl.duoc.pedidos360.productos.service.exception.EventoInvalidoException;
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
 * Consumidor del dominio STOCK: escucha la cola de stock y descuenta el inventario por
 * cada pedido creado.
 *
 * <h2>Confirmación manual (ACK) y manejo de errores</h2>
 * El ACK es manual ({@code ackMode = "MANUAL"}): el mensaje solo sale de la cola cuando
 * este método lo decide. Cada mensaje termina en uno de estos caminos:
 *
 * <table>
 * <tr><th>Situación</th><th>Tipo de error</th><th>Acción</th></tr>
 * <tr><td>Stock descontado, o pedido ya procesado (duplicado)</td><td>-</td>
 * <td>{@code basicAck}: el mensaje se elimina de la cola.</td></tr>
 * <tr><td>JSON ilegible, producto inexistente, nombre ambiguo, stock insuficiente</td>
 * <td>Negocio (no recuperable)</td>
 * <td>{@code basicNack(requeue=false)}: RabbitMQ lo envía a la DLQ. Reintentar no
 * cambiaría el resultado.</td></tr>
 * <tr><td>Base de datos caída u otro error inesperado</td><td>Técnico (recuperable)</td>
 * <td>Se reintenta: se vuelve a publicar en la misma cola con el encabezado
 * {@value #HEADER_REINTENTOS} incrementado y se confirma el original. Con espera
 * creciente (1 s, 2 s, 3 s). Agotados los reintentos, {@code basicNack(requeue=false)}
 * y va a la DLQ.</td></tr>
 * </table>
 *
 * Por qué no se usa {@code basicNack(requeue=true)} para reintentar: devuelve el mensaje
 * al inicio de la cola de inmediato y sin contar intentos, lo que genera un bucle
 * infinito si el error persiste.
 * <p>
 * Toda la lógica de negocio está en {@link StockService}; esta clase solo traduce el
 * resultado a operaciones de RabbitMQ.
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

	public StockConsumer(StockService stockService, RabbitTemplate rabbitTemplate, JsonMapper jsonMapper,
			TecnomarketRabbitProperties props) {
		this.stockService = stockService;
		this.rabbitTemplate = rabbitTemplate;
		this.jsonMapper = jsonMapper;
		this.props = props;
	}

	@RabbitListener(id = "stock-consumer", queues = "${tecnomarket.rabbit.queues.stock}", ackMode = "MANUAL")
	public void onPedidoCreado(Message message, Channel channel) throws IOException {
		long tag = message.getMessageProperties().getDeliveryTag();
		String messageId = message.getMessageProperties().getMessageId();

		try {
			PedidoCreadoEvent evento = leer(message);
			StockService.Resultado resultado = stockService.descontar(evento);
			channel.basicAck(tag, false);
			log.info("Stock {}: pedidoId={} producto='{}' cantidad={} messageId={}", resultado,
					evento.pedidoId(), evento.producto(), evento.cantidad(), messageId);

		} catch (StockNoProcesableException e) {
			// Error de negocio: no tiene sentido reintentar -> DLQ.
			channel.basicNack(tag, false, false);
			log.warn("Mensaje enviado a la DLQ (error de negocio): {} messageId={}", e.getMessage(), messageId);

		} catch (RuntimeException e) {
			// Error técnico: puede resolverse solo (ej. la BD vuelve) -> reintento limitado.
			reintentarOEnviarADlq(message, channel, tag, e);
		}
	}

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
			// (exchange por defecto "" + nombre de la cola) y luego se confirma el original.
			propiedades.setHeader(HEADER_REINTENTOS, intento);
			rabbitTemplate.send("", props.queues().stock(), message);
			channel.basicAck(tag, false);
		} catch (RuntimeException errorAlReenviar) {
			// Si ni siquiera se puede reenviar, se devuelve el original a la cola para no perderlo.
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
