# ADR-0005: Firmar los JWT con RS256 en lugar de HS256

- **Estado:** Aceptado
- **Fecha:** 2026-12-28

## Contexto

`workout-service` firma y valida los JWT con HS256, un algoritmo simétrico: la misma clave (`JWT_SECRET`) sirve para las dos cosas. Los tokens duran 1 hora y no hay refresh token.

Con `progress-service` y el gateway (ADR-0002 y ADR-0006) habrá más piezas que necesitan **validar** tokens. Con HS256 cada una tendría que conocer el secreto y, por tanto, podría también **fabricar** tokens, incluso con rol `ADMIN`. Si una sola se ve comprometida, lo está toda la autenticación.

## Decisión

Usamos RS256, un algoritmo asimétrico con un par de claves:

| Clave | Para qué | Quién la tiene |
|---|---|---|
| Privada | Firmar | Solo `workout-service`, que gestiona el login |
| Pública | Validar | `workout-service`, `progress-service` y el gateway |

- Claves RSA de 2048 bits como mínimo.
- Los claims no cambian. La identidad del usuario sale siempre de `sub`.
- Cada servicio recibe las claves como ficheros PEM montados en el contenedor, con la ruta en su configuración.
- La clave privada no se sube al repositorio ni se incluye en la imagen. Desarrollo y producción usan pares distintos.
- El usuario del contenedor tiene un **UID fijo** en el Dockerfile. La clave privada pertenece a ese UID, con permisos `400`: así la lee la aplicación y no otros usuarios del servidor.
- El cambio se hace **antes** de crear `progress-service`.

### Cambios en el código

- `JwtConfig`: el `JwtEncoder` usa el par de claves y el `JwtDecoder` solo la pública.
- `JwtTokenProvider`: la cabecera pasa a `SignatureAlgorithm.RS256`.
- `JwtProperties`, `application.properties`, Compose y `.env.example`: sustituir `JWT_SECRET` por las rutas de las claves.
- Tests de seguridad: generar un par de claves de prueba.
- `Dockerfile`: UID fijo para el usuario `app`.
- `docs/jwt.md` y `CLAUDE.md`: actualizar.

### Orden del despliegue

La CI despliega la imagen, pero no el Compose ni las claves. Antes del merge hay que:

1. Generar las claves en el servidor.
2. Actualizar el Compose y el `.env` del servidor, **manteniendo `JWT_SECRET`**.

`JWT_SECRET` se quita cuando RS256 lleve un tiempo estable: la versión anterior lo necesita para arrancar, y sin él fallaría el rollback.

## Alternativas consideradas

| Alternativa | Por qué se descarta |
|---|---|
| Mantener HS256 y compartir el secreto | Lo más sencillo, pero cualquier servicio podría emitir tokens |
| Que solo el gateway valide y los servicios confíen en él | Quien llegue a la red interna podría hacerse pasar por cualquier usuario |
| Publicar la clave pública en un endpoint JWKS | Permite rotar claves sin reconfigurar, pero hace que los demás dependan de ese endpoint; no lo necesitamos todavía |
| Un servidor de autorización (por ejemplo, Keycloak) | Sustituiría el login propio y consume más memoria |

## Consecuencias

### Positivas

- Un servicio comprometido que solo valida no puede fabricar tokens.
- Añadir un servicio nuevo solo requiere darle la clave pública.

### Negativas (lo que aceptamos a cambio)

- Hay que generar, guardar y distribuir dos claves en lugar de un secreto.
- Al desplegar el cambio, los tokens ya emitidos dejan de valer y hay que volver a iniciar sesión. El frontend ya lo resuelve: ante un 401 cierra la sesión y lleva al login.
- Rotar las claves obliga a reconfigurar y reiniciar los servicios.
- `workout-service` sigue siendo el punto crítico: quien obtenga la clave privada puede emitir tokens.

### Pendiente

- Al implementarlo: comprobar en el servidor que el usuario del contenedor puede leer las claves.
