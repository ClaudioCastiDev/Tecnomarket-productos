# TecnoMarket · Microservicio de productos y stock

Microservicio de productos de **TecnoMarket**, una tienda en línea de productos tecnológicos construida con arquitectura de microservicios en AWS. Administra el catálogo con su propia base de datos, **descuenta el stock** de cada pedido que llega por RabbitMQ y **publica el resultado en Kafka** para que pedidos actualice su estado y mensajería calcule la analítica.

Proyecto académico · Desarrollo Cloud Native I

## Repositorios del proyecto

| Componente | Repositorio |
| --- | --- |
| Pedidos | [Tecnomarket-backend](https://github.com/ClaudioCastiDev/Tecnomarket-backend) |
| **Productos y stock** (este repositorio) | [Tecnomarket-productos](https://github.com/ClaudioCastiDev/Tecnomarket-productos) |
| Mensajería y administración de RabbitMQ | [Tecnomarket-mensajeria](https://github.com/ClaudioCastiDev/Tecnomarket-mensajeria) |
| Frontend (Angular) | [Tecnomarket-frontend](https://github.com/ClaudioCastiDev/Tecnomarket-frontend) |
| Clúster Kafka y administración de tópicos | [Tecnomarket-kafka-admin](https://github.com/ClaudioCastiDev/Tecnomarket-kafka-admin) |

## Qué hace este servicio

1. **API del catálogo:** lista, consulta, crea, actualiza y elimina productos (`/api/productos`).
2. **Consumidor de `q.stock` (RabbitMQ):** por cada pedido creado, descuenta el stock del producto pedido.
3. **Productor del tópico `tecnomarket.inventario.eventos` (Kafka):** publica si el stock se descontó o si el pedido se rechazó, y por qué.

```mermaid
flowchart LR
    PED["Pedidos"] -- "pedido.stock" --> EXD["tecnomarket.pedidos.direct"]
    EXD --> QS["q.stock"]
    QS --> PROD["Productos: StockConsumer"]
    PROD --> DB[("Base de datos productos")]
    QS -. "error de negocio / reintentos agotados" .-> DLQ["q.stock.dlq"]
    PROD -- "InventarioEvento (key producto)" --> TI["tecnomarket.inventario.eventos"]
    TI -- "grupo pedidos-estado" --> PED2["Pedidos: CONFIRMADO / RECHAZADO"]
    TI -- "grupo mensajeria-analitica" --> MSG["Mensajería: analítica"]
```

## API

| Método | Ruta | Requisito de acceso | Respuestas |
| --- | --- | --- | --- |
| `GET` | `/api/productos` | Scope `rs-api-productos/productos-read` | 200 |
| `GET` | `/api/productos/{id}` | Scope `rs-api-productos/productos-read` | 200, 404 |
| `POST` | `/api/productos` | Grupo `admin` (rol `ADMIN`) | 201, 400 |
| `PUT` | `/api/productos/{id}` | Grupo `admin` (rol `ADMIN`) | 200, 400, 404 |
| `DELETE` | `/api/productos/{id}` | Grupo `admin` (rol `ADMIN`) | 204, 404 |

## Mensajería con RabbitMQ (consumidor)

Este servicio **consume** la cola `q.stock`, que recibe la routing key `pedido.stock` del exchange direct `tecnomarket.pedidos.direct`. La cola declara el *dead letter exchange* `tecnomarket.dlx`, por lo que un mensaje rechazado termina en `q.stock.dlq`.

El consumidor usa **ACK manual** y `prefetch` 1:

| Situación | Tipo de error | Acción |
| --- | --- | --- |
| Stock descontado o pedido ya procesado (duplicado) | — | ACK |
| JSON ilegible, producto inexistente, nombre ambiguo o stock insuficiente | Negocio (no recuperable) | Directo a la DLQ |
| Base de datos caída u otro error inesperado | Técnico (recuperable) | Hasta 3 reintentos (1, 2 y 3 s); luego a la DLQ |

Los nombres de exchanges, colas y routing keys se definen solo en el bloque `tecnomarket.rabbit` del `application.yml`. El detalle del flujo está en [MENSAJERIA.md](MENSAJERIA.md).

### Consistencia del inventario

- **Idempotencia.** RabbitMQ entrega "al menos una vez"; la tabla de pedidos procesados evita descontar dos veces el mismo pedido.
- **Descuento atómico.** El stock se descuenta con una sola sentencia `UPDATE ... WHERE stock >= cantidad`, lo que impide que compras simultáneas dejen stock negativo.

## Eventos en Kafka (productor)

Con cada pedido procesado, el servicio publica un `InventarioEvento` en el tópico `tecnomarket.inventario.eventos` (3 particiones, 3 réplicas, retención de 24 h; lo crea [Tecnomarket-kafka-admin](https://github.com/ClaudioCastiDev/Tecnomarket-kafka-admin)).

| Situación | Evento |
| --- | --- |
| Stock descontado | `STOCK_DESCONTADO`, con el stock restante |
| Pedido duplicado | `STOCK_DESCONTADO` otra vez (ver abajo) |
| Stock insuficiente, producto inexistente o ambiguo | `STOCK_RECHAZADO`, con el motivo (`STOCK_INSUFICIENTE`, `PRODUCTO_NO_ENCONTRADO`, `PRODUCTO_AMBIGUO`) |
| JSON ilegible o evento sin `pedidoId` | Ninguno: no hay pedido a quien avisar |
| Error técnico en reintento | Ninguno: el resultado todavía no se conoce |

- **Key = nombre del producto en minúsculas.** Todos los eventos de un producto quedan en la misma partición y se leen en orden, así que el último `stockRestante` siempre es el actual.
- **Campos del evento:** `eventoId` (UUID, para descartar duplicados), `tipo`, `pedidoId`, `producto`, `cantidad`, `stockRestante`, `motivo`, `detalle` y `fecha`.
- **Configuración del productor:** `acks=all` con `min.insync.replicas=2` del tópico (el evento queda en al menos 2 brokers), idempotencia activada, compresión `lz4`, lotes de 16 KB y `linger.ms` 5.
- **Kafka nunca bloquea el flujo de stock.** El envío es asíncrono y `max.block.ms` está en 3 s: si Kafka falla, el error queda en el log y el mensaje de RabbitMQ se confirma o rechaza igual.
- **El duplicado se republica a propósito.** Si el servicio cae después de descontar y antes de publicar, RabbitMQ reentrega el pedido, llega como duplicado y el resultado se publica igual. Pedidos aplica el resultado de forma idempotente.

## Seguridad

El servicio es un *resource server* OAuth 2.0 (Spring Security) que valida los tokens emitidos por Amazon Cognito. Como los access tokens de Cognito no incluyen el claim `aud`, se implementó un validador propio que verifica `client_id`, además del emisor, la firma (claves JWKS del user pool) y la vigencia.

- Token ausente, alterado o vencido → **401**.
- Token válido sin el scope o el grupo necesario → **403**.

## Stack

Java 17 · Spring Boot 4.1 · Spring Security (OAuth 2.0 Resource Server) · Spring Data JPA · Spring AMQP · Spring Kafka · MySQL · Maven

## Ejecución local

Requisitos: Java 17, un broker RabbitMQ, el clúster Kafka de [Tecnomarket-kafka-admin](https://github.com/ClaudioCastiDev/Tecnomarket-kafka-admin) y un user pool de Amazon Cognito para validar los tokens.

Con el perfil `local` no se necesita MySQL: usa una base H2 en memoria que se crea en cada arranque y se carga con 3 productos de ejemplo (teclado mecánico, monitor 27 pulgadas y mouse inalámbrico).

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Sin ese perfil, las credenciales de base de datos (`DB_URL`, `DB_USER`, `DB_PASSWORD`), de RabbitMQ (`RABBIT_USER`, `RABBIT_PASS`) y la dirección de Kafka (`KAFKA_BOOTSTRAP_SERVERS`) se leen de variables de entorno (ver `src/main/resources/application.yml`).

## Pruebas

```bash
./mvnw test
```

41 pruebas con JUnit 5, Mockito y Spring Security Test. Cubren las reglas de seguridad (401 y 403), la validación del token de Cognito, la lógica de stock (descuento, duplicados, stock insuficiente, producto inexistente o ambiguo), las decisiones del consumidor de RabbitMQ (ACK, DLQ y reintentos) y la publicación de eventos en Kafka.

Resultado conjunto de los cinco repositorios: 202 pruebas automatizadas, 0 fallos.

## Despliegue

| Componente | Dónde corre |
| --- | --- |
| Pedidos (8081), productos (8082), mensajería (8083) y administración de Kafka (8084) | Instancia **Amazon EC2** (t3.large), como servicios de `systemd` con reinicio automático |
| Bases de datos de pedidos y productos | **Amazon RDS (MySQL)** |
| RabbitMQ (2 nodos en clúster) | **Docker Compose** en la misma EC2; el puerto AMQP no se expone a internet |
| Kafka (3 ZooKeeper + 3 brokers) y Kafka UI | **Docker Compose** en la misma EC2; puertos publicados solo en `127.0.0.1` (Kafka UI se abre con túnel SSH) |
| API Manager | **AWS API Gateway** (HTTP API, stage `test`): 18 rutas, todas con el autorizador JWT de Cognito, y CORS limitado a los orígenes del frontend |
| Frontend | **AWS Amplify Hosting** |
| Identidad (IDaaS) | **Amazon Cognito** |

Rutas de este servicio en el gateway: `GET` y `POST /api/productos`, y `GET`, `PUT` y `DELETE /api/productos/{id}`.

> El proyecto corre en AWS Academy Learner Lab, entorno que detiene los recursos al finalizar cada sesión, por lo que no hay una URL pública permanente.

## Limitaciones conocidas y mejoras propuestas

| Limitación | Mejora propuesta |
| --- | --- |
| La cola `q.stock` es clásica y reside en un solo nodo del clúster. | Migrar a *quorum queues*, replicadas entre nodos. |
| Si Kafka está caído, el resultado del pedido no se publica y el pedido queda `PENDIENTE` (el stock sí se descuenta). | Patrón *transactional outbox*: guardar el evento en la base de datos y publicarlo después. |
| Los eventos tienen el contrato copiado en cada servicio. | Un *schema registry* (Avro o JSON Schema) para versionar el contrato. |
| Los puertos de los servicios están abiertos en el Security Group para que API Gateway llegue a la EC2 (cada servicio igual valida el JWT). | VPC Link de API Gateway hacia un balanceador privado, sin puertos públicos. |
| Credenciales en archivos de entorno de la instancia. | AWS Secrets Manager o Parameter Store. |

## Autor

Claudio Castillo · [GitHub](https://github.com/ClaudioCastiDev) · [LinkedIn](https://www.linkedin.com/in/claudiocastilloh)
