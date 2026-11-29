package cl.duoc.pedidos360.productos.messaging;

import cl.duoc.pedidos360.productos.config.TecnomarketRabbitProperties;
import cl.duoc.pedidos360.productos.messaging.consumer.stock.StockConsumer;
import cl.duoc.pedidos360.productos.messaging.event.InventarioEvento;
import cl.duoc.pedidos360.productos.messaging.event.PedidoCreadoEvent;
import cl.duoc.pedidos360.productos.messaging.producer.InventarioEventPublisher;
import cl.duoc.pedidos360.productos.service.StockService;
import cl.duoc.pedidos360.productos.service.exception.EventoInvalidoException;
import cl.duoc.pedidos360.productos.service.exception.ProductoNoEncontradoException;
import cl.duoc.pedidos360.productos.service.exception.StockInsuficienteException;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Prueba cada camino del ACK manual sin un RabbitMQ real: el canal, el
 * RabbitTemplate y
 * el servicio de stock son mocks, así se verifica exactamente qué operación se
 * envía.
 * El publicador de Kafka también es un mock: se verifica qué evento se publica
 * en cada camino.
 */
class StockConsumerTest {

	private static final long TAG = 42L;
	private static final String COLA = "q.stock";
	private static final int MAX_REINTENTOS = 3;
	private static final String JSON_VALIDO = "{\"pedidoId\":7,\"producto\":\"Notebook\",\"cantidad\":2,\"clienteSub\":\"u\",\"fecha\":\"2026-11-05T10:00:00\"}";

	private final StockService stockService = mock(StockService.class);
	private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
	private final Channel channel = mock(Channel.class);
	private final InventarioEventPublisher publisher = mock(InventarioEventPublisher.class);

	private final StockConsumer consumer = new StockConsumer(stockService, rabbitTemplate,
			JsonMapper.builder().build(),
			new TecnomarketRabbitProperties(
					new TecnomarketRabbitProperties.Exchanges("tecnomarket.pedidos.direct", "tecnomarket.dlx"),
					new TecnomarketRabbitProperties.Queues(COLA),
					new TecnomarketRabbitProperties.Queues("q.stock.dlq"),
					new TecnomarketRabbitProperties.RoutingKeys("pedido.stock"),
					new TecnomarketRabbitProperties.Reintentos(MAX_REINTENTOS, 0)),
			publisher);

	private static Message mensaje(String json, Integer reintentosPrevios) {
		MessageProperties props = new MessageProperties();
		props.setDeliveryTag(TAG);
		props.setMessageId("msg-1");
		if (reintentosPrevios != null) {
			props.setHeader("x-reintentos", reintentosPrevios);
		}
		return new Message(json.getBytes(StandardCharsets.UTF_8), props);
	}

	@Test
	void exito_confirmaConAck() throws Exception {
		when(stockService.descontar(any())).thenReturn(StockService.Resultado.DESCONTADO);

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		verify(stockService).descontar(new PedidoCreadoEvent(7L, "Notebook", 2, "u",
				java.time.LocalDateTime.of(2026, 11, 5, 10, 0)));
		verify(channel).basicAck(TAG, false);
		verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
	}

	@Test
	void duplicado_tambienConfirmaConAck() throws Exception {
		when(stockService.descontar(any())).thenReturn(StockService.Resultado.DUPLICADO);

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		verify(channel).basicAck(TAG, false);
	}

	@Test
	void errorDeNegocio_vaDirectoALaDlqSinReintentar() throws Exception {
		when(stockService.descontar(any())).thenThrow(new ProductoNoEncontradoException("Notebook"));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		verify(channel).basicNack(TAG, false, false);
		verify(rabbitTemplate, never()).send(any(String.class), any(String.class), any(Message.class));
	}

	@Test
	void jsonIlegible_vaALaDlq() throws Exception {
		consumer.onPedidoCreado(mensaje("esto no es json", null), channel);

		verify(stockService, never()).descontar(any());
		verify(channel).basicNack(TAG, false, false);
	}

	@Test
	void errorTecnico_reintentaReenviandoConContadorYConfirmaElOriginal() throws Exception {
		when(stockService.descontar(any())).thenThrow(new DataAccessResourceFailureException("BD caída"));
		Message original = mensaje(JSON_VALIDO, null);

		consumer.onPedidoCreado(original, channel);

		verify(rabbitTemplate).send(eq(""), eq(COLA), any(Message.class));
		assertThat(original.getMessageProperties().<Integer>getHeader("x-reintentos")).isEqualTo(1);
		verify(channel).basicAck(TAG, false);
		verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
	}

