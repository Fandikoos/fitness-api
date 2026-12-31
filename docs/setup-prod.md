# Preparar el backend para producción con Docker

`setup-local.md` explica cómo **desarrollar** en tu PC. Este documento explica cómo dejar
la **imagen Docker del `workout-service`** lista para un servidor real y cómo probarla en local
antes de subirla.

> Tarea de Trello: *"Preparar las imágenes Docker para producción"* (parte backend).

## Índice

0. [Conceptos previos](#0-conceptos-previos)
1. [`.dockerignore`: qué NO entra en el build](#1-dockerignore-qué-no-entra-en-el-build)
2. [Usuario sin privilegios (no root)](#2-usuario-sin-privilegios-no-root)
3. [`HEALTHCHECK` con Actuator](#3-healthcheck-con-actuator)
4. [Memoria de la JVM en contenedores (`MaxRAMPercentage`)](#4-memoria-de-la-jvm-en-contenedores-maxrampercentage)
5. [`application-prod.properties`: solo `health` y Swagger apagado](#5-application-prodproperties-solo-health-y-swagger-apagado)
6. [Bug de zona horaria en `sessionDate`](#6-bug-de-zona-horaria-en-sessiondate)
7. [Probar el stack de producción en local (`compose.prod.yaml`)](#7-probar-el-stack-de-producción-en-local-composeprodyaml)
8. [El stack completo: front + proxy (Caddy)](#8-el-stack-completo-front--proxy-caddy)

---

## 0. Conceptos previos

| Concepto | Analogía | Qué es |
|---|---|---|
| **Imagen** | Una clase | Plantilla de solo lectura: sistema base + Java + tu `app.jar`. Se construye una vez (`docker build`). |
| **Contenedor** | Un objeto (`new`) | Una imagen en ejecución. Puedes tener varios de la misma imagen. |
| **Dockerfile** | La receta | Instrucciones (`FROM`, `COPY`, `RUN`...) para construir la imagen. Cada instrucción crea una **capa** cacheada. |
| **Multi-stage build** | Cocina vs. plato servido | Etapa 1 con Maven+JDK compila; etapa 2 solo con el JRE y el JAR. Las herramientas no viajan a producción. |
| **Contexto de build** | Los ingredientes que llevas a la cocina | La carpeta que le pasas a `docker build` (el `.` del final). Docker la empaqueta y la envía entera al daemon antes de empezar. |

### Cómo es nuestro Dockerfile (punto de partida)

```
┌─────────── Etapa "build" ───────────┐      ┌──────── Etapa final (la imagen) ────────┐
│ maven:3.9-eclipse-temurin-21        │      │ eclipse-temurin:21-jre                  │
│  COPY pom.xml → descargar deps      │      │                                         │
│  COPY src     → mvn package         │ ───▶ │  COPY --from=build app.jar              │
│  (Maven, JDK, código fuente...)     │ JAR  │  ENTRYPOINT java -jar app.jar           │
└─────────────────────────────────────┘      └─────────────────────────────────────────┘
        se descarta al terminar                   es lo único que llega al servidor
```

Funciona, pero estaba pensado para probar en local. Los siguientes pasos lo endurecen.

---

## 1. `.dockerignore`: qué NO entra en el build

### El problema

Al ejecutar `docker build .` desde `workout-service/`, Docker empaqueta **toda la carpeta**
(el contexto) y la envía al daemon. Eso incluye `target/`, `.idea/`... y secretos: las claves de
`keys/` y, si hubiera uno en esa carpeta, el `.env` con tus contraseñas (el de Compose está en la
raíz del repo, fuera del contexto).

```
workout-service/                     docker build .
├── src/            ─┐
├── pom.xml          │──── contexto ────▶  Docker daemon
├── target/          │    (todo lo que     (aquí se ejecuta el Dockerfile)
├── keys/  ⚠️        │     no ignores)
└── .idea/          ─┘
```

**¿Hoy un secreto acaba dentro de la imagen?** No: nuestro Dockerfile solo hace `COPY pom.xml`
y `COPY src`, así que lo demás se envía al daemon pero no se copia a ninguna capa.
El `.dockerignore` es una **red de seguridad**: el día que alguien escriba `COPY . .`
(muy habitual en tutoriales), los secretos se colarían en la imagen y cualquiera que la descargue
podría leerlos con `docker run --rm imagen cat keys/jwt-private.pem`. Además, enviar menos ficheros hace el build más rápido.

### La solución

Fichero `workout-service/.dockerignore`, con la misma sintaxis que `.gitignore`:

| Patrón | Por qué se excluye |
|---|---|
| `.env`, `*.env`, `**/*.pem` | Secretos y claves. **Nunca** en una imagen. |
| `target/` | La imagen compila su propio JAR en la etapa `build`; el de tu PC sobra (y podría estar desactualizado). |
| `.git`, `.idea`, `.vscode`, `.claude` | Metadatos de herramientas, inútiles en producción. |
| `Dockerfile`, `*.md` | Docker no necesita copiarse a sí mismo ni la documentación. |

> `.gitignore` y `.dockerignore` son independientes: que git ignore `.env` **no** impide que
> Docker lo envíe al daemon. Hay que excluirlo en los dos.

### Cómo comprobarlo

```bash
# Desde workout-service/: construye y fíjate en la línea "transferring context"
docker build -t workout-service:test .
#  => [internal] load build context
#  => => transferring context: XX kB     <- debería ser pequeño (solo pom.xml + src)
```

---

## 2. Usuario sin privilegios (no root)

### El problema

Si no dices nada, **el proceso de un contenedor corre como `root`**. El contenedor está aislado
del servidor, pero ese aislamiento no es perfecto. Si alguien encuentra una vulnerabilidad en tu
app o en una librería (como pasó con Log4Shell en 2021) y consigue ejecutar comandos, lo hará
**como root dentro del contenedor**. Desde ahí podría instalar herramientas, modificar `app.jar`
o, si además hay un fallo en Docker, intentar escapar al servidor.

**Analogía:** es como dar a un empleado de la limpieza la llave maestra del edificio en vez de
la llave del cuarto de la limpieza. Si se la roban, el ladrón entra en todas partes.

Es el **principio de mínimo privilegio**: cada proceso tiene solo los permisos que necesita.
Una app Spring Boot solo necesita leer su JAR, abrir el puerto 8080 y escribir en `/tmp`.

### La solución (etapa final del Dockerfile)

```dockerfile
FROM eclipse-temurin:21-jre
WORKDIR /app

RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app

COPY --from=build /app/target/*.jar app.jar

USER app

ENTRYPOINT ["java", "-jar", "app.jar"]
```

| Pieza | Qué hace | Por qué |
|---|---|---|
| `groupadd --system --gid 10001 app` | Crea el grupo `app` | Todo usuario de Linux pertenece a un grupo. |
| `useradd --system` | Usuario "de sistema" | Pensado para servicios, no para personas. |
| `--uid 10001` / `--gid 10001` | Fija el número de usuario y de grupo | Sin él, `useradd` elige el primero libre y podría cambiar con la imagen base. Ver abajo. |
| `--no-create-home` | Sin carpeta `/home/app` | La app no la necesita. |
| `--shell /usr/sbin/nologin` | No puede abrir una sesión | Si alguien intenta "entrar" como `app`, no obtiene una shell. |
| `USER app` | Cambia el usuario para lo que viene después | El `ENTRYPOINT` (el proceso `java`) arranca como `app`. |

**¿Por qué un UID fijo?** Linux no compara nombres de usuario, compara **números**. Al montar un
fichero del servidor en el contenedor (*bind mount*), conserva el UID de su dueño. La clave privada de
los JWT tiene permisos `400` (solo la lee su dueño), así que el proceso solo puede leerla si su UID es
ese mismo número. 10001 queda lejos de los usuarios reales del servidor, que empiezan en 1000: si
coincidiera con uno, esa persona también podría leer la clave.

**¿Por qué `groupadd`/`useradd` y no `adduser`?** Depende de la imagen base. `eclipse-temurin:21-jre`
está basada en **Ubuntu**, que trae `useradd`. Las imágenes **Alpine** usan `addgroup -S` / `adduser -S`.

**¿Por qué `USER` va casi al final?** Las instrucciones del Dockerfile se ejecutan en orden. `RUN groupadd`
necesita ser root para crear usuarios, así que `USER app` va después: es el último cambio
antes de arrancar.

**¿Y los permisos del JAR?** `COPY` deja `app.jar` con dueño `root` y permisos `644` (todos pueden leer,
solo root puede escribir). Es justo lo que queremos: `app` puede ejecutarlo pero **no modificarlo**.
Lo mismo con `/app`: `app` no puede escribir ahí. Si algún día la app necesitara escribir ficheros
(logs a disco, subidas), habría que darle una carpeta propia con `chown`. Hoy no hace falta:
los logs van a la consola y Tomcat usa `/tmp`, donde puede escribir cualquier usuario.

### Cómo comprobarlo

```bash
# Desde workout-service/
docker build -t workout-service:test .

# Ejecuta "whoami" en lugar de la app y elimina el contenedor al terminar
docker run --rm --entrypoint whoami workout-service:test
#  app            <- antes de este cambio decía "root"

docker run --rm --entrypoint id workout-service:test
#  uid=10001(app) gid=10001(app) groups=10001(app)   <- el UID fijado en el Dockerfile
```

Con el stack levantado (paso 7) será `docker exec <contenedor> whoami`.

---

## 3. `HEALTHCHECK` con Actuator

### El problema

Para Docker, un contenedor está `running` mientras el proceso `java` exista. Pero el proceso puede
existir y la app **no funcionar**: se perdió la conexión con MySQL, se quedó sin memoria, todos los
hilos están bloqueados... Docker seguiría diciendo "todo bien".

**Analogía:** es la diferencia entre "la luz de la tienda está encendida" (`running`) y
"hay alguien en el mostrador atendiendo" (`healthy`). El healthcheck es Docker preguntando
cada 30 segundos "¿hay alguien?".

### Las piezas

**1. El endpoint: `/actuator/health`** (Spring Boot Actuator, ya en el `pom.xml`).
Responde `200 {"status":"UP"}` si la app y sus dependencias (la BD, por ejemplo) están bien, y
`503 {"status":"DOWN"}` si algo falla. Es público en `SecurityConfig` (`PUBLIC_PATHS`) porque
Docker pregunta sin token.

**2. La instrucción en el Dockerfile:**

```dockerfile
HEALTHCHECK --interval=30s --timeout=3s --start-period=60s --retries=3 \
  CMD curl -fsS http://localhost:8080/actuator/health || exit 1
```

| Opción | Valor | Significado |
|---|---|---|
| `--interval` | 30s | Cada cuánto pregunta Docker. |
| `--timeout` | 3s | Si no contesta en 3 s, cuenta como fallo (una app colgada no responde). |
| `--start-period` | 60s | Margen de arranque: Spring + conexión a MySQL + Flyway. Los fallos aquí **no cuentan**. |
| `--retries` | 3 | Fallos **seguidos** necesarios para pasar a `unhealthy` (evita falsas alarmas por un pico puntual). |

| Parte del comando | Por qué |
|---|---|
| `curl -f` | Sin `-f`, curl termina "bien" aunque reciba un 503. Con `-f`, un HTTP ≥ 400 es un error. |
| `-sS` | Silencioso (sin barra de progreso), pero mostrando los errores (salen en `docker inspect`). |
| `localhost:8080` | El comando corre **dentro** del contenedor, así que `localhost` es la propia app. |
| `\|\| exit 1` | Docker solo entiende `0` = sano y `1` = no sano. curl devuelve otros códigos (7 = no conecta, 22 = HTTP de error), así que los convertimos en 1. |

**¿Por qué `curl` está disponible?** La imagen `eclipse-temurin:21-jre` ya trae `curl` y `wget`.
Comprobado con:

```bash
docker run --rm --entrypoint sh workout-service:test -c "command -v curl wget"
```

Si se cambiara a una imagen mínima (por ejemplo, *distroless*) habría que instalar curl o mover el healthcheck.

### Los estados

```
 arranque          Spring listo              MySQL cae (3 fallos seguidos)
    │                   │                           │
    ▼                   ▼                           ▼
 starting ──────────▶ healthy ──────────────────▶ unhealthy
 (fallos no cuentan     (curl → 200)               (curl → 503 / timeout)
  durante 60 s)
```

**¿Qué hace Docker con un contenedor `unhealthy`?** Por sí solo, **nada**: solo lo marca. Quien lo usa es:
- **Compose**: `depends_on: condition: service_healthy` espera a que otro servicio esté sano antes
  de arrancar el siguiente (ya lo usamos con MySQL). El proxy del paso 7 lo usará con el API.
- **Tú**: lo ves en `docker ps` y sabes que algo va mal aunque ponga `Up`.
- Orquestadores (Docker Swarm, Kubernetes) sí reinician automáticamente los contenedores no sanos.

### Elegimos el Dockerfile y no el compose

El `healthcheck:` también se puede definir en `compose.yaml`. Lo ponemos en la imagen porque saber
comprobar si la app está sana es una propiedad **de la app**: así funciona igual con `docker run`,
con Compose o en el servidor. Si un compose define `healthcheck:`, sobrescribe el de la imagen.

### Cómo comprobarlo

```bash
# Desde la raíz del repo: levanta MySQL + API (perfil prod)
docker compose --profile app up -d --build

docker ps
#  workout-service-springboot-1   Up 40 seconds (health: starting)
#  workout-service-springboot-1   Up 1 minute   (healthy)          <- un rato después

# Historial de las últimas comprobaciones (código de salida y salida de curl)
docker inspect -f '{{range .State.Health.Log}}{{.ExitCode}} {{.Output}}{{"\n"}}{{end}}' workout-service-springboot-1
```

**Probar el caso malo:** `docker compose stop mysql` → en unos 90 s (3 comprobaciones de 30 s)
el API pasa a `unhealthy` porque Actuator incluye la conexión a la BD en el health.
`docker compose start mysql` → vuelve a `healthy`.

---

## 4. Memoria de la JVM en contenedores (`MaxRAMPercentage`)

### Cómo reparte Java la memoria

El proceso `java` no solo usa el **heap** (donde viven tus objetos: entidades, DTOs, listas...).
También necesita memoria **fuera del heap**:

```
┌──────────────── Memoria del contenedor (ej. 512 MB) ────────────────┐
│ ┌──────────────── Heap (-Xmx) ────────────────┐ ┌── Fuera del heap ──┐│
│ │ objetos de la app, caché de Hibernate...    │ │ metaspace (clases) ││
│ │                                             │ │ pilas de los hilos ││
│ │                                             │ │ code cache (JIT)   ││
│ │                                             │ │ buffers de red/GC  ││
│ └─────────────────────────────────────────────┘ └────────────────────┘│
└───────────────────────────────────────────────────────────────────────┘
```

Si **heap + fuera del heap** supera el límite del contenedor, el kernel de Linux mata el proceso
(*OOM Killer*) **sin avisar**: no hay `OutOfMemoryError` en los logs. El contenedor muere con
código `137` y `docker inspect` muestra `OOMKilled: true`.

### Qué hace Java por defecto (y por qué hay que tocarlo)

Desde Java 10, la JVM **detecta el límite del contenedor** (lo lee de los *cgroups* de Linux).
El problema es el valor por defecto: **`MaxRAMPercentage=25`**, es decir, el heap solo puede usar
**un cuarto** de la memoria. Es un valor pensado para máquinas compartidas con muchos procesos,
pero en un contenedor la app es lo **único** que corre.

Medido con nuestra imagen (`java -XX:+PrintFlagsFinal -version | grep MaxHeapSize`):

| Escenario | Heap máximo | Comentario |
|---|---|---|
| Límite de 512 MB, sin flag | **128 MB** (25 %) | Desperdicia 384 MB; con poca carga ya hay mucho trabajo del GC u `OutOfMemoryError`. |
| Límite de 512 MB, `MaxRAMPercentage=75` | **384 MB** (75 %) | Quedan 128 MB para lo que no es heap. |
| **Sin límite** en el contenedor, sin flag | **~1,9 GB** (25 % de los 7,6 GB del PC) | ⚠️ El porcentaje se calcula sobre la RAM **del servidor**. |

### ¿Por qué 75 % y no 100 %?

Porque el heap no es lo único. Si el heap pudiera ocupar el 100 %, cualquier memoria fuera del
heap haría superar el límite → OOM Killer. El 75 % es el valor más recomendado para servicios
Spring Boot: deja margen suficiente para metaspace (Spring carga muchas clases) y los hilos de Tomcat.

### ⚠️ El flag necesita un límite de memoria en el contenedor

`MaxRAMPercentage` es un porcentaje **de algo**. Si el contenedor no tiene límite, ese "algo" es toda
la RAM del servidor (lo vimos en la tabla: 1,9 GB en un PC de 8 GB). En un servidor con MySQL,
el proxy y el front, la JVM podría quedarse con memoria que necesitan los demás.

El límite se pone **al arrancar el contenedor** (no en la imagen), porque depende del servidor:

```bash
docker run -m 512m ...                 # docker run
```
```yaml
# compose.yaml
services:
  springboot:
    mem_limit: 512m
```

### ¿Por qué un flag en el `ENTRYPOINT` y no en `-Xmx`?

| Opción | Ventaja | Inconveniente |
|---|---|---|
| `-Xmx384m` (valor fijo) | Muy explícito | Si cambias el límite del contenedor, tienes que reconstruir la imagen o se descuadra. |
| `-XX:MaxRAMPercentage=75` | Se adapta solo al límite que le den | Sin límite, se calcula sobre la RAM del host. |

> Alternativa: la variable de entorno `JAVA_TOOL_OPTIONS`, que la JVM lee siempre. Permite cambiar
> el valor desde el compose sin reconstruir la imagen, pero imprime un aviso al arrancar y es menos
> visible. Para este proyecto basta con el `ENTRYPOINT`.

### Cómo comprobarlo

```bash
docker build -t workout-service:test .

# Pregunta a la JVM cuánto heap se asigna con un contenedor limitado a 512 MB
docker run --rm -m 512m --entrypoint java workout-service:test \
  -XX:MaxRAMPercentage=75 -XX:+PrintFlagsFinal -version | grep -E " MaxHeapSize "
#  MaxHeapSize = 402653184   <- 384 MB = 75 % de 512 MB

# Con el stack levantado: memoria usada / límite del contenedor
docker stats --no-stream
```

> Con `--entrypoint java` se sustituye el `ENTRYPOINT` de la imagen, por eso hay que repetir el flag.
> Para ver con qué flags arrancó la app en marcha (la imagen JRE no trae `jcmd`):

```bash
# /proc/1/cmdline es la línea de comandos del proceso 1 del contenedor (la app);
# los argumentos van separados por \0, tr los cambia por espacios
docker exec workout-service-springboot-1 sh -c 'tr "\0" " " < /proc/1/cmdline'
#  java -XX:MaxRAMPercentage=75 -jar app.jar
```

---

## 5. `application-prod.properties`: solo `health` y Swagger apagado

Este paso no toca Docker: es **configuración de Spring** que solo se aplica con el perfil `prod`
(el que activa el compose con `SPRING_PROFILES_ACTIVE=prod`). En `dev` todo sigue igual.

### Actuator: solo `health`

Actuator trae muchos endpoints además de `health`. Algunos son muy peligrosos si quedan públicos:

| Endpoint | Qué revela |
|---|---|
| `/actuator/env` | Variables de entorno y propiedades (URLs de la BD, a veces secretos mal enmascarados). |
| `/actuator/configprops`, `/actuator/beans` | Toda la configuración interna y los beans de la app. |
| `/actuator/heapdump` | Un volcado de la memoria: puede contener tokens y contraseñas en claro. |
| `/actuator/loggers` | Permite **cambiar** el nivel de log en caliente. |

```properties
management.endpoints.web.exposure.include=health
management.endpoint.health.show-details=never
```

- **`exposure.include=health`**: Spring Boot ya expone solo `health` por HTTP **por defecto**, pero lo
  dejamos **explícito**. Si algún día alguien añade `include=*` a `application.properties` para
  depurar en local, el perfil `prod` lo sobrescribe y producción sigue protegida.
- **`show-details=never`**: `health` solo responde `{"status":"UP"}`, sin el detalle de cada
  comprobación (tipo de BD, espacio en disco...). También es el valor por defecto; explícito por lo mismo.

**Defensa en profundidad.** Antes del cambio, `/actuator/env` ya respondía `401` porque `SecurityConfig`
exige un token para todo lo que no está en `PUBLIC_PATHS`. Pero con un token de cualquier usuario
registrado se podría haber llegado a él si estuviera expuesto. Con esta propiedad, el endpoint
directamente **no existe**: son dos capas independientes.

### Swagger apagado

```properties
springdoc.api-docs.enabled=false
springdoc.swagger-ui.enabled=false
```

Swagger UI y `/v3/api-docs` son públicos (están en `PUBLIC_PATHS`). En `dev` es muy cómodo, pero en
Internet es un **mapa completo de la API** (rutas, parámetros, DTOs, roles) para cualquiera que
busque vulnerabilidades. La API sigue funcionando igual: solo desaparece la documentación generada.

> No hace falta quitar las rutas de Swagger de `PUBLIC_PATHS`: con springdoc apagado esas URLs ya
> no tienen nada detrás.

### Resultado (medido con el stack en `prod`)

| URL | Antes | Después |
|---|---|---|
| `/actuator/health` | 200 `{"status":"UP"}` | 200 `{"status":"UP"}` |
| `/actuator/env`, `/actuator/info` | 401 | 401 (y además no existen) |
| `/v3/api-docs` | **200 (la especificación completa)** | 404 "La ruta solicitada no existe" |
| `/swagger-ui.html` | **302 → la interfaz de Swagger** | 404 |

### Cómo comprobarlo

```bash
# Desde la raíz del repo. --force-recreate garantiza que se sustituye el contenedor antiguo
docker compose --profile app up -d --build --force-recreate springboot

curl -i http://localhost:8080/actuator/health   # 200
curl -i http://localhost:8080/v3/api-docs       # 404
```

> **Cuidado al probar:** si consultas justo después de `up --build`, puede responder todavía el
> contenedor **antiguo**. Compara `docker ps` (columna CREATED) con la hora del build.

> **404 y no 500.** Al apagar Swagger salió un bug que ya existía: una URL inexistente caía en el
> catch-all de `GlobalExceptionHandler` y respondía **500** con una traza de error en el log. En
> Internet los bots prueban URLs sin parar (`/wp-admin`, `/.env`...), así que los logs se llenarían
> de falsos errores. Ahora `NoResourceFoundException` tiene su propio handler: 404 con un mensaje fijo.

---

## 6. Bug de zona horaria en `sessionDate`

### El bug

`WorkoutSessionRequest.sessionDate` lleva `@PastOrPresent`: la fecha no puede ser futura.
Pero "futura" respecto a **qué día es hoy**, y eso depende de la zona horaria del reloj.
Por defecto Bean Validation usa el reloj de la JVM, y **los contenedores van en UTC**:

```
                 España (UTC+1)            Servidor (contenedor, UTC)
00:30 del día 10 ─────────────────▶ 23:30 del día 9
El usuario envía  sessionDate = 10      "hoy" = 9 → el 10 es futuro → 400 ❌
```

- Solo falla **en el servidor**: en tu PC la JVM usa la zona de Windows (España).
- Solo durante la **primera hora del día** (dos en verano, UTC+2).
- Es el típico bug que nadie reproduce en local y llega como "a veces no me deja guardar la sesión".

### Las opciones

| | Qué es | A favor | En contra |
|---|---|---|---|
| A. `TZ=Europe/Madrid` | Toda la JVM en hora de España | Una línea | Global e invisible: si alguien arranca la imagen sin la variable, el bug vuelve. Difícil de testear. |
| **B. `ClockProvider`** ✅ | Solo la validación usa la hora de España | Explícito, en el código, **testeable** con un reloj fijo. El servidor sigue en UTC | Una clase más |
| C. Zona del usuario | El front envía su zona | Correcto para cualquier país | Toca front y API en cada petición |

Elegimos la **B**. Los servidores se dejan en UTC (los logs y timestamps de varias máquinas se
pueden comparar sin conversiones), y la zona "de negocio" se aplica solo donde importa.

### La solución

**`config/ClockConfig.java`:**

```java
@Bean
public Clock clock() {
    return Clock.systemUTC();                      // fuente de tiempo, sustituible en tests
}

@Bean
public ValidationConfigurationCustomizer clockProviderCustomizer(
        Clock clock, @Value("${app.time-zone}") ZoneId zone) {
    return configuration -> configuration.clockProvider(() -> clock.withZone(zone));
}
```

**`application.properties`:** `app.time-zone=Europe/Madrid`

| Pieza | Qué es |
|---|---|
| `Clock` | Clase de `java.time` que representa "el reloj": un instante + una zona. `Clock.fixed(...)` congela el tiempo, ideal para tests. |
| `ClockProvider` | Interfaz de Jakarta Bean Validation: le dice a `@Past`, `@PastOrPresent`, `@Future`... qué reloj usar para saber qué es "ahora". |
| `clock.withZone(zone)` | **El mismo instante** visto desde otra zona: 23:30 UTC del día 9 = 00:30 del día 10 en España. |
| `ValidationConfigurationCustomizer` | Gancho de Spring Boot para configurar el `Validator` que crea él mismo (el que usa `@Valid`), sin reemplazarlo entero. |

**¿Por qué un bean `Clock` y no `Instant.now()`?** Es inyección de dependencias aplicada al tiempo:
si el código pide la hora a un bean, el test puede darle una hora falsa (`Clock.fixed`) y reproducir
cualquier momento, como las 23:30 UTC del bug, sin esperar a medianoche.

### Los tests (primero rojo, luego verde)

1. **🔴 Reproducir el bug** (`ClockConfigTest`): Validator con un reloj fijo en `2026-12-09T23:30Z` (UTC,
   como el contenedor) y sesión del día 10 → **falla** con "La fecha de la sesión no puede ser futura".
2. **🟢 Arreglo:** el mismo escenario aplicando el customizer de `ClockConfig` → se acepta. Además:
   el día 11 se sigue rechazando (el arreglo no abre la puerta a fechas futuras) y el 9 se acepta.
3. **Cableado** (`ClockConfigIntegrationTest`): con el contexto de Spring real, el `Validator` que usa
   `@Valid` lleva nuestro reloj. Usa el año 2099 a propósito: con fechas de hoy, el test pasaría
   por casualidad aunque el cableado fallara.

### Limitación conocida: usuarios de otros países

La zona es **una sola** para todos. Con `Europe/Madrid`:

| Usuario | ¿Le afecta? |
|---|---|
| Península y Baleares | ✅ Arreglado |
| Canarias, Portugal, América (por **detrás** de Madrid) | ✅ Sin problema: su "hoy" nunca va por delante del de Madrid |
| Asia, Oceanía (por **delante**) | ❌ El bug sigue: a primera hora de su día, Madrid aún está en el día anterior |

Si algún día hay usuarios por delante de España, la solución es la **opción C**: el front envía su
zona (p. ej. cabecera `X-Time-Zone: Asia/Tokyo`) y se valida con ella. Cambiar `app.time-zone` no
basta: es una única zona para todos.

---

## 7. Probar el stack de producción en local (`compose.prod.yaml`)

### Por qué un compose aparte

`compose.yaml` es para **desarrollar**: MySQL en el 3307 para conectarte desde IntelliJ, sin datos
persistentes, todo cómodo. `compose.prod.yaml` es **el que corre en el servidor**: probarlo
en tu PC primero permite depurar los fallos aquí, no por SSH.

| | `compose.yaml` (dev) | `compose.prod.yaml` |
|---|---|---|
| Nombre de proyecto | `workout-service` (`name:`) | `workout-prod` (`name:`) → contenedores, red y volúmenes separados |
| Imagen de MySQL | `mysql:latest` | `mysql:8.4` (fijada: la BD no cambia de versión sola) |
| Datos de MySQL | Se pierden con `down` | Volumen `mysql-data`: sobreviven a `down` y a actualizar imágenes |
| Puerto de MySQL | `3307` publicado | **No publicado**: solo lo ve el API por la red interna |
| Usuario de BD de la app | `root` | `workout`, con permisos **solo** sobre `workout_db` |
| Puerto del API | `8080` | **No publicado**: solo se llega a través de Caddy (§ 8) |
| Front y proxy | No (el front va con `ng serve`) | `web` (Nginx) y `caddy` en `80`/`443` (§ 8) |
| Memoria | Sin límite | `mem_limit` (API 768 MB → heap ~576 MB; MySQL 1 GB) |
| Reinicio | No | `restart: unless-stopped` |
| Variables que faltan | Se queda vacío | `${VAR:?mensaje}` → Compose **no arranca** y dice cuál falta |

### Conceptos nuevos

- **Volumen con nombre** (`mysql-data:/var/lib/mysql`): una carpeta que gestiona Docker, **fuera** del
  contenedor. El contenedor es desechable (se borra con `down`, se recrea con cada imagen nueva);
  el volumen no. Analogía: el contenedor es el portátil de la empresa, el volumen es el disco
  externo con tus ficheros. Solo se borra con `docker compose down -v` (**cuidado: borra la BD**).
- **Red interna y DNS de Compose**: Compose crea una red privada donde cada servicio se llama por su
  nombre. Por eso el API usa `jdbc:mysql://mysql:3306/...`: `mysql` es el nombre del servicio, no un host de Internet.
- **`ports` y el firewall**: Docker escribe sus propias reglas de red y **se salta `ufw`**. Un
  `"8080:8080"` en el servidor abriría el API a Internet aunque el firewall diga lo contrario. Con
  `127.0.0.1:8080:8080` solo es accesible desde la máquina; hacia fuera lo expondrá el proxy (Caddy).
- **`MYSQL_USER` / `MYSQL_PASSWORD`**: la imagen oficial de MySQL crea ese usuario la **primera vez**
  (con el volumen vacío) y le da todos los permisos sobre `MYSQL_DATABASE`. Si cambias la contraseña
  en el `.env` después, **no se actualiza sola**: el volumen ya está inicializado.
- **`restart: unless-stopped`**: si la app muere o el servidor se reinicia, Docker la vuelve a
  arrancar, salvo que la hayas parado tú con `stop`. Ojo: **no** reinicia un contenedor `unhealthy`
  (eso solo lo hace un orquestador); solo uno cuyo proceso ha terminado.
- **Healthcheck de MySQL por `127.0.0.1`**: en el primer arranque MySQL levanta un servidor temporal
  **sin red** para crear la BD y el usuario. Por socket (`localhost`) respondería "vivo" demasiado
  pronto y el API intentaría conectarse a medias; por TCP (`127.0.0.1`) solo responde el servidor definitivo.

### Variables (`.env`)

Compose lee el `.env` de la carpeta del compose: la raíz del repo. Plantilla versionada en `.env.example`:

| Variable | Para qué |
|---|---|
| `MYSQL_ROOT_PASSWORD` | Contraseña de root de MySQL (la app no la usa) |
| `WORKOUT_DB_PASSWORD` | Contraseña del usuario `workout` (la que usa la app) |
| `JWT_SECRET` | Ya no firma los tokens; se mantiene para el rollback a versiones sin RS256 (`openssl rand -base64 32`) |
| `INVITE_CODE` | Código que exige el registro (`openssl rand -base64 12`; ver `spring-security.md` § 12) |
| `JWT_KEYS_DIR` | Carpeta con las claves RSA de los JWT (`./workout-service/keys` en el PC; ver abajo) |
| `CORS_ORIGIN` | Opcional (por defecto `http://localhost:4200`) |

### Claves RSA de desarrollo

Las usa la app para firmar y validar los tokens (ADR-0005), también con `./mvnw spring-boot:run`. Se generan
una vez **antes** de levantar el stack y no se suben a git (`*.pem` en el `.gitignore`):

```bash
# Desde workout-service/
mkdir -p keys
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out keys/jwt-private.pem   # privada: firma
openssl pkey -in keys/jwt-private.pem -pubout -out keys/jwt-public.pem                   # pública: solo valida
head -n 1 keys/jwt-private.pem   # -----BEGIN PRIVATE KEY-----
```

- **PEM** es el envoltorio de texto (`-----BEGIN ...-----`). La privada va en formato **PKCS#8**
  (`BEGIN PRIVATE KEY`) y la pública en **X.509** (`BEGIN PUBLIC KEY`). Si pone
  `BEGIN RSA PRIVATE KEY` es PKCS#1, que el conversor de Spring para PKCS#8 no lee.
- **2048 bits** es el mínimo que se considera seguro hoy (y el que exige RS256). Con 4096, firmar es
  bastante más lento y los tokens son más largos, sin que lo necesitemos.
- Si levantas el stack sin generarlas, Docker Desktop crea **carpetas** llamadas `jwt-private.pem` y
  `jwt-public.pem`. Bórralas y genera las claves. (En el servidor, con Linux, da un error claro.)
- Producción usa **otro par**, generado en el servidor: `docs/runbook-servidor.md` § 11.10.

### Cómo usarlo

```bash
# Desde la raíz del repo
docker compose -f compose.prod.yaml -f compose.build.yaml up -d --build # construye las imágenes (API y front) y arranca
                                                  # → la app en http://localhost
docker compose -f compose.prod.yaml -f compose.build.yaml ps            # estado (esperar a "healthy")
docker compose -f compose.prod.yaml -f compose.build.yaml logs -f api   # logs del API
docker compose -f compose.prod.yaml -f compose.build.yaml down          # para y borra contenedores (los DATOS se quedan)
docker compose -f compose.prod.yaml -f compose.build.yaml down -v       # ⚠️ también borra el volumen: BD vacía
```

> Sin `-f`, `docker compose` usa `compose.yaml` (dev). Con `-f compose.prod.yaml`, el de producción.
>
> **¿Y `compose.build.yaml`?** En el servidor las imágenes no se construyen: se descargan de
> GitHub Container Registry (GHCR), donde las publica la CI tras cada merge (`.github/workflows/ci-workout.yml`,
> job `publish`). Esas imágenes son para ARM, y el PC es x86. `compose.build.yaml` añade el `build:`
> para construirlas en el PC. Con dos `-f`, Compose junta los ficheros y el segundo manda.
> El `.env` del PC necesita `API_TAG=local` y `WEB_TAG=local` (el valor da igual, pero tienen que existir).

### Lista de comprobación (resultado real)

| Comprobación | Comando | Resultado |
|---|---|---|
| API sano | `docker compose -f compose.prod.yaml -f compose.build.yaml ps` | `Up (healthy)` |
| No corre como root | `docker exec workout-prod-api-1 whoami` | `app` |
| Flags de la JVM | `docker exec workout-prod-api-1 sh -c 'tr "\0" " " < /proc/1/cmdline'` | `java -XX:MaxRAMPercentage=75 -jar app.jar` |
| Memoria con límite | `docker stats --no-stream` | API `344 MiB / 768 MiB`, MySQL `451 MiB / 1 GiB` |
| Swagger apagado | `docker compose -f compose.prod.yaml -f compose.build.yaml exec caddy wget -S -qO /dev/null http://api:8080/v3/api-docs` (el API ya no publica el 8080) | `404` |
| MySQL no publicado | `docker compose -f compose.prod.yaml -f compose.build.yaml ps` (columna PORTS) | `3306/tcp` sin `->` (solo interno) |
| La app no usa root en la BD | `SHOW GRANTS FOR workout;` | `ALL PRIVILEGES ON workout_db.*` y nada más |
| Recorrido completo | registro → login → programa → rutina → sesión de hoy | `201` en todo; sesión de mañana → `400` |
| Persistencia | `down` + `up` y volver a hacer login | El usuario y la sesión siguen ahí |

### Lo que falta para el servidor (otras tarjetas)

- ~~**Proxy (Caddy)** delante del API y del front~~ → hecho en § 8.
- ~~**Front** (`fitness-web`) con su imagen Nginx, en el mismo compose~~ → hecho en § 8.
- ~~**Backups** del volumen de MySQL (`mysqldump` periódico): un volumen no es una copia de seguridad~~ → hecho en
  `runbook-servidor.md` § 12.

---

## 8. El stack completo: front + proxy (Caddy)

El front tiene su propia imagen (Nginx con la app Angular compilada; explicada en
`fitness-web/notes/docker-produccion.md`). Aquí se junta todo en `compose.prod.yaml`.

### Cómo queda

```
                       ┌──────────────────── red interna de Compose ────────────────────┐
Navegador              │                                                                │
http://localhost ──80──┼─▶ caddy ──/api/*, /actuator/health──▶ api:8080 ──▶ mysql:3306  │
(en el servidor 443)   │          └──────── todo lo demás ───▶ web:8080 (Nginx)         │
                       └────────────────────────────────────────────────────────────────┘
```

- **Caddy es la única puerta**: es el único servicio con `ports`. El API ya no publica el 8080 y
  el front tampoco publica nada; Caddy les habla por la red interna con su nombre (`api`, `web`).
  Así nadie puede saltarse el proxy.
- **Mismo origen**: para el navegador, el front y el API vienen del mismo sitio. El front usa la
  URL relativa `/api/workout-service/` y no hace falta CORS.
- **`depends_on` con `service_healthy`**: Caddy arranca cuando el API y el front están `healthy`.

### Los ficheros

| Fichero | Qué es |
|---|---|
| `compose.prod.yaml` | Añade los servicios `web` (imagen de GHCR) y `caddy`. |
| `compose.build.yaml` | Solo en el PC: construye `api` y `web` en local (`web` desde `../fitness-web`, así que los dos repos tienen que estar clonados uno al lado del otro). |
| `Caddyfile` | Las reglas de reparto: `/api/*` y `/actuator/health` → `api:8080`; el resto → `web:8080`. |
| `.env` | Nueva variable opcional `SITE_ADDRESS` (ver abajo). |

### `SITE_ADDRESS`: HTTP en tu PC, HTTPS en el servidor

La primera línea del `Caddyfile` es `{$SITE_ADDRESS}`, y su valor cambia el comportamiento de Caddy:

| Valor | Qué hace Caddy | Dónde |
|---|---|---|
| Sin definir → `:80` | Sirve HTTP normal en el puerto 80 | Tu PC (por defecto) |
| `localhost` | HTTPS con un certificado de una autoridad propia de Caddy (el navegador avisa de que no es de confianza) | Tu PC, para probar HTTPS |
| `tuapp.duckdns.org` | Pide el certificado a Let's Encrypt, lo renueva solo y redirige HTTP → HTTPS | El servidor |

Los certificados se guardan en el volumen `caddy-data`: si se perdieran, Caddy los pediría de
nuevo, y Let's Encrypt limita cuántos da por semana.

### El bug que solo aparece con HTTPS: `forward-headers-strategy`

Al probar con `SITE_ADDRESS=localhost` (HTTPS), **todos los POST de la propia app daban `403`**,
aunque front y API estaban en el mismo dominio. En HTTP funcionaba.

**Por qué:** Caddy recibe la petición por HTTPS, pero se la pasa al API por **HTTP** (dentro de la
red de Docker no hace falta cifrar). Entonces:

```
Navegador → Caddy:  POST https://localhost/api/...      Origin: https://localhost
Caddy → API:        POST http://api:8080/api/...        Origin: https://localhost
API (Spring):       "yo soy http://localhost, y el Origin es https://localhost
                     → otro origen → CORS → no está en CORS_ORIGIN → 403"
```

Caddy sí avisa de cómo llegó la petición original con unas cabeceras estándar:
`X-Forwarded-Proto: https`, `X-Forwarded-Host` y `X-Forwarded-For` (la IP real del usuario).
Pero Spring, por defecto, **las ignora**: cualquiera podría enviarlas a mano para engañarle.

**La solución**, en `application-prod.properties`:

```properties
server.forward-headers-strategy=native
```

Con `native`, Tomcat lee esas cabeceras **solo si la petición viene de una IP interna** (las de la
red de Docker lo son). Así Spring sabe que la petición original era `https://localhost`, coincide
con el `Origin` y deja de tratarla como de otro origen. Bonus: los logs muestran la IP real del
usuario y no la de Caddy.

> ¿Por qué no basta con poner `CORS_ORIGIN=https://tuapp.duckdns.org`? Funcionaría, pero es tapar
> el síntoma: Spring seguiría creyendo que todo llega por HTTP (y con la IP de Caddy), y cualquier
> cosa que construya URLs absolutas o mire el protocolo fallaría igual.

**Comprobado** con `SITE_ADDRESS=localhost`: sin la propiedad, `403`; con ella, el recorrido
funciona (`201`) y una petición con `Origin: https://evil.example` sigue dando `403`.

### Cómo usarlo

```bash
# Desde la raíz del repo
docker compose -f compose.prod.yaml -f compose.build.yaml up -d --build --wait   # --wait: espera a que todo esté healthy
# → http://localhost

# Probar HTTPS en local (el navegador avisará del certificado)
SITE_ADDRESS=localhost docker compose -f compose.prod.yaml -f compose.build.yaml up -d caddy
# → https://localhost   (para volver a HTTP: repetir sin SITE_ADDRESS)
```

> Chuleta con todos los comandos habituales (desarrollo, stack de producción, limpieza):
> `fitness-web/notes/docker-produccion.md` § 11.

### Lista de comprobación (resultado real)

| Comprobación | Cómo | Resultado |
|---|---|---|
| Todo sano | `docker compose -f compose.prod.yaml -f compose.build.yaml ps` | `mysql`, `api` y `web` `healthy`; `caddy` `Up` (la imagen de Caddy no trae healthcheck) |
| Solo Caddy publica puertos | columna PORTS | `80` y `443` en `caddy`; el resto sin `->` |
| El API no es accesible directamente | `curl localhost:8080/actuator/health` | No conecta |
| Front | `http://localhost/` | `200` |
| Fallback de SPA | `http://localhost/programs` | `200 text/html` |
| Salud del API por el proxy | `curl localhost/actuator/health` | `{"status":"UP", …}` |
| Swagger no se ve | `http://localhost/swagger-ui.html` | Devuelve el front, no Swagger |
| Recorrido (HTTP) | registro → login → programa → rutina → sesión de hoy | `201` en todo |
| Recorrido (HTTPS) | igual con `SITE_ADDRESS=localhost` | `201` |
| Otro origen | `Origin: https://evil.example` | `403` |
