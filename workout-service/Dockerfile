# === Etapa 1: Build ===
# Usa una imagen con Maven + JDK 21 para compilar el proyecto.
# El "multi-stage build" permite que la imagen final sea mucho más ligera,
# porque solo incluye el JAR compilado, no Maven ni el código fuente.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app

# Primero copiamos solo el pom.xml y descargamos dependencias.
# Docker cachea cada capa (COPY, RUN...) y solo la reconstruye si cambia.
# Como el pom.xml cambia poco, esta capa se reutiliza casi siempre,
# evitando descargar dependencias en cada build.
COPY pom.xml .
RUN mvn dependency:go-offline

# Ahora copiamos el código fuente y compilamos.
# Esta capa sí se reconstruye cada vez que cambias código.
COPY src ./src
RUN mvn package -DskipTests

# === Etapa 2: Runtime ===
# Imagen ligera solo con el JRE (no necesitamos el JDK completo ni Maven).
# eclipse-temurin es la distribución de OpenJDK recomendada para producción.
FROM eclipse-temurin:21-jre
WORKDIR /app

# Usuario de sistema sin privilegios: si alguien explota una vulnerabilidad de la app,
# obtiene los permisos de "app", no los de root. --system = sin login ni home (no los necesita).
# UID/GID fijos: Linux compara números, no nombres, así que la clave privada montada desde el
# servidor (permisos 400) solo se lee si su dueño es este UID. Ver docs/setup-prod.md § 2.
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app

# El JAR se queda con dueño root (solo lectura para "app"): la app puede ejecutarlo pero no modificarlo.
COPY --from=build /app/target/*.jar app.jar

# A partir de aquí todo (incluido el proceso java del ENTRYPOINT) corre como "app".
# Va al final porque las instrucciones anteriores (RUN groupadd...) sí necesitan root.
USER app

# Docker ejecuta este comando cada --interval para saber si la app responde de verdad
# (un Spring colgado sigue apareciendo como "running"). Estado visible en `docker ps`.
# --start-period: margen de arranque (Spring + Flyway) en el que los fallos no cuentan.
# curl -f: falla con HTTP >= 400 (Actuator responde 503 si está DOWN). `|| exit 1` porque
# Docker solo entiende 0 = healthy, 1 = unhealthy. Ver docs/setup-prod.md § 3.
HEALTHCHECK --interval=30s --timeout=3s --start-period=60s --retries=3 \
  CMD curl -fsS http://localhost:8080/actuator/health || exit 1

# MaxRAMPercentage=75: el heap puede usar hasta el 75 % de la memoria DEL CONTENEDOR (por defecto
# solo el 25 %). El 25 % restante queda para lo que no es heap (metaspace, hilos, code cache...).
# Solo tiene sentido si el contenedor tiene un límite de memoria. Ver docs/setup-prod.md § 4.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
