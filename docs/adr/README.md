# Decisiones de arquitectura (ADR)

Un ADR deja por escrito **una decisión, su contexto y lo que cuesta**. No se reescribe cuando se cambia de opinión: se crea otro que lo sustituye y se marca el antiguo.

Formato: [plantilla](0000-plantilla.md), basada en la de Michael Nygard, con un apartado de alternativas.

| ADR | Decisión | Estado |
|---|---|---|
| [0001](0001-comunicacion-asincrona-rabbitmq-outbox.md) | Comunicación asíncrona con RabbitMQ y Outbox | Aceptado |
| [0002](0002-progress-service-y-frontera.md) | `progress-service` como servicio aparte | Por escribir |
| [0003](0003-datos-y-carga-inicial.md) | Schema por servicio y carga inicial | Por escribir |
| [0004](0004-fallos-y-consistencia.md) | Fallos y consistencia | Por escribir |
| [0005](0005-firma-jwt-rs256.md) | JWT con RS256 | Por escribir |
| [0006](0006-api-gateway.md) | Spring Cloud Gateway | Por escribir |
| [0007](0007-monorepo-ci-y-despliegue.md) | Monorepo, CI y memoria | Por escribir |

## Arquitectura objetivo

```mermaid
flowchart LR
    U[Navegador] -->|HTTPS| C[Caddy]
    C --> F[Front Angular / Nginx]
    C -->|/api| G[Gateway]
    G --> W[workout-service]
    G --> P[progress-service]
    W --> DW[(MySQL: schema workout)]
    P --> DP[(MySQL: schema progress)]
    W -->|eventos| R[[RabbitMQ]]
    R --> P
```
