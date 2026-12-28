# ADR-0007: Monorepo con CI e imagen por servicio

- **Estado:** Aceptado
- **Fecha:** 2026-12-28

## Contexto

Hoy `fitness-api` contiene un solo servicio y todo cuelga de `workout-service/`: el código, los ficheros de Compose, el `Caddyfile`, el `.env` y los scripts de `ops/`. Hay una CI que, en cada push a `main`, prueba, publica la imagen y la despliega.

Vamos a añadir `progress-service` y un gateway. Hay que decidir dónde viven, cómo se prueban y cómo se despliegan.

## Decisión

### Un solo repositorio

Los tres servicios van en `fitness-api`. La configuración de la plataforma, común a todos, pasa a la raíz:

```
fitness-api/
├── .github/workflows/   ci-workout.yml, ci-progress.yml, ci-gateway.yml, deploy.yml
├── compose.yaml, compose.prod.yaml, compose.build.yaml
├── Caddyfile, .env.example
├── ops/                 deploy.sh, backup.sh, restore.sh
├── workout-service/     pom.xml, Dockerfile, src/
├── progress-service/    pom.xml, Dockerfile, src/
└── gateway/             pom.xml, Dockerfile, src/
```

Cada servicio es un proyecto Maven independiente. El frontend sigue en `fitness-web`.

### Una CI por servicio

Cada servicio tiene su workflow, que prueba, publica su imagen y despliega solo su contenedor:

| Evento | Filtro `paths` | Qué hace |
|---|---|---|
| Pull request | No | Ejecuta los tests de todos los servicios |
| Push a `main` | Sí: su carpeta o el propio workflow | Prueba, publica y despliega solo ese servicio |

Los PR no llevan filtro porque `main` exige que pasen los tests. Si un workflow no arranca por el filtro, GitHub deja su check pendiente y el PR no se puede mergear.

Cada job de tests tiene un nombre distinto (`test-workout`, `test-progress`, `test-gateway`). Al renombrar el actual `test` hay que cambiarlo también en la regla de `main`, y añadir los otros cuando exista su workflow.

| Servicio | Imagen en GHCR | Variable en `.env` |
|---|---|---|
| `api` (workout) | `fitness-api` | `API_TAG` |
| `progress` | `fitness-progress` | `PROGRESS_TAG` |
| `gateway` | `fitness-gateway` | `GATEWAY_TAG` |

### Despliegue

- `deploy.yml` recibe el servicio además del tag.
- `deploy.sh` acepta `api`, `web`, `progress` y `gateway`.
- Los grupos de `concurrency` (`publish` y `production`) son por servicio, para que GitHub no cancele publicaciones o despliegues en espera de otro servicio. La caché de Docker también (`scope`), para que no se pisen. El candado de `deploy.sh` ya impide dos despliegues a la vez.
- La prueba de humo usa la ruta de salud del servicio desplegado (ADR-0006).
- Dependabot vigila también las carpetas nuevas.
- Todos los contenedores llevan `mem_limit`:

| Contenedor | Límite |
|---|---|
| MySQL | 1 GB |
| workout-service | 768 MB |
| progress-service | 768 MB |
| gateway | 512 MB |
| RabbitMQ | 512 MB |
| web y Caddy | 192 MB |
| **Total** | **unos 3,7 GB de 12** |

## Alternativas consideradas

| Alternativa | Por qué se descarta |
|---|---|
| Un repositorio por servicio | Más independencia, pero la configuración común necesitaría otro repositorio y habría más que mantener |
| Un solo workflow que detecte qué ha cambiado | Menos ficheros repetidos, pero es más difícil de entender |
| Un Maven multimódulo | Comparte versiones, pero acopla los builds de los servicios |

## Consecuencias

### Positivas

- Un cambio en un servicio no vuelve a publicar ni desplegar los demás.
- Se puede volver a una versión anterior de un solo servicio.
- Un cambio que afecte a varios servicios cabe en un solo PR.

### Negativas (lo que aceptamos a cambio)

- Workflows y `pom.xml` con contenido repetido.
- Cada PR ejecuta los tests de los tres servicios, aunque solo cambie uno.
- Los cambios solo en la raíz (Compose, `Caddyfile`, `ops/`) pasan los tests en el PR, pero no se despliegan: hay que aplicarlos a mano en el servidor.
- Un merge que toca varios servicios los despliega por separado y sin orden garantizado; los cambios entre servicios deben ser compatibles con la versión anterior.

### Migración a la raíz

**En el repositorio, antes de mover nada:**

- Añadir `.env` y `*.pem` al `.gitignore` de la raíz. Hoy `.env` solo se ignora dentro de `workout-service/`: al moverlo, los secretos se podrían subir por error.
- Llevar a la raíz la regla `*.sh text eol=lf` de `.gitattributes`: con finales de línea de Windows, los scripts no funcionan en el servidor.

**En el servidor**, primero una copia de seguridad (`backup.sh`), y después ajustar a mano:

- La ubicación del `.env`.
- La ruta de `deploy.sh` que puede ejecutar el usuario `deploy`, en `authorized_keys` y en `/etc/sudoers.d/deploy`.
- La ruta de `backup.sh` en el cron.

Para el PC, cambia también la ruta al frontend en `compose.build.yaml`.

El nombre del proyecto de Compose (`workout-prod`) **no se cambia**: de él depende el nombre del volumen con los datos de MySQL.
