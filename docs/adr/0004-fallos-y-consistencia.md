# ADR-0004: Fallos, duplicados y eventos desordenados

- **Estado:** Aceptado
- **Fecha:** 2026-12-28

## Contexto

`workout-service` y `progress-service` se comunican por eventos (ADR-0001). Cualquier pieza puede fallar: uno de los servicios, MySQL o RabbitMQ. Además, un mismo evento puede:

- **Llegar repetido:** si el publicador cae antes de marcar la fila de la outbox como publicada, o si el consumidor guarda los datos y cae antes de enviar el `ack` a RabbitMQ.
- **Llegar desordenado:** por ejemplo, un `CREATED` antiguo que se reinyecta desde la DLQ después de haber procesado el `DELETED` de la misma sesión.

La clave primaria de la outbox impide guardar dos filas iguales, pero no enviar la misma fila dos veces. La protección tiene que estar en el consumidor.

## Decisión

### Qué ve el usuario

| Qué cae | Efecto |
|---|---|
| `progress-service` | Se puede entrenar. La sección de progreso muestra "no disponible" y los eventos esperan en la cola |
| `workout-service` | No se puede registrar. El progreso ya guardado se puede consultar con una sesión iniciada |
| RabbitMQ | Se puede entrenar. Los eventos esperan en la outbox |
| MySQL | No funciona ninguno de los dos |
| Gateway | No hay API: el frontend carga, pero no puede pedir datos |

No habrá una página de mantenimiento global: cada sección avisa de su propio fallo.

Para que esto se cumpla, la caída de una pieza no puede marcar como caídas a las demás:

- `management.health.rabbit.enabled=false` en los dos servicios. Por defecto, Spring incluye RabbitMQ en `/actuator/health`: con el broker caído respondería 503, el contenedor saldría *unhealthy* y los despliegues harían rollback aunque se pueda entrenar.
- En Compose, `workout-service` no lleva `depends_on` de RabbitMQ, ni el gateway de `progress-service`.

### Persistencia de RabbitMQ

Que la cola sea durable y los mensajes persistentes (ADR-0001) no basta si se recrea el contenedor. RabbitMQ necesita además:

- Un **volumen** para `/var/lib/rabbitmq`.
- Un **`hostname` fijo** en Compose: guarda los datos en una carpeta con el nombre del nodo, que sale del hostname. Si cambia, arranca vacío.

Sin esto se perderían eventos que la outbox ya tiene marcados como publicados.

### Reintentos y DLQ

- **Errores temporales** (MySQL no responde): reintentos con espera creciente (de 1 segundo hasta un máximo de 1 minuto) durante unos 5 minutos, para aguantar un reinicio de MySQL. Si se agotan, el evento va a la DLQ. Mientras tanto, los siguientes esperan: también fallarían.
- **Errores permanentes** (JSON mal formado, datos inválidos): a la DLQ sin reintentar, porque volverían a fallar igual.
- Un mensaje rechazado no vuelve a la cola principal, para evitar bucles infinitos.

La DLQ (*Dead Letter Queue*) es una cola aparte donde quedan los mensajes fallidos, para revisarlos y reinyectarlos a mano. En el MVP se consulta desde la consola de administración de RabbitMQ, a la que solo se llega por túnel SSH.

Relanzar la carga inicial (ADR-0003) recupera los `CREATED` y `UPDATED` perdidos, pero **no los `DELETED`**: esos hay que reinyectarlos.

### Duplicados y orden

El consumidor mantiene una tabla de control: `sessionId` → `lastEventId`, donde `eventId` es el id autoincremental de la outbox.

Al recibir un evento:

1. Si `eventId <= lastEventId`, se ignora.
2. Si es mayor, se sustituyen las series de esa sesión (o se borran, si es `DELETED`) y se actualiza `lastEventId`.
3. Los cambios se guardan en una sola transacción y el `ack` se envía después.

**La fila de control no se borra al borrar la sesión.** Si se borrara, un `CREATED` antiguo parecería nuevo y la sesión reaparecería.

## Alternativas consideradas

| Alternativa | Por qué se descarta |
|---|---|
| Reintentar sin límite | Un mensaje erróneo bloquearía la cola y consumiría recursos sin fin |
| Comprobar solo si la sesión existe (`existsById`) | No distingue una sesión nueva de una ya borrada |
| Comparar fechas en vez de ids | Dos eventos pueden tener la misma fecha; el id de la outbox es único y creciente |
| Guardar cada `eventId` procesado | Detecta duplicados, pero no que un evento es más antiguo que otro ya aplicado |

## Consecuencias

### Positivas

- Procesar un evento dos veces deja el mismo resultado (consumidor idempotente).
- Un evento antiguo no pisa datos más nuevos.
- Un mensaje erróneo no detiene a los demás: va directo a la DLQ.

### Negativas (lo que aceptamos a cambio)

- La tabla de control crece con cada sesión, incluidas las borradas.
- Los mensajes de la DLQ no se recuperan solos y, en el MVP, nadie avisa: hay que acordarse de revisarla.
- Un error temporal detiene la cola hasta unos 5 minutos.
- Una caída de MySQL más larga que los reintentos manda eventos válidos a la DLQ.
- La comprobación supone un único consumidor. Con varios en paralelo habría que bloquear la fila de control.

### Pendiente

- Al crear el consumidor: escribir en el runbook cómo revisar la DLQ y reinyectar mensajes.
- Fuera del MVP: aviso automático cuando haya mensajes en la DLQ.
