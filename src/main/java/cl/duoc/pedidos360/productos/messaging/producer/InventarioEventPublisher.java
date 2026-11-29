package cl.duoc.pedidos360.productos.messaging.producer;

import cl.duoc.pedidos360.productos.config.TecnomarketKafkaProperties;
import cl.duoc.pedidos360.productos.messaging.event.InventarioEvento;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Productor Kafka del dominio inventario. Es la ÚNICA clase de productos que
 * conoce Kafka:
 * el consumidor de stock solo llama a {@link #publicar}.
 *
 * <h2>Key = producto</h2>
 * Kafka envía todos los mensajes con la misma key a la misma partición, y
 * dentro de una
 * partición el orden se respeta. Usar el producto (normalizado: sin espacios
 * extremos y en
 * minúsculas) garantiza que los cambios de stock de un producto se lean en el
 * orden en que
 * ocurrieron, mientras productos distintos se reparten entre las 3 particiones.
 *
 * <h2>Manejo de errores</h2>
 * El envío es asíncrono: send() devuelve un CompletableFuture y el resultado se
 * registra en el
 * log (partición y offset si se confirmó; el motivo si falló). Un fallo de
 * Kafka NUNCA se
 * propaga: el stock ya se descontó en la base de datos y el ACK de RabbitMQ
 * debe seguir su
 * curso. Con max.block.ms=3000 (application.yml), si Kafka está caído send() no
 * bloquea más
 * de 3 s. Mejora futura: patrón outbox para reenviar los eventos que no se
 * publicaron.
 */
@Component
public class InventarioEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(InventarioEventPublisher.class);

    private final KafkaTemplate<String, InventarioEvento> kafkaTemplate;
    private final String topico;

    public InventarioEventPublisher(KafkaTemplate<String, InventarioEvento> kafkaTemplate,
            TecnomarketKafkaProperties props) {
        this.kafkaTemplate = kafkaTemplate;
        this.topico = props.topics().inventario();
    }

    public void publicar(InventarioEvento evento) {
        String key = key(evento.producto());
        try {
            kafkaTemplate.send(topico, key, evento).whenComplete((resultado, error) -> {
                if (error == null) {
                    RecordMetadata metadata = resultado.getRecordMetadata();
                    log.info("Evento {} publicado en Kafka: topico={} particion={} offset={} pedidoId={} key={}",
                            evento.tipo(), metadata.topic(), metadata.partition(), metadata.offset(),
                            evento.pedidoId(), key);
                } else {
                    log.error("Kafka no confirmó el evento {} del pedido {}: {}", evento.tipo(), evento.pedidoId(),
                            error.getMessage());
                }
            });
        } catch (RuntimeException e) {
            // send() puede fallar de inmediato (por ejemplo, sin brokers tras
            // max.block.ms).
            log.error("No se pudo enviar a Kafka el evento {} del pedido {}: {}", evento.tipo(), evento.pedidoId(),
                    e.getMessage());
        }
    }

    /**
     * " Mouse Inalámbrico " -> "mouse inalámbrico": misma key aunque cambien
     * mayúsculas o espacios.
     */
    static String key(String producto) {
        return producto == null ? null : producto.trim().toLowerCase(Locale.ROOT);
    }
}