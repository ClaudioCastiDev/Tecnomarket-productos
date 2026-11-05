# Mensajería asíncrona en productos

Productos es **consumidor**. Escucha la cola `q.stock` y, por cada pedido que
publica el microservicio de pedidos (routing key `pedido.stock` en el exchange
direct), descuenta el stock del producto pedido.

```
pedidos ──(pedido.stock)──> [tecnomarket.pedidos.direct] ──> q.stock ──> StockConsumer ──> StockService
                                                               │ nack / reintentos agotados
                                                               v
                                      [tecnomarket.dlx] ──(q.stock.dlq)──> q.stock.dlq
```

## Separación de responsabilidades

| Clase | Responsabilidad |
|---|---|
| `messaging/consumer/stock/StockConsumer` | Solo RabbitMQ: lee el mensaje y decide ACK, reintento o DLQ |
| `service/StockService` | Negocio: valida, busca el producto y descuenta. No conoce RabbitMQ |
| `service/exception/*` | Errores de negocio (no recuperables) |
| `repository/ProductoRepository` | Descuento atómico en SQL (`stock = stock - n` solo si alcanza) |
| `model/PedidoProcesado` | Registro de idempotencia: un pedido descuenta una sola vez |
| `config/RabbitTopologyConfig` | Beans de exchanges, colas y bindings del caso de uso "stock" |
| `config/TecnomarketRabbitProperties` | Nombres leídos desde `application.yml` |

## ACK manual y manejo de errores

| Situación | Tipo | Acción |
|---|---|---|
| Stock descontado | — | `basicAck` |
| Pedido ya procesado (mensaje duplicado) | — | `basicAck` sin tocar el stock |
| JSON ilegible o evento incompleto | Negocio | `basicNack(requeue=false)` → DLQ |
| Producto inexistente | Negocio | `basicNack(requeue=false)` → DLQ |
| Nombre repetido en el catálogo | Negocio | `basicNack(requeue=false)` → DLQ |
| Stock insuficiente | Negocio | `basicNack(requeue=false)` → DLQ |
| BD caída u otro error inesperado | Técnico | Reintento con espera de 1 s, 2 s y 3 s; luego DLQ |

**Cómo se reintenta.** Se publica una copia en la misma cola con el encabezado
`x-reintentos` incrementado y se confirma el original. No se usa
`basicNack(requeue=true)` porque devuelve el mensaje de inmediato y sin contar
intentos: si el error persiste, se forma un bucle infinito.

**Idempotencia.** RabbitMQ entrega "al menos una vez". Si el servicio se cae
después de descontar pero antes del ACK, el mensaje vuelve a llegar. La tabla
`pedidos_procesados` se escribe en la misma transacción que el descuento, así
el segundo intento se reconoce como duplicado.

**Concurrencia.** El descuento es una sola sentencia SQL con la condición
`stock >= cantidad`, así dos pedidos simultáneos nunca dejan el stock negativo.

## Configuración

Todos los nombres están en el bloque `tecnomarket.rabbit` de `application.yml`,
con las mismas claves y valores que en pedidos y mensajería.

| Elemento | Nombre |
|---|---|
| Exchange de pedidos (direct) | `tecnomarket.pedidos.direct` |
| Routing key | `pedido.stock` |
| Cola | `q.stock` |
| Dead letter exchange (direct) | `tecnomarket.dlx` |
| DLQ | `q.stock.dlq` |

Conexión por variables de entorno: `RABBIT_ADDRESSES` (por defecto
`localhost:5672,localhost:5673`), `RABBIT_USER` y `RABBIT_PASS`.

## Probar la DLQ en la demo

1. Crea un pedido de un producto que **no existe** (por ejemplo, "Producto fantasma").
2. En el log de productos aparece `Mensaje enviado a la DLQ (error de negocio)`.
3. En el panel de RabbitMQ (puerto 15672), la cola `q.stock.dlq` muestra 1 mensaje.
   Con *Get messages* se ve el cuerpo y el encabezado `x-death`, con el motivo `rejected`.

## Pruebas

No necesitan RabbitMQ (ver `src/test/resources/application.properties`).

- `StockConsumerTest`: cada camino (ACK, DLQ, reintento, reintentos agotados).
- `StockServiceTest`: descuento real sobre H2, duplicados, stock insuficiente y nombre repetido.
