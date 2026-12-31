# Hibernate y JPA — Guia practica

Conceptos clave de JPA e Hibernate que usamos en el proyecto, con buenas practicas
y errores comunes. Orientado a entender el "por que", no solo el "como".

---

## Indice

1. [JPA vs Hibernate — que es cada cosa](#jpa-vs-hibernate)
2. [Lazy vs Eager — estrategias de carga](#lazy-vs-eager)
3. [El problema N+1](#problema-n-plus-1)
4. [open-in-view — por que lo desactivamos](#open-in-view)
5. [Dirty checking — por que create usa save() y update no](#dirty-checking)
6. [Buenas practicas con entidades](#buenas-practicas-entidades)
7. [Errores comunes](#errores-comunes)

---

<a id="jpa-vs-hibernate"></a>

## JPA vs Hibernate — que es cada cosa

**JPA (Jakarta Persistence API)** es una **especificacion** — un conjunto de interfaces
y anotaciones que definen COMO deberia funcionar la persistencia en Java. No tiene codigo
ejecutable por si solo. Es como un contrato: "si quieres ser un ORM para Java, implementa
estas interfaces".

**Hibernate** es una **implementacion** de esa especificacion. Es la libreria que realmente
ejecuta el codigo, genera las queries SQL, gestiona la cache, etc.

```
JPA (especificacion)          Hibernate (implementacion)
---------------------         -------------------------
@Entity                  -->  Hibernate lee esta anotacion y mapea la clase a una tabla
EntityManager            -->  Hibernate provee la implementacion real
@OneToMany               -->  Hibernate genera los JOINs necesarios
```

**Analogia:** JPA es como la interfaz `List` en Java — define que metodos debe tener una
lista. Hibernate es como `ArrayList` — la implementacion concreta que usas.

**Por que importa esta distincion:** Si miras los imports de tus entidades, veras que son
de `jakarta.persistence.*` (JPA), no de `org.hibernate.*`. Esto significa que tu codigo
depende de la especificacion, no de la implementacion. En teoria podrias cambiar Hibernate
por otra implementacion (EclipseLink, por ejemplo) sin tocar tus entidades.

En la practica, casi todo el mundo usa Hibernate y rara vez se cambia, pero es buena
practica depender de las interfaces JPA.

---

<a id="lazy-vs-eager"></a>

## Lazy vs Eager — estrategias de carga

Cuando una entidad tiene relaciones (@OneToMany, @ManyToOne, etc.), Hibernate necesita
saber CUANDO cargar los datos relacionados. Tiene dos estrategias:

### FetchType.EAGER — "carga todo de golpe"

```java
@OneToMany(fetch = FetchType.EAGER)
private List<RoutineExerciseEntity> routineExercises;
```

Cuando cargas una Routine, Hibernate SIEMPRE carga tambien todos sus RoutineExercises,
aunque no los necesites. Hace un JOIN o queries adicionales automaticamente.

### FetchType.LAZY — "carga solo cuando lo pidas"

```java
@OneToMany(fetch = FetchType.LAZY)
private List<RoutineExerciseEntity> routineExercises;
```

Cuando cargas una Routine, Hibernate NO carga los RoutineExercises. Solo los carga cuando
accedes a `routine.getRoutineExercises()` por primera vez. Mientras tanto, ese campo contiene
un "proxy" — un objeto falso que Hibernate usa como placeholder.

### Por que LAZY es casi siempre mejor

Imagina que tienes un endpoint `GET /routines` que lista todas las rutinas.
Solo necesitas nombre y dia de la semana — no necesitas los ejercicios.

- **Con EAGER:** Hibernate carga TODAS las rutinas CON todos sus ejercicios CON
  todas sus series. Toneladas de datos que no vas a usar. Queries innecesarias.
- **Con LAZY:** Hibernate solo carga las rutinas. Rapido y ligero.

### Valores por defecto de JPA

| Relacion     | Default  | Por que |
|-------------|----------|---------|
| @OneToMany  | LAZY     | Una entidad puede tener muchos hijos — cargarlos siempre seria peligroso |
| @ManyToMany | LAZY     | Misma razon |
| @ManyToOne  | EAGER    | Es solo un objeto, el "coste" es bajo |
| @OneToOne   | EAGER    | Misma razon |

**Recomendacion:** Pon LAZY en todas las relaciones, incluyendo @ManyToOne y @OneToOne.
Es mas facil cargar datos cuando los necesitas (con JOIN FETCH) que intentar evitar
cargas innecesarias con EAGER.

```java
// Recomendado: forzar LAZY incluso en @ManyToOne
@ManyToOne(fetch = FetchType.LAZY)
@JoinColumn(name = "routine_id")
private RoutineEntity routine;
```

### Cuando EAGER tiene sentido

Casi nunca en la practica. Quizas si SIEMPRE necesitas el dato relacionado en TODOS
los casos de uso, pero incluso asi, un JOIN FETCH explicito es mas claro y controlable.

---

<a id="problema-n-plus-1"></a>

## El problema N+1

Es el error de rendimiento mas comun con Hibernate. Ocurre con relaciones LAZY cuando
accedes a los datos relacionados dentro de un bucle.

### Ejemplo del problema

```java
// 1 query: SELECT * FROM routines
List<RoutineEntity> routines = routineRepository.findAll();

// N queries: por cada rutina, SELECT * FROM routine_exercises WHERE routine_id = ?
for (RoutineEntity routine : routines) {
    System.out.println(routine.getRoutineExercises().size()); // Aqui dispara la query
}
```

Si tienes 50 rutinas, esto genera **51 queries** (1 para rutinas + 50 para ejercicios).
De ahi el nombre "N+1".

### Como solucionarlo: JOIN FETCH

Usas una query JPQL con `JOIN FETCH` para traer todo en una sola query:

```java
// En tu repositorio:
@Query("SELECT r FROM RoutineEntity r JOIN FETCH r.routineExercises")
List<RoutineEntity> findAllWithExercises();
```

Esto genera UN solo `SELECT ... JOIN` que trae rutinas y ejercicios de golpe.

### Como detectarlo

Activa el logging de queries SQL en tu `application.properties`:

```properties
# Muestra las queries SQL que genera Hibernate (solo para desarrollo)
spring.jpa.show-sql=true

# Formato mas legible
spring.jpa.properties.hibernate.format_sql=true

# Estadisticas de Hibernate por sesion (cuenta queries, tiempo, etc.)
spring.jpa.properties.hibernate.generate_statistics=true
logging.level.org.hibernate.stat=debug
# En Hibernate 6 (Spring Boot 3+) las metricas por sesion usan este logger:
logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=debug
```

Si ves muchas queries repetidas con el mismo patron (SELECT de la misma tabla
con distinto WHERE), probablemente tienes un N+1.

**Importante:** Desactiva `show-sql` y las estadisticas en produccion — generan
muchos logs y afectan al rendimiento.

### Medicion real en este proyecto (GET /programs)

Con el arbol completo `Program -> Routine -> RoutineExercise -> ExerciseSet`
y todo en LAZY, `GET /programs` generaba:

| Configuracion | Queries |
|---|---|
| Solo LAZY (sin optimizacion) | 11 |
| Con `default_batch_fetch_size=16` | 5 |

Las 5 queries con batch son:
1. `SELECT * FROM programs`
2. `SELECT * FROM routines WHERE program_id IN (1, 2, ...)`
3. `SELECT * FROM routine_exercises WHERE routine_id IN (1, 2, ...)`
4. `SELECT * FROM exercise_sets WHERE routine_exercise_id IN (1, 2, ...)`
5. `SELECT * FROM exercise_templates WHERE id IN (1, 2, ...)`

### Solucion pragmatica: default_batch_fetch_size

En vez de cargar una coleccion LAZY por ID de uno en uno, Hibernate las agrupa
en un `IN (?, ?, ...)` de hasta N elementos:

```properties
# Agrupar cargas LAZY en batches de hasta 16 IDs (IN clause)
spring.jpa.properties.hibernate.default_batch_fetch_size=16
```

**Ventaja clave:** no cambia el modelo ni el contrato de la API. Es una
optimizacion transparente que se activa con una sola linea de configuracion.

---

<a id="open-in-view"></a>

## open-in-view — por que lo desactivamos

Spring Boot tiene `spring.jpa.open-in-view=true` por defecto. Esto mantiene la
sesion de Hibernate abierta durante TODA la peticion HTTP, incluyendo la fase de
serializacion a JSON.

### Por que es problematico

```
Peticion HTTP
  |
  +-- Controller (sesion abierta)
  |     |
  |     +-- Service (transaccion activa, aqui deberia estar la logica)
  |     |
  |     +-- Serializacion a JSON (sesion abierta, SIN transaccion)
  |           |
  |           +-- Jackson accede a routine.getRoutineExercises()
  |           +-- Hibernate dispara una query AQUI, fuera del service
  |           +-- Esto funciona pero es impredecible y dificil de debuggear
  |
  Respuesta
```

El problema es que las queries se disparan en sitios inesperados (durante la
serializacion JSON), fuera de tu control. Si algo falla, los errores son confusos.

### Nuestra configuracion

```properties
# Desactivado: las queries solo ocurren dentro de @Transactional (en el service)
spring.jpa.open-in-view=false
```

Con open-in-view desactivado, si intentas acceder a una relacion LAZY fuera del
service (por ejemplo, en el controller o durante la serializacion), obtienes un
`LazyInitializationException`. Esto es BUENO — te obliga a cargar los datos
explicitamente en el service, donde tienes control.

La solucion es siempre usar DTOs (como ya hacemos con MapStruct), que convierten
la entidad a un objeto plano DENTRO del service, antes de salir de la transaccion.

---

<a id="dirty-checking"></a>

## Dirty checking — por que create usa save() y update no

En `MeasureServiceImpl`, `create` llama a `save()` pero `update` no, y aun asi los cambios
se guardan. La clave es si Hibernate **conoce** la entidad o no.

### El update paso a paso

```java
@Transactional // en la clase
public MeasureResponse update(Long id, MeasureRequest measureRequest) {
    MeasureEntity measure = findOwnMeasure(id);
    measureValidator.validateAtLeastOneMeasure(measureRequest);
    measureMapper.updateEntity(measureRequest, measure);
    return measureMapper.toResponse(measure);
}
```

| Paso | Que pasa | Objeto en Java | Fila en la BD |
|---|---|---|---|
| 1. El controller llama a `update()` | Spring intercepta la llamada y abre la transaccion ANTES de entrar en el metodo | — | peso=75, cintura=82 |
| 2. `findOwnMeasure(id)` | `SELECT`. La entidad queda **gestionada** y Hibernate guarda una **foto** de sus valores | peso=75, cintura=82 | peso=75, cintura=82 |
| 3. `updateEntity(...)` | Setters de Java normales, sin SQL | peso=74, cintura=null | peso=75, cintura=82 |
| 4. `toResponse(measure)` | Se crea el DTO con los valores nuevos | peso=74, cintura=null | peso=75, cintura=82 |
| 5. El metodo termina | *Flush*: compara la entidad con la foto, ve diferencias y lanza el `UPDATE`. Despues, commit | peso=74, cintura=null | peso=74, cintura=null |

**Hibernate no compara la request con la entidad**: ni sabe que la request existe. Compara
la entidad con la foto que le hizo al cargarla. Si no ha cambiado nada, no lanza ningun `UPDATE`.

Si salta una excepcion por el camino (por ejemplo, el 422 del validador), hay rollback
y no se guarda nada.

### Por que create si necesita save()

En `create` la entidad la construye el mapper: es un objeto Java nuevo que Hibernate no conoce
y del que no tiene foto. `save()` le dice "empieza a gestionar este objeto" y genera el `INSERT`.

| | De donde sale la entidad | Hibernate la vigila | Hace falta `save()` | SQL | Cuando se lanza |
|---|---|---|---|---|---|
| `create` | Objeto nuevo (mapper) | No, hasta el `save()` | Si | `INSERT` | En el propio `save()`: con `GenerationType.IDENTITY` el id lo genera la BD al insertar |
| `update` | `SELECT` del repositorio | Si, desde que se carga | No | `UPDATE` | En el flush, justo antes del commit |

Poner `save()` en el `update` no romperia nada, solo seria redundante.

### Cuidado con @Transactional

- **Sin `@Transactional`**, los cambios del `update` se pierden **sin dar ningun error**: la entidad
  deja de estar gestionada en cuanto termina la consulta y no hay flush que lance el `UPDATE`.
- **Con `@Transactional(readOnly = true)`** tampoco se guardan: Spring desactiva el flush automatico.
  Por eso solo se usa en metodos de lectura (y de paso se ahorra el coste de guardar y comparar fotos).

### Como verlo

Con el perfil `dev` (logs SQL activados), haz un `PUT /measures/{id}`: veras un `SELECT` y despues
un `UPDATE`. Si repites la misma peticion, solo saldra el `SELECT`, porque ya no hay diferencias.

---

<a id="buenas-practicas-entidades"></a>

## Buenas practicas con entidades

### 1. Nunca exponer entidades en el API

```java
// MAL: el controller devuelve la entidad directamente
@GetMapping("/{id}")
public RoutineEntity getById(@PathVariable Long id) { ... }

// BIEN: el controller devuelve un DTO
@GetMapping("/{id}")
public RoutineResponse getById(@PathVariable Long id) { ... }
```

Razones:
- **Seguridad:** puedes exponer campos que no deberias (passwords, ids internos)
- **Acoplamiento:** si cambias la entidad, cambias el API automaticamente
- **Control:** con DTOs eliges exactamente que datos devolver

Nosotros ya lo hacemos con records de Java + MapStruct.

### 2. Equals y hashCode con entidades

Lombok genera `equals()` y `hashCode()` usando todos los campos por defecto.
Con entidades JPA esto puede dar problemas porque el `id` es `null` antes del
primer `save()`.

```java
// CUIDADO con @Data o @EqualsAndHashCode en entidades
// Mejor usar solo @Getter y @Setter, y si necesitas equals/hashCode,
// basarlo en una clave de negocio o solo en el id (con cuidado)
@Getter
@Setter
@Entity
public class RoutineEntity {
    // ...
}
```

### 3. Cascade con cuidado

`CascadeType.ALL` es comodo pero puede ser peligroso si no se entiende bien:

```java
// CascadeType.ALL = las operaciones sobre Routine se propagan a RoutineExercise
// Si guardas una Routine, tambien guarda sus RoutineExercises (bien)
// Si BORRAS una Routine, tambien BORRA todos sus RoutineExercises (puede ser lo que quieres o no)
@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
private List<RoutineExerciseEntity> routineExercises;
```

- **cascade** propaga operaciones (save, delete, etc.) del padre al hijo
- **orphanRemoval** elimina hijos que se quitan de la lista del padre

En nuestro proyecto lo usamos en Program -> Routine -> RoutineExercise -> ExerciseSet (y en el arbol
de WorkoutSession) porque tiene sentido: si borras una rutina, borras sus ejercicios asignados. El
catalogo (ExerciseTemplate) no se borra: se referencia sin cascade. No pongas
`CascadeType.ALL` en todas las relaciones por defecto — piensa si realmente
quieres propagar borrados.

### 4. toString y relaciones

Cuidado con `@ToString` de Lombok en entidades con relaciones:

```java
// MAL: si RoutineEntity.toString() incluye routineExercises,
// y RoutineExerciseEntity.toString() incluye routine,
// tienes un bucle infinito -> StackOverflowError
@ToString
@Entity
public class RoutineEntity {
    @OneToMany
    private List<RoutineExerciseEntity> routineExercises; // toString llama al toString de cada hijo...
}
```

Solucion: excluir las relaciones del toString.

```java
@ToString(exclude = "routineExercises")
```

---

<a id="errores-comunes"></a>

## Errores comunes

### LazyInitializationException

```
org.hibernate.LazyInitializationException: could not initialize proxy - no Session
```

**Que significa:** Intentaste acceder a una relacion LAZY fuera de una transaccion
(la sesion de Hibernate ya se cerro).

**Solucion:** No reabrir la sesion (no uses open-in-view como parche). En su lugar,
carga los datos que necesitas DENTRO del service con JOIN FETCH o inicializando
la coleccion antes de devolver el DTO.

### MultipleBagFetchException

```
org.hibernate.loader.MultipleBagFetchException: cannot simultaneously fetch multiple bags
```

**Que significa:** Intentaste hacer JOIN FETCH (o `@EntityGraph`) de dos o mas
colecciones `List` anidadas en la misma query. Hibernate llama "bag" a una `List`
sin orden garantizado por la BD.

**Por que ocurre — el producto cartesiano:**

Cuando haces JOIN de dos colecciones en una sola query SQL, el resultado es un
producto cartesiano de las filas. Con 1 programa, 2 rutinas, 2 ejercicios por
rutina y 2 series por ejercicio:

```
program_id | routine_id | exercise_id | set_id
    1            1            1            1
    1            1            1            2    <- set duplicado
    1            1            2            1
    1            1            2            2
    1            2            1            1    <- rutina duplicada
    1            2            1            2
    1            2            2            1
    1            2            2            2
```

Con una sola `List` anidada Hibernate puede reconstruir los objetos pese a los
duplicados. Con dos `List` anidadas en la misma query, el numero de filas crece
de forma exponencial y Hibernate no puede determinar de forma segura cuales son
duplicados reales y cuales son filas distintas — por eso lanza la excepcion en
lugar de devolver datos potencialmente corruptos.

**Ejemplo concreto que lo provoca:**

```java
// En ProgramRepository: esto lanza MultipleBagFetchException
@EntityGraph(attributePaths = {
    "routines",                              // List #1
    "routines.routineExercises",             // List #2 anidada en #1
    "routines.routineExercises.sets"         // List #3 anidada en #2
})
List<ProgramEntity> findAll();
```

**Opciones para resolverlo:**

1. **`default_batch_fetch_size`** (la que usamos): mantiene LAZY pero agrupa las
   cargas en `IN (...)`. No requiere cambios en el modelo. Es la solucion mas
   sencilla cuando el numero de queries resultante es aceptable.

2. **Cambiar `List` por `Set`**: Hibernate puede hacer JOIN FETCH de multiples
   `Set` porque los duplicados se eliminan solos. Inconveniente: pierdes el orden
   de insercion y cambias la semantica del modelo.

3. **Queries separadas con JOIN FETCH**: en vez de un solo `@EntityGraph`,
   lanzar queries JPQL separadas (`JOIN FETCH routines`, luego `JOIN FETCH sets`)
   y dejar que Hibernate reconcilie los resultados en memoria.

4. **Refactor del modelo** (decision arquitectonica pendiente en este proyecto):
   eliminar las `List` en el padre y hacer queries explicitas por FK
   (`routineRepository.findByProgramId(id)`). Mas predecible pero requiere
   gestionar cascades manualmente.

### Detached entity passed to persist

```
org.hibernate.PersistentObjectException: detached entity passed to persist
```

**Que significa:** Estas intentando guardar una entidad que ya tiene un id asignado
pero no esta asociada a la sesion actual de Hibernate. Hibernate no sabe si es
nueva o existente.

**Solucion:** Usa `merge()` en vez de `persist()`, o asegurate de que la entidad
viene de un `findById()` dentro de la misma transaccion.

---

## Resumen rapido

| Concepto | Recomendacion |
|----------|--------------|
| Fetch type | LAZY siempre, JOIN FETCH cuando necesites los datos |
| open-in-view | Desactivado (spring.jpa.open-in-view=false) |
| Guardar cambios | Entidad nueva: `save()`. Entidad cargada en la misma transaccion: basta con los setters |
| Entidades en el API | Nunca, siempre usar DTOs |
| CascadeType.ALL | Solo cuando el hijo no tiene sentido sin el padre |
| N+1 | Detectar con show-sql, solucionar con batch_fetch_size o JOIN FETCH |
| MultipleBagFetchException | No hacer @EntityGraph con varias List anidadas — usar batch_fetch_size |
| @ToString en entidades | Excluir relaciones para evitar bucles |
