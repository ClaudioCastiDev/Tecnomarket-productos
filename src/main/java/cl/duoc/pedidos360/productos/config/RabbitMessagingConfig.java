package cl.duoc.pedidos360.productos.config;

import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configuración técnica de mensajería (no de negocio).
 * <ul>
 * <li>Activa {@link TecnomarketRabbitProperties} (nombres desde el YAML).</li>
 * <li>Define el RabbitAdmin que declara la topología al conectarse.</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(TecnomarketRabbitProperties.class)
public class RabbitMessagingConfig {

	/**
	 * Si otro microservicio ya declaró una cola con parámetros distintos, RabbitMQ
	 * rechaza la nueva declaración. Con ignoreDeclarationExceptions el error queda en
	 * el log y el consumidor sigue funcionando con la cola existente, en vez de
	 * impedir que el servicio arranque.
	 */
	@Bean
	RabbitAdmin amqpAdmin(ConnectionFactory connectionFactory) {
		RabbitAdmin admin = new RabbitAdmin(connectionFactory);
		admin.setIgnoreDeclarationExceptions(true);
		return admin;
	}
}
