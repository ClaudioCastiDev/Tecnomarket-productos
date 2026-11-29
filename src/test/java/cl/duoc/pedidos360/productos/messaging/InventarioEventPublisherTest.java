package cl.duoc.pedidos360.productos.messaging;

import cl.duoc.pedidos360.productos.config.TecnomarketKafkaProperties;
import cl.duoc.pedidos360.productos.messaging.event.InventarioEvento;
import cl.duoc.pedidos360.productos.messaging.event.PedidoCreadoEvent;
import cl.duoc.pedidos360.productos.messaging.producer.InventarioEventPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.time.LocalDateTime;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * El productor publica en el tópico del YAML con key = producto, y nunca
 * propaga un fallo de Kafka.
 */
class InventarioEventPublisherTest {

    private static final String TOPICO = "tecnomarket.inventario.eventos";

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, InventarioEvento> kafkaTemplate = mock(KafkaTemplate.class);

    private final InventarioEventPublisher publisher = new InventarioEventPublisher(kafkaTemplate,
            new TecnomarketKafkaProperties(new TecnomarketKafkaProperties.Topics(TOPICO)));

    private final InventarioEvento evento = InventarioEvento.descontado(
            new PedidoCreadoEvent(7L, "  Mouse Inalámbrico ", 2, "user-sub", LocalDateTime.now()), 38);

    @Test
    void publicaEnElTopicoDeInventarioConElProductoNormalizadoComoKey() {
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(new CompletableFuture<>());

        publisher.publicar(evento);

        verify(kafkaTemplate).send(TOPICO, "mouse inalámbrico", evento);
    }

    @Test
    void siKafkaNoConfirma_noLanzaExcepcion() {
        CompletableFuture<SendResult<String, InventarioEvento>> fallido = CompletableFuture
                .failedFuture(new RuntimeException("sin brokers"));
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(fallido);

        assertThatCode(() -> publisher.publicar(evento)).doesNotThrowAnyException();
    }

    @Test
    void siSendFallaDeInmediato_noLanzaExcepcion() {
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("Timeout esperando metadata (max.block.ms)"));

        assertThatCode(() -> publisher.publicar(evento)).doesNotThrowAnyException();
    }
}