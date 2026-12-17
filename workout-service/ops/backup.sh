#!/usr/bin/env bash
# Copia de seguridad de la base de datos de producción (workout_db).
#
# Qué hace, en orden:
#   1. mysqldump dentro del contenedor de MySQL → comprimido con gzip → ~/backups/workout_db_<fecha>.sql.gz
#   2. Comprueba que la copia está completa (si no, la borra y termina con error).
#   3. Si BACKUP_REMOTE está definida, sube la copia fuera del servidor con rclone (Object Storage).
#   4. Borra las copias locales de más de RETENTION_DAYS días.
#
# Uso (en el servidor, lo lanza cron cada noche; ver docs/runbook-servidor.md § 12):
#   BACKUP_REMOTE=oci:fitness-backups ~/fitness-app/fitness-api/workout-service/ops/backup.sh
#
# Variables opcionales:
#   BACKUP_DIR      carpeta de las copias locales (por defecto ~/backups)
#   RETENTION_DAYS  días que se guardan en local (por defecto 7)
#   BACKUP_REMOTE   destino de rclone, "remoto:bucket" (vacío = no se sube a ningún sitio)

# -e: si un comando falla, el script para. -u: usar una variable sin definir es un error.
# -o pipefail: en "a | b", si falla "a" (el dump), falla toda la tubería, aunque "b" (gzip) vaya bien.
set -euo pipefail

BACKUP_DIR="${BACKUP_DIR:-$HOME/backups}"
RETENTION_DAYS="${RETENTION_DAYS:-7}"
BACKUP_REMOTE="${BACKUP_REMOTE:-}"

# La carpeta del compose (workout-service/) es la padre de la de este script. docker compose
# tiene que ejecutarse ahí para encontrar compose.prod.yaml y el .env.
COMPOSE_DIR="$(cd "$(dirname "$0")/.." && pwd)"

log() { echo "$(date '+%F %T') $*"; }

# Carpeta solo legible por el usuario: los backups contienen todos los datos de la app.
mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"

file="$BACKUP_DIR/workout_db_$(date +%F_%H%M).sql.gz"
# Se escribe primero en un fichero ".part" y solo se renombra si la copia está bien:
# así nunca queda en la carpeta un backup a medias con aspecto de bueno.
tmp="$file.part"
trap 'rm -f "$tmp"' EXIT

cd "$COMPOSE_DIR"
log "Inicio: $file"

# -T: sin terminal (cron no tiene). La contraseña NO va en la línea de comandos (se vería con
# "ps" y quedaría en el historial): se lee de MYSQL_PASSWORD, que ya existe dentro del contenedor,
# y se le pasa a mysqldump como un fichero de opciones temporal (<(...) = fichero en memoria).
#   --single-transaction  copia consistente sin bloquear las tablas: la app sigue funcionando (InnoDB)
#   --no-tablespaces      evita pedir el permiso PROCESS, que el usuario "workout" no tiene (ni necesita)
docker compose exec -T mysql bash -c '
  exec mysqldump \
    --defaults-extra-file=<(printf "[client]\nuser=workout\npassword=%s\n" "$MYSQL_PASSWORD") \
    --single-transaction --no-tablespaces workout_db
' | gzip > "$tmp"

# Comprobaciones: gzip íntegro y el dump terminó (mysqldump escribe "-- Dump completed" al final).
gzip -t "$tmp"
if ! gzip -dc "$tmp" | tail -n 1 | grep -q 'Dump completed'; then
  log "ERROR: el dump está incompleto"
  exit 1
fi
mv "$tmp" "$file"
log "OK: $(du -h "$file" | cut -f1)"

# Copia fuera del servidor. --no-traverse: no lista el bucket entero, solo sube este fichero.
if [[ -n "$BACKUP_REMOTE" ]]; then
  rclone copy --no-traverse "$file" "$BACKUP_REMOTE"
  log "Subido a $BACKUP_REMOTE"
fi

# Retención local: borra los de más de N días (en el bucket se guardan todos; ocupan muy poco).
find "$BACKUP_DIR" -name 'workout_db_*.sql.gz' -mtime +"$RETENTION_DAYS" -print -delete
log "Fin"
