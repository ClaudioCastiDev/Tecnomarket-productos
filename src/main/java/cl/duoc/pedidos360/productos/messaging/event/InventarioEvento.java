package cl.duoc.pedidos360.productos.messaging.event;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Evento que productos publica en Kafka (tópico de inventario) con el RESULTADO
 * de procesar
 * un pedido. Es el contrato con sus consumidores; viaja como JSON:
 * <ul>
 * <li>pedidos: pasa el pedido a CONFIRMADO o RECHAZADO (usa pedidoId, tipo y
 * detalle).</li>
 * <li>mensajería: analítica de ventas y alertas de stock bajo (usa producto,
 * cantidad y
 * stockRestante).</li>
 * </ul>
 * Por qué cada campo:
 * <ul>
 * <li>eventoId: identificador único, para que los consumidores detecten
 * duplicados.</li>
 * <li>tipo: qué pasó (STOCK_DESCONTADO o STOCK_RECHAZADO).</li>
 * <li>pedidoId: a qué pedido corresponde el resultado.</li>
 * <li>producto y cantidad: qué se pidió (también es la key del mensaje: el
 * producto).</li>
 * <li>stockRestante: stock del producto después de procesar el pedido (null si
 * no se conoce).</li>
 * <li>motivo y detalle: por qué se rechazó (null si se descontó). motivo es un
 * código para
 * la lógica; detalle es el texto para mostrar.</li>
 * <li>fecha: cuándo ocurrió.</li>
 * </ul>
 * Si se cambian los campos, hay que cambiarlos también en los consumidores.
 */
public record InventarioEvento(
        String eventoId,
        Tipo tipo,
        Long pedidoId,
        String producto,
        Integer cantidad,
        Integer stockRestante,
        Motivo motivo,
        String detalle,
        LocalDateTime fecha) {

    public enum Tipo {
        STOCK_DESCONTADO,
        STOCK_RECHAZADO
    }

    /** Causa de un rechazo (errores de negocio de StockService). */
    public enum Motivo {
        STOCK_INSUFICIENTE,
        PRODUCTO_NO_ENCONTRADO,
        PRODUCTO_AMBIGUO
    }

    public static InventarioEvento descontado(PedidoCreadoEvent pedido, Integer stockRestante) {
        return new InventarioEvento(UUID.randomUUID().toString(), Tipo.STOCK_DESCONTADO, pedido.pedidoId(),
                pedido.producto(), pedido.cantidad(), stockRestante, null, null, LocalDateTime.now());
    }

    public static InventarioEvento rechazado(PedidoCreadoEvent pedido, Motivo motivo, String detalle) {
        return new InventarioEvento(UUID.randomUUID().toString(), Tipo.STOCK_RECHAZADO, pedido.pedidoId(),
                pedido.producto(), pedido.cantidad(), null, motivo, detalle, LocalDateTime.now());
    }
}