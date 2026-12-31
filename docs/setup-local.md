# Cómo arrancar el proyecto en local

## Requisitos previos

- **Java 21** — el lenguaje en el que está escrito el backend.
- **Docker Desktop** — para levantar la base de datos MySQL sin instalarla directamente en tu máquina.


## ¿Qué es Docker y por qué lo usamos?

Imagina que para desarrollar necesitas MySQL instalado en tu PC. Tendrías que:
1. Descargar el instalador de MySQL
2. Configurar el puerto, usuario, contraseña
3. Crear la base de datos manualmente
4. Rezar para que no entre en conflicto con otra versión que ya tengas instalada

**Docker resuelve todo eso.** En lugar de instalar MySQL en tu sistema operativo,
Docker crea un "contenedor" — un entorno aislado y desechable que contiene MySQL
ya configurado y listo para usar.

### Conceptos clave (solo los que necesitas)

| Concepto     | Qué es                                                                                     |
| ------------ | ------------------------------------------------------------------------------------------ |
| **Imagen**   | Una "plantilla" con todo lo necesario para ejecutar un programa (ej. `mysql:latest`)       |
| **Contenedor** | Una instancia en ejecución de una imagen. Es como una mini-máquina virtual pero mucho más ligera |
| **compose.yaml** | Un archivo que describe qué contenedores necesita tu proyecto y cómo configurarlos     |
| **Puerto**   | Cómo tu aplicación "habla" con el contenedor. MySQL usa el puerto 3307 en tu PC (mapeado al 3306 interno del contenedor) |

### ¿Qué pasa cuando haces `docker compose up`?

```
Tu PC                           Contenedor Docker
┌──────────────┐               ┌──────────────────┐
│              │               │                  │
│  Spring Boot │──port 3307──▶│  MySQL Server    │
│  (tu app)    │               │  (workout_db)    │
│              │               │                  │
└──────────────┘               └──────────────────┘
```

Docker descarga la imagen de MySQL (solo la primera vez), crea un contenedor con
MySQL corriendo, crea la base de datos `workout_db` automáticamente, y expone el
puerto 3307 en tu máquina (mapeado al 3306 interno del contenedor) para que tu app
Spring Boot se conecte.

---

## Paso a paso

### 1. Instalar Docker Desktop

Descarga Docker Desktop desde la página oficial de Docker e instálalo.
Una vez instalado, ábrelo y espera a que el motor de Docker esté corriendo
(verás el icono de la ballena en la barra de tareas sin errores).

Para verificar que funciona, abre una terminal y ejecuta:

```bash
docker --version
```

Deberías ver algo como `Docker version 27.x.x`.

### 2. Variables de entorno

Las credenciales nunca se escriben directamente en el código. En su lugar, los `.properties`
usan `${NOMBRE_VARIABLE}` y el valor real se pasa en el momento de arrancar.

**En desarrollo**, las pasas tú en la misma línea del comando (paso 4). Spring Boot las recibe
como variables de entorno del proceso y sustituye `${DB_USERNAME}` con el valor real.

**En producción (Docker)**, `compose.yaml` las inyecta directamente en el contenedor.
Del archivo `.env`, `compose.yaml` lee `MYSQL_ROOT_PASSWORD` (la contraseña de MySQL al crear el contenedor) y,
si está, `JWT_KEYS_DIR` (la carpeta de las claves RSA). Spring Boot nunca lee el `.env` directamente.

### 3. Levantar MySQL con Docker

Desde la **raíz del repo** (`fitness-api/`), donde están `compose.yaml` y el `.env`:

```bash
docker compose up -d
```

- `up` — crea y arranca los contenedores definidos en `compose.yaml`.
- `-d` — modo "detached" (en segundo plano). Sin esto, la terminal queda ocupada mostrando logs.

**Primera vez:** Docker descarga la imagen de MySQL (~500MB). Las siguientes veces
arranca en segundos porque la imagen ya está descargada.

Para verificar que MySQL está corriendo:

```bash
docker compose ps
```

Deberías ver el servicio `mysql` con estado `running`.

> **El nombre de proyecto.** Compose pone delante de contenedores, redes y volúmenes un *nombre de
> proyecto*, que por defecto es el de la carpeta. `compose.yaml` lo fija (`name: workout-service`).
> Si se quitara, el proyecto pasaría a llamarse `fitness-api`: Compose crearía otro MySQL, vacío, que
> además chocaría con el antiguo en el puerto 3307.

