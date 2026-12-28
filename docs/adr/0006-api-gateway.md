# ADR-0006: Spring Cloud Gateway como punto de entrada

- **Estado:** Aceptado
- **Fecha:** 2026-12-28

## Contexto

Hoy todo entra por Caddy, que gestiona el HTTPS y reenvía `/api/*` y `/actuator/health` a `workout-service`, y el resto al frontend.

Con `progress-service` (ADR-0002) habrá dos backends: hay que decidir a cuál va cada petición y dónde se resuelven las tareas comunes, como CORS y la validación del JWT.

## Decisión

Añadimos un Spring Cloud Gateway entre Caddy y los servicios:

```
navegador → Caddy → gateway → workout-service
                           └→ progress-service
                  └→ web (Angular)
```

Caddy podría enrutar por sí solo. Añadimos el gateway para aprender cómo funciona.

| Pieza | Responsabilidad |
|---|---|
| Caddy | HTTPS, compresión y separar frontend de API |
| Gateway | Rutas hacia cada servicio, CORS y validación del JWT |
| Cada servicio | Vuelve a validar el JWT y comprueba roles y a quién pertenecen los datos |

- **Variante WebMVC**, el mismo modelo que ya usa el proyecto. Evitamos aprender a la vez programación reactiva (`Mono`, `Flux`).
- **Versión:** la última de Spring Cloud 2025.1.x (mínimo 2025.1.4: es compatible con Spring Boot 4.1 y las anteriores pierden la IP del cliente, ver más abajo).
- **CORS solo en el gateway;** se quita de `workout-service`.
- Ni el gateway ni los servicios publican puertos al exterior: solo se entra por Caddy.

### Rutas

| Ruta | Destino | ¿Exige JWT en el gateway? |
|---|---|---|
| `/api/workout-service/auth/**` | `workout-service` | No: aquí se consigue el token |
| `/api/workout-service/**` | `workout-service` | Sí |
| `/api/progress-service/**` | `progress-service` | Sí |
| `/actuator/health` | El propio gateway | No |
| `/api/workout-service/health` | `/actuator/health` de `workout-service` | No |
| `/api/progress-service/health` | `/actuator/health` de `progress-service` | No |

Hay una ruta de salud por servicio porque la del gateway respondería `UP` aunque `workout-service` estuviera caído. La prueba de humo de cada despliegue y UptimeRobot usan la del servicio que vigilan.

En el frontend, `authInterceptor` solo añade el token a las peticiones a `/api/workout-service/`: hay que ampliarlo a `/api/progress-service/`.

### IP del cliente y límite de peticiones

`workout-service` limita los intentos en `/auth/**` por IP, que obtiene de `X-Forwarded-For`. Con un salto más, el gateway debe reenviar esa cabecera; si no, el servicio vería la misma IP para todos y los limitaría a la vez. Hacen falta **las dos** propiedades en el gateway:

- `server.forward-headers-strategy=native`: Tomcat lee la cabecera que pone Caddy y toma la IP real como dirección del cliente.
- `spring.cloud.gateway.server.webmvc.trusted-proxies`, con las direcciones de la red interna: activa el reenvío de las cabeceras `X-Forwarded-*`. Por sí sola no basta, porque el gateway elimina de `X-Forwarded-For` las IP que no están en esa lista, incluida la del cliente.

El límite se queda en `workout-service`.

## Alternativas consideradas

| Alternativa | Por qué se descarta |
|---|---|
| Solo Caddy | Suficiente y sin coste extra, pero no se aprende el patrón API Gateway |
| Gateway con WebFlux | Obliga a aprender programación reactiva a la vez |
| Que solo el gateway valide el JWT | Quien llegue a la red interna podría saltarse la seguridad |

## Consecuencias

### Positivas

- Un único punto de entrada a la API; el frontend no necesita saber cuántos servicios hay.
- CORS se configura en un solo sitio.
- Las peticiones con un token inválido se rechazan antes de llegar a los servicios.

### Negativas (lo que aceptamos a cambio)

- Un punto único de fallo más: si cae el gateway, no hay API.
- Más memoria (unos 512 MB) y un salto más en cada petición.
- El JWT se valida dos veces.
- Más configuración de cabeceras de proxy, fácil de romper.

### Pendiente

- Al desplegarlo: probar en producción que el límite de `/auth/**` sigue contando por la IP real.
