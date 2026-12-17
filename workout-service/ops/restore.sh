#!/usr/bin/env bash
# Restaura un backup de backup.sh en el MySQL del stack de producción.
# ⚠️ SUSTITUYE las tablas de workout_db por las del backup: lo que haya ahora se pierde.
#
# Uso (desde cualquier carpeta):
#   En el servidor:  ~/fitness-app/fitness-api/workout-service/ops/restore.sh ~/backups/workout_db_<fecha>.sql.gz
#   En el PC (Git Bash, desde workout-service/):
#     COMPOSE_FILE="compose.prod.yaml;compose.build.yaml" ops/restore.sh <fichero>.sql.gz
#
# Ver el procedimiento completo en docs/runbook-servidor.md § 12.

set -euo pipefail

backup="${1:?Uso: restore.sh <fichero .sql.gz>}"
# Ruta absoluta: el script cambia de carpeta antes de leer el fichero.
backup="$(cd "$(dirname "$backup")" && pwd)/$(basename "$backup")"
COMPOSE_DIR="$(cd "$(dirname "$0")/.." && pwd)"

gzip -t "$backup"   # no seguir si el fichero está roto

read -r -p "Se van a SUSTITUIR los datos de workout_db por $(basename "$backup"). Escribe 'si' para seguir: " ok
[[ "$ok" == "si" ]] || { echo "Cancelado"; exit 1; }

cd "$COMPOSE_DIR"

# Se para el API para que nadie escriba mientras se restaura.
docker compose stop api

# Mismo truco que en backup.sh para no poner la contraseña en la línea de comandos.
# El dump trae "DROP TABLE IF EXISTS" + "CREATE TABLE" de cada tabla, incluida la del
# historial de Flyway, así que la BD queda exactamente como estaba el día del backup.
gzip -dc "$backup" | docker compose exec -T mysql bash -c '
  exec mysql \
    --defaults-extra-file=<(printf "[client]\nuser=workout\npassword=%s\n" "$MYSQL_PASSWORD") \
    workout_db
'

docker compose start api
echo "Restaurado. Espera a que el API esté healthy: docker compose ps"
