# ADR-0001: Comunicación asíncrona con RabbitMQ y Transactional Outbox

- **Estado:** Aceptado
- **Fecha:** 2026-12-23

## Contexto

Vamos a añadir `progress-service`, que dibuja la evolución del 1RM estimado por ejercicio y los récords personales. Necesita las series que se registran en `workout-service`, que sigue siendo el dueño de esos datos y la fuente de verdad.

Condicionantes:

- Registrar un entrenamiento no puede depender de que `progress-service` esté disponible.
- Las gráficas admiten unos segundos de retraso.
- Un solo servidor con 12 GB de RAM y pocos usuarios.
- El proyecto es de aprendizaje: interesa practicar mensajería sin añadir más complejidad de la necesaria.

El problema técnico principal es la **doble escritura**: MySQL y el broker no comparten transacción. Si se publica antes del commit y hay rollback, llega una sesión que no existe. Si se publica después y el broker o la aplicación fallan, el evento se pierde sin que nadie se entere.

## Decisión

### 1. Los servicios se comunican con eventos asíncronos

No hay llamadas HTTP entre `workout-service` y `progress-service`. `progress-service` mantiene su propia copia de las series (ADR-0002).

### 2. El broker es RabbitMQ

Con cola **durable** y mensajes **persistentes**: si `progress-service` está caído, los mensajes esperan en la cola.

### 3. Un evento por sesión

| Operación | Cuándo | Contenido |
|---|---|---|
| `CREATED` | Se registra una sesión | La sesión completa |
| `UPDATED` | Se edita una sesión | La sesión completa tal como queda |
| `DELETED` | Se borra una sesión | `sessionId` y `userId` |

Hoy la API solo permite crear y borrar sesiones. `UPDATED` queda definido para cuando exista la edición, y la carga inicial no lo necesita.

Ejemplo de `CREATED` (los nombres exactos se fijan al implementar):

```json
{
  "eventId": 128,
  "operation": "CREATED",
  "sessionId": 50,
  "userId": 7,
  "sessionDate": "2026-12-23",
  "exercises": [
    {
      "exerciseId": 3,
      "exerciseName": "Press banca",
      "sets": [{ "numberSet": 1, "weightKg": 80.00, "reps": 6, "rpe": 8 }]
    }
  ]
}
```

`eventId` es el `id` de la fila de la outbox. Es creciente y permite descartar duplicados y eventos antiguos (ADR-0004). `rpe` puede ser nulo.

### 4. `workout-service` publica mediante Transactional Outbox

El cambio en la sesión y el evento se guardan **en la misma transacción** de MySQL.

Tabla `outbox` (nueva migración de Flyway):

| Columna | Uso |
|---|---|
| `id` | Clave primaria creciente. Es el `eventId` |
| `event_type` | `CREATED`, `UPDATED` o `DELETED` |
| `aggregate_id` | `sessionId`, para depurar |
| `payload` | El evento en JSON |
| `created_at` | Cuándo se generó |
| `published_at` | `NULL` mientras está pendiente |

Un publicador `@Scheduled`, cada 5 segundos:

1. Lee las filas pendientes ordenadas por `id`.
2. Publica cada una con **publisher confirms** y `mandatory = true`.
3. Rellena `published_at` solo si el broker confirma **y** no devuelve el mensaje. `mandatory` hace que un mensaje sin cola de destino se devuelva, pero la confirmación llega igualmente.
4. Si una falla, **para** y reintenta en la siguiente vuelta, para no alterar el orden.

```mermaid
sequenceDiagram
    participant F as Front
    participant W as workout-service
    participant DB as MySQL (schema workout)
    participant R as RabbitMQ
    participant P as progress-service

    F->>W: Registrar sesión
    W->>DB: Transacción: sesión + fila outbox
    W-->>F: 201 Created
    loop Cada 5 s
        W->>DB: Leer pendientes por id
        W->>R: Publicar
        R-->>W: Confirmación
        W->>DB: published_at = ahora
    end
    R->>P: Entregar evento
    P->>P: Actualizar su copia
    P-->>R: ack
```

## Alternativas consideradas

| Alternativa | Por qué se descarta |
|---|---|
| HTTP síncrono | El registro de la sesión dependería de `progress-service`, o habría que programar los reintentos a mano |
| Kafka | Permite releer el histórico, pero consume más memoria y es más complejo para este tamaño |
| Publicar justo después de `save()` | Dentro de `@Transactional` todavía no hay commit: un rollback deja un evento falso |
| `@TransactionalEventListener(AFTER_COMMIT)` | Más sencillo, pero el evento se pierde si el broker o la aplicación fallan tras el commit |

## Consecuencias

### Positivas

- Se puede entrenar y registrar aunque `progress-service` o RabbitMQ estén caídos.
- Ningún evento se pierde entre la base de datos y el broker: queda pendiente hasta que se publica.
- Los dos servicios se pueden desplegar por separado.

### Negativas (lo que aceptamos a cambio)

- **Consistencia eventual:** la gráfica puede ir unos segundos por detrás.
- **Entrega "al menos una vez":** puede haber duplicados y el consumidor tiene que ser idempotente.
- Un contenedor más, una tabla más y un publicador que vigilar.
- El publicador consulta la base de datos aunque no haya nada que enviar.
- El orden solo está garantizado con **una instancia** del publicador.
- RabbitMQ borra los mensajes confirmados: el histórico se carga aparte (ADR-0003).

### Pendiente

- Nombres de exchange, cola y *routing keys*.
- Borrado periódico de las filas ya publicadas.
- Usuario y contraseña de RabbitMQ, sin exponerlo a internet.
- Aviso al usuario cuando haya datos nuevos o un récord: fuera del MVP.