### 4. Arrancar la aplicación Spring Boot

Desde la carpeta `workout-service/` (en IntelliJ, el *Working directory* de la configuración de arranque).

La librería `spring-boot-docker-compose` levanta MySQL sola si no está en marcha. La ruta
del fichero está en `spring.docker.compose.file=../compose.yaml` (`application.properties`) y es relativa
a la carpeta de arranque: desde otra, falla con un error que dice que no encuentra el fichero.

La primera vez hay que generar las claves RSA que firman los tokens, en `workout-service/keys/`:
ver [`setup-prod.md` § 7](setup-prod.md#claves-rsa-de-desarrollo).

**Git Bash / WSL:**
```bash
DB_USERNAME=root DB_PASSWORD=admin JWT_PRIVATE_KEY_PATH=keys/jwt-private.pem JWT_PUBLIC_KEY_PATH=keys/jwt-public.pem ./mvnw spring-boot:run
```

**PowerShell:**
```powershell
$env:DB_USERNAME="root"; $env:DB_PASSWORD="admin"; $env:JWT_PRIVATE_KEY_PATH="keys/jwt-private.pem"; $env:JWT_PUBLIC_KEY_PATH="keys/jwt-public.pem"; ./mvnw spring-boot:run
```

> PowerShell no soporta la sintaxis `VAR=value comando` de Unix. Hay que asignar
> las variables con `$env:NOMBRE="valor"` antes de llamar al comando.

Spring Boot arranca automáticamente con el perfil `dev` (ver sección [Perfiles](#perfiles-dev-y-prod) más abajo).
Verás las queries SQL en la consola porque en `dev` tenemos `spring.jpa.show-sql=true`.

La aplicación estará disponible en `http://localhost:8080`.

### 5. Probar que funciona

Comprueba que la app está viva (este endpoint es público):

```bash
curl http://localhost:8080/actuator/health   # {"status":"UP"}
```

El resto de endpoints exigen un token. Regístrate (en dev el código de invitación es `gym-dev`), haz login y úsalo:

```bash
curl -X POST http://localhost:8080/api/workout-service/auth/register \
  -H "Content-Type: application/json" \
  -d '{"email":"dani@a.com","password":"12345678","displayName":"Dani","inviteCode":"gym-dev"}'

curl -X POST http://localhost:8080/api/workout-service/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"dani@a.com","password":"12345678"}'       # devuelve el accessToken

curl http://localhost:8080/api/workout-service/exercise-templates -H "Authorization: Bearer <accessToken>"
```

También se puede hacer desde Swagger UI: `http://localhost:8080/swagger-ui.html` (ver [`jwt.md` § 9](jwt.md#9-swagger-y-pruebas-a-mano)).

---

## Perfiles dev y prod

Spring Boot usa perfiles para cargar configuración distinta según el entorno.
El fichero base `application.properties` siempre se carga; encima se apila el del perfil activo:

```
application.properties              <- siempre cargado (JPA, Flyway...)
       +
application-dev.properties          <- si perfil activo = dev
       o
application-prod.properties         <- si perfil activo = prod
```

### Qué incluye cada perfil

| Propiedad | `dev` | `prod` |
|---|---|---|
| URL de la BD | `localhost:3307` (fija) | `${SPRING_DATASOURCE_URL}` (variable de entorno) |
| Credenciales BD | `${DB_USERNAME}` / `${DB_PASSWORD}` | `${SPRING_DATASOURCE_USERNAME}` / `${SPRING_DATASOURCE_PASSWORD}` |
| Claves RSA de los JWT (rutas) | `${JWT_PRIVATE_KEY_PATH}` / `${JWT_PUBLIC_KEY_PATH}` | Las mismas variables |
| CORS origin | `http://localhost:4200` (fijo) | `${CORS_ORIGIN}` (variable de entorno) |
| Código de invitación del registro | `gym-dev` (fijo) | `${INVITE_CODE}` (variable de entorno) |
| Logs SQL de Hibernate | Activados | Desactivados |
| Estadísticas de queries | Activadas | Desactivadas |

### Cómo se activa cada perfil

Spring busca el perfil activo en este orden (el primero que encuentre gana):

1. Argumento al arrancar: `--spring.profiles.active=prod`
2. Variable de entorno: `SPRING_PROFILES_ACTIVE=prod`
3. `spring.profiles.active=...` en `application.properties`
4. **`spring.profiles.default=dev`** <- lo que tenemos nosotros

En local caemos siempre en el punto 4, perfil `dev`, sin hacer nada extra.
En Docker, `compose.yaml` inyecta `SPRING_PROFILES_ACTIVE=prod` (punto 2).

Para confirmar qué perfil está activo, busca esta línea en los logs al arrancar:

```
The following 1 profile is active: "dev"
```

### Arrancar en prod apuntando a MySQL local (para pruebas)

**Git Bash / WSL:**
```bash
SPRING_PROFILES_ACTIVE=prod \
SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/workout_db \
SPRING_DATASOURCE_USERNAME=root \
SPRING_DATASOURCE_PASSWORD=admin \
CORS_ORIGIN=http://localhost:4200 \
INVITE_CODE=gym-local \
JWT_PRIVATE_KEY_PATH=keys/jwt-private.pem \
JWT_PUBLIC_KEY_PATH=keys/jwt-public.pem \
./mvnw spring-boot:run
```

**PowerShell:**
```powershell
$env:SPRING_PROFILES_ACTIVE="prod"
$env:SPRING_DATASOURCE_URL="jdbc:mysql://localhost:3307/workout_db"
$env:SPRING_DATASOURCE_USERNAME="root"
$env:SPRING_DATASOURCE_PASSWORD="admin"
$env:CORS_ORIGIN="http://localhost:4200"
$env:INVITE_CODE="gym-local"
$env:JWT_PRIVATE_KEY_PATH="keys/jwt-private.pem"
$env:JWT_PUBLIC_KEY_PATH="keys/jwt-public.pem"
./mvnw spring-boot:run
```

### Arrancar todo con Docker (MySQL + Spring Boot en prod)

Desde la raíz del repo:

```bash
docker compose --profile app up
```

`docker compose up -d` sin `--profile app` solo levanta MySQL.
El servicio `springboot` tiene `profiles: [app]` en `compose.yaml` y queda fuera a menos que lo pidas explícitamente.

---

## Comandos útiles de Docker Compose

| Comando                    | Qué hace                                                        |
| -------------------------- | --------------------------------------------------------------- |
| `docker compose up -d`     | Arranca los contenedores en segundo plano                       |
| `docker compose down`      | Para y elimina los contenedores (los datos se pierden)          |
| `docker compose stop`      | Para los contenedores sin eliminarlos (los datos se mantienen)  |
| `docker compose start`     | Reanuda contenedores previamente parados con `stop`             |
| `docker compose ps`        | Muestra el estado de los contenedores                           |
| `docker compose logs -f`   | Muestra los logs en tiempo real (Ctrl+C para salir)             |

### ¿Qué pasa con mis datos?

- `docker compose stop` → los datos **se mantienen**. Es como apagar MySQL.
- `docker compose down` → los datos **se pierden**. El contenedor se elimina por completo.
- `docker compose down -v` → elimina también los volúmenes (datos persistidos).

Si quieres que tus datos sobrevivan a un `down`, necesitas configurar un volumen
en el `compose.yaml`. Por ahora no es necesario: al arrancar con la base de datos vacía, Flyway
crea las tablas y el catálogo de ejercicios con las migraciones de `db/migration/`. Hibernate no toca
el esquema: solo comprueba que coincide con las entidades (`ddl-auto=validate`).

---

## Solución de problemas comunes

### "Port 3307 already in use"
Algo ya está usando el puerto 3307 en tu máquina. Opciones:
- Identifica y para el proceso que lo usa
- O cambia el puerto en `compose.yaml` (ej. `3308:3306`) y actualiza la URL en `application-dev.properties` para que coincida

### "Connection refused" al arrancar Spring Boot
MySQL puede tardar unos segundos en estar listo. Espera un momento y vuelve a arrancar.
Verifica con `docker compose ps` que el contenedor está `running`.

### Docker Desktop no arranca
En Windows, Docker necesita WSL 2 (Windows Subsystem for Linux). Si no lo tienes,
Docker Desktop te pedirá instalarlo durante la primera ejecución.
