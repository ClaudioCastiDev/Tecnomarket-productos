package cl.duoc.pedidos360.productos.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topología de RabbitMQ del caso de uso "descontar stock".
 *
 * <pre>
 * pedidos ──(pedido.stock)──> [tecnomarket.pedidos.direct] ──> q.stock ──> StockConsumer
 *                                                                │ nack / reintentos agotados
 *                                                                v
 *                                     [tecnomarket.dlx] ──(q.stock.dlq)──> q.stock.dlq
 * </pre>
 *
 * Es el mismo subconjunto que declara Tecnomarket-mensajeria, con los mismos parámetros,
 * así que RabbitMQ acepta la declaración repetida y no importa qué servicio arranque
 * primero. Los nombres vienen de {@link TecnomarketRabbitProperties}.
 */
@Configuration
public class RabbitTopologyConfig {

	/** Exchange DIRECT de pedidos: la routing key pedido.stock llega solo a q.stock. */
	@Bean
	DirectExchange pedidosExchange(TecnomarketRabbitProperties props) {
		return ExchangeBuilder.directExchange(props.exchanges().pedidos()).durable(true).build();
	}

	/** Dead letter exchange (direct): recibe los mensajes que el consumidor rechaza. */
	@Bean
	DirectExchange deadLetterExchange(TecnomarketRabbitProperties props) {
		return ExchangeBuilder.directExchange(props.exchanges().dlx()).durable(true).build();
	}

	/**
	 * Cola principal de stock. Si un mensaje se rechaza sin reencolar (basicNack con
	 * requeue=false), RabbitMQ lo reenvía al DLX con el nombre de la DLQ como routing key.
	 */
	@Bean
	Queue stockQueue(TecnomarketRabbitProperties props) {
		return QueueBuilder.durable(props.queues().stock())
				.deadLetterExchange(props.exchanges().dlx())
				.deadLetterRoutingKey(props.dlqs().stock())
				.build();
	}

	/** DLQ de stock: guarda los mensajes fallidos para revisarlos o reprocesarlos a mano. */
	@Bean
	Queue stockDeadLetterQueue(TecnomarketRabbitProperties props) {
		return QueueBuilder.durable(props.dlqs().stock()).build();
	}

	@Bean
	Binding stockBinding(Queue stockQueue, DirectExchange pedidosExchange, TecnomarketRabbitProperties props) {
		return BindingBuilder.bind(stockQueue).to(pedidosExchange).with(props.routingKeys().stock());
	}

	@Bean
	Binding stockDeadLetterBinding(Queue stockDeadLetterQueue, DirectExchange deadLetterExchange,
			TecnomarketRabbitProperties props) {
		return BindingBuilder.bind(stockDeadLetterQueue).to(deadLetterExchange).with(props.dlqs().stock());
	}
}
