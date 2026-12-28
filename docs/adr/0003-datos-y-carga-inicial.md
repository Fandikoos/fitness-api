# ADR-0003: Un schema por servicio y carga inicial del histórico

- **Estado:** Aceptado
- **Fecha:** 2026-12-28

## Contexto

Todos los datos (usuarios, programas, rutinas, catálogo y sesiones) están en un único schema, `workout_db`, versionado con migraciones de Flyway.

`progress-service` necesita sus propios datos (ADR-0002). Plantea dos problemas:

- **Dónde guardarlos**, en un servidor con memoria limitada compartida por todos los contenedores.
- **Cómo cargar el histórico.** Los eventos (ADR-0001) solo se generan al crear o borrar sesiones a partir de ahora; las sesiones anteriores no llegarían nunca.

## Decisión

### Un schema y un usuario por servicio

Usamos la misma instancia de MySQL, con un schema (`workout_db`, `progress_db`) y un usuario por servicio, con permisos solo sobre el suyo. Cada servicio tiene sus propias migraciones de Flyway.

Ningún servicio lee las tablas de otro: los datos se comparten únicamente mediante eventos.

### Carga inicial desde un endpoint manual

`workout-service` expone un endpoint que escribe en la outbox un evento `CREATED` por cada sesión existente. A partir de ahí siguen el mismo camino que cualquier otro evento.

- Solo puede llamarlo un usuario con rol `ADMIN`.
- Lee las sesiones por lotes, para no cargar todo el histórico en memoria.
- Se puede repetir sin duplicar: el consumidor reemplaza las series de cada `sessionId` (ADR-0004).

La carga **añade y reemplaza, pero no borra**. Si la réplica tiene una sesión que ya no existe en `workout-service`, seguirá ahí. Para reconstruir desde cero hay que vaciar las series y la tabla de control de `progress_db` y volver a llamar al endpoint.

**Borrados durante la carga.** Tanto la carga como el borrado de una sesión bloquean su fila (`SELECT ... FOR UPDATE`) **antes** de escribir en la outbox. Así, el `DELETED` siempre tiene un `eventId` mayor que el `CREATED` de la carga, y la sesión borrada no reaparece en la réplica.

### Backups

Solo se hace copia de `workout_db`: `progress_db` se puede reconstruir con la carga inicial.

Al restaurar un backup, los ids de la outbox retroceden, pero los `lastEventId` de `progress_db` no: los eventos nuevos se descartarían por antiguos, sin ningún error. Por eso, restaurar `workout_db` incluye siempre estos pasos:

1. Parar `workout-service` y `progress-service`.
2. Restaurar `workout_db`.
3. Vaciar la cola, la DLQ y las tablas de datos de `progress_db` (series y control).
4. Arrancar los servicios y lanzar la carga inicial.

Por el mismo motivo, la outbox se limpia con `DELETE`, nunca con `TRUNCATE`, que reinicia el contador de ids.

## Alternativas consideradas

| Alternativa | Por qué se descarta |
|---|---|
| Una instancia de MySQL por servicio | Más aislamiento, pero consume demasiada memoria para este proyecto |
| Un schema compartido | Los servicios quedarían acoplados por las tablas y un cambio en una podría romper al otro |
| Que `progress-service` lea las tablas de `workout_db` | El mismo acoplamiento, aunque cada uno tenga su schema |
| Carga con una migración de Flyway | Tendría que leer de un schema y escribir en otro, rompiendo los permisos |
| Carga automática al arrancar (`ApplicationRunner`) | Se ejecutaría en cada arranque o habría que controlar si ya se hizo |
| Que `progress-service` pida el histórico por REST | Añade un segundo mecanismo de sincronización que mantener |

## Consecuencias

### Positivas

- Cada servicio cambia su modelo sin afectar al otro.
- La carga reutiliza la outbox y el consumidor, sin lógica nueva en `progress-service`.
- Sirve también para reparar la réplica o actualizar nombres de ejercicios.

### Negativas (lo que aceptamos a cambio)

- La instancia de MySQL sigue siendo un punto único de fallo para los dos servicios.
- La carga es un paso manual: si se olvida, el histórico no aparece.
- Borrar una sesión puede esperar un momento si la carga la tiene bloqueada.
- Restaurar un backup tiene más pasos que antes.
- En producción, el schema y el usuario nuevos hay que crearlos a mano: las variables `MYSQL_DATABASE` y `MYSQL_USER` solo actúan cuando el volumen está vacío.

### Pendiente

- Al crear `progress-service`: script que crea `progress_db` y su usuario, para local y producción. La contraseña llega por variable de entorno, no va escrita en el script.
- Al crear el consumidor: añadir los pasos de restauración a `restore.sh` y al runbook.
