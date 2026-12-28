# ADR-0002: Crear progress-service como servicio aparte

- **Estado:** Aceptado
- **Fecha:** 2026-12-28

## Contexto

Hoy la aplicación permite registrar sesiones de entrenamiento, pero no ayuda a ver la evolución. Queremos que el usuario pueda ver, por ejercicio, cómo progresa su fuerza y cuáles son sus récords.

`workout-service` ya tiene los datos necesarios, así que la funcionalidad podría ser un módulo más dentro de él. Pesa que el proyecto es de aprendizaje y queremos practicar el diseño y la operación de microservicios.

## Decisión

Creamos `progress-service`, un servicio aparte.

### Alcance del MVP

- Gráfica de 1RM estimado por ejercicio.
- Récords personales.

Quedan fuera la detección automática de estancamiento (el usuario lo interpreta mirando la gráfica) y las notificaciones.

### Frontera y datos

- `workout-service` es dueño de los programas, rutinas, catálogo y sesiones. Es la fuente de verdad.
- `progress-service` guarda una réplica reducida de las series realizadas (*read model*): `userId`, `sessionId`, `sessionDate`, `exerciseId`, nombre del ejercicio, peso, repeticiones y RPE. La recibe por eventos (ADR-0001).

Guardamos las series en bruto, y no el resultado del cálculo, para poder recalcular si cambia la fórmula o se añaden métricas.

### Reglas de cálculo

- **Fórmula de Epley:** `1RM = peso × (1 + reps / 30)`. Con 1 repetición se usa el peso levantado, sin fórmula.
- **Series con 0 repeticiones:** no se tienen en cuenta.
- **Series con 0 kg** (peso corporal): se guardan en la réplica, pero se excluyen del cálculo, porque el 1RM saldría 0. Un ejercicio que solo tenga series así no tiene gráfica ni récord en el MVP.
- **Series largas:** se incluyen, sabiendo que la estimación es menos fiable por encima de unas 10-12 repeticiones.
- **Punto de la gráfica:** por cada sesión y ejercicio, el mayor 1RM estimado de sus series.
- **Récord personal:** el mayor 1RM estimado de un usuario en un ejercicio. No usamos el peso máximo porque ignora las repeticiones.
- Los récords se calculan con una consulta, sin tabla propia: si se borra la sesión del récord, se corrige solo.

### Ejercicios renombrados

Las series se agrupan por `exerciseId`; el nombre solo se muestra, y se usa el de la sesión más reciente. Si se renombra un ejercicio, el nombre nuevo aparece al registrar otra sesión con él o al relanzar la carga inicial (ADR-0003).

## Alternativas consideradas

| Alternativa | Por qué se descarta |
|---|---|
| Módulo dentro de `workout-service` | Era la opción más sencilla; se descarta para aprender microservicios |
| Guardar solo el 1RM calculado | No permite recalcular con otra fórmula o añadir métricas |
| Media de peso y repeticiones por sesión | Las series de calentamiento, que hoy no se distinguen, bajan el resultado |
| Tabla de récords | Habría que mantenerla al día con cada borrado o edición |
| Evento propio para renombrados | Más trabajo para un caso poco frecuente |

## Consecuencias

### Positivas

- Si cae `progress-service`, se puede seguir entrenando y registrando.
- Los dos servicios se despliegan y evolucionan por separado.
- Las consultas de progreso no cargan el modelo de `workout-service`.

### Negativas (lo que aceptamos a cambio)

- Consistencia eventual: la gráfica puede ir unos segundos por detrás.
- Datos duplicados en los dos servicios.
- Más piezas, más memoria y una depuración más difícil.
- Tras un renombrado, se ve el nombre antiguo hasta la siguiente sesión con ese ejercicio o hasta relanzar la carga.
- Los ejercicios con peso corporal (por ejemplo, dominadas sin lastre) se quedan sin gráfica. Con lastre, el 1RM solo refleja el peso añadido.

### Pendiente

- Fuera del MVP: gráfica de repeticiones para los ejercicios con peso corporal. Los datos ya estarán en la réplica.