	@Test
	void errorTecnico_conReintentosAgotados_vaALaDlq() throws Exception {
		when(stockService.descontar(any())).thenThrow(new DataAccessResourceFailureException("BD caída"));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, MAX_REINTENTOS), channel);

		verify(channel).basicNack(TAG, false, false);
		verify(rabbitTemplate, never()).send(any(String.class), any(String.class), any(Message.class));
	}

	@Test
	void siNoSePuedeReprogramarElReintento_elMensajeVuelveALaCola() throws Exception {
		when(stockService.descontar(any())).thenThrow(new DataAccessResourceFailureException("BD caída"));
		doThrow(new org.springframework.amqp.AmqpConnectException(new java.net.ConnectException("sin broker")))
				.when(rabbitTemplate).send(any(String.class), any(String.class), any(Message.class));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		verify(channel).basicNack(TAG, false, true);
		verify(channel, never()).basicAck(anyLong(), anyBoolean());
	}

	// ------------------------------------------------- Resultado publicado en
	// Kafka

	private InventarioEvento eventoPublicado() {
		ArgumentCaptor<InventarioEvento> captor = ArgumentCaptor.forClass(InventarioEvento.class);
		verify(publisher).publicar(captor.capture());
		return captor.getValue();
	}

	@Test
	void exito_publicaStockDescontadoConElStockRestante() throws Exception {
		when(stockService.descontar(any())).thenReturn(StockService.Resultado.DESCONTADO);
		when(stockService.stockActual("Notebook")).thenReturn(Optional.of(8));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		InventarioEvento evento = eventoPublicado();
		assertThat(evento.tipo()).isEqualTo(InventarioEvento.Tipo.STOCK_DESCONTADO);
		assertThat(evento.pedidoId()).isEqualTo(7L);
		assertThat(evento.producto()).isEqualTo("Notebook");
		assertThat(evento.cantidad()).isEqualTo(2);
		assertThat(evento.stockRestante()).isEqualTo(8);
		assertThat(evento.motivo()).isNull();
		assertThat(evento.eventoId()).isNotBlank();
	}

	@Test
	void duplicado_vuelveAPublicarElResultado() throws Exception {
		when(stockService.descontar(any())).thenReturn(StockService.Resultado.DUPLICADO);
		when(stockService.stockActual(anyString())).thenReturn(Optional.of(8));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		assertThat(eventoPublicado().tipo()).isEqualTo(InventarioEvento.Tipo.STOCK_DESCONTADO);
	}

	@Test
	void productoInexistente_publicaRechazoConSuMotivoYVaALaDlq() throws Exception {
		when(stockService.descontar(any())).thenThrow(new ProductoNoEncontradoException("Notebook"));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		InventarioEvento evento = eventoPublicado();
		assertThat(evento.tipo()).isEqualTo(InventarioEvento.Tipo.STOCK_RECHAZADO);
		assertThat(evento.motivo()).isEqualTo(InventarioEvento.Motivo.PRODUCTO_NO_ENCONTRADO);
		assertThat(evento.detalle()).contains("Notebook");
		verify(channel).basicNack(TAG, false, false);
	}

	@Test
	void stockInsuficiente_publicaRechazoPorStock() throws Exception {
		when(stockService.descontar(any())).thenThrow(new StockInsuficienteException("Notebook", 2, 1));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		assertThat(eventoPublicado().motivo()).isEqualTo(InventarioEvento.Motivo.STOCK_INSUFICIENTE);
	}

	@Test
	void jsonIlegible_noPublicaNadaEnKafka() throws Exception {
		consumer.onPedidoCreado(mensaje("esto no es json", null), channel);

		verify(publisher, never()).publicar(any());
	}

	@Test
	void eventoIncompleto_noPublicaNadaEnKafka() throws Exception {
		when(stockService.descontar(any())).thenThrow(new EventoInvalidoException("falta pedidoId"));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		verify(publisher, never()).publicar(any());
		verify(channel).basicNack(TAG, false, false);
	}

	@Test
	void errorTecnico_noPublicaHastaConocerElResultado() throws Exception {
		when(stockService.descontar(any())).thenThrow(new DataAccessResourceFailureException("BD caída"));

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		verify(publisher, never()).publicar(any());
	}

	@Test
	void siKafkaFalla_elMensajeSeConfirmaIgual() throws Exception {
		when(stockService.descontar(any())).thenReturn(StockService.Resultado.DESCONTADO);
		when(stockService.stockActual(anyString())).thenReturn(Optional.of(8));
		doThrow(new RuntimeException("Kafka caído")).when(publisher).publicar(any());

		consumer.onPedidoCreado(mensaje(JSON_VALIDO, null), channel);

		verify(channel).basicAck(TAG, false);
		verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
		verify(rabbitTemplate, never()).send(any(String.class), any(String.class), any(Message.class));
	}
}
