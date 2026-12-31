#!/usr/bin/env bash
# Despliega una versión concreta de un servicio en el servidor.
#
#   deploy.sh <api|web|progress|gateway> <sha-xxxxxxx>
#
# Lo lanza GitHub Actions por SSH con el usuario "deploy" tras cada merge a main (y a mano para
# volver atrás). Ese usuario no puede hacer nada más: su clave solo puede ejecutar este script, y
# lo ejecuta como "dani" con sudo (ver docs/runbook-servidor.md § 13).
#
# Qué hace:
#   1. Valida los argumentos (nunca se ejecuta nada que no sea exactamente servicio + tag).
#   2. Cambia el tag del servicio (API_TAG, WEB_TAG...) en el .env, descarga la imagen y recrea ese contenedor.
#   3. Espera a que el contenedor esté healthy. Si no lo consigue, vuelve SOLO al tag anterior
#      y termina con error (el workflow sale en rojo y llega el email de GitHub).

set -euo pipefail

service="${1:-}"
tag="${2:-}"

# 1. Validación estricta: los argumentos llegan desde fuera (GitHub), así que solo se aceptan
# valores conocidos. Esto también impide meter otros comandos por los argumentos.
case "$service" in
  api) var=API_TAG ;;
  web) var=WEB_TAG ;;
  progress) var=PROGRESS_TAG ;;
  gateway) var=GATEWAY_TAG ;;
  *) echo "ERROR: servicio no válido: '$service' (api, web, progress o gateway)" >&2; exit 2 ;;
esac
if [[ ! "$tag" =~ ^sha-[0-9a-f]{7}$ ]]; then
  echo "ERROR: tag no válido: '$tag' (formato sha-xxxxxxx)" >&2
  exit 2
fi

COMPOSE_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$COMPOSE_DIR"

log() { echo "$(date '+%F %T') [$service] $*"; }

# Un solo despliegue a la vez en el servidor, aunque lleguen a la vez los de varios servicios
# (y el del front, que viene de otro repo): el segundo espera a que termine el primero (como mucho 10 min).
exec 9>/tmp/fitness-deploy.lock
flock -w 600 9

# "|| true": si la variable no está, grep falla y "set -e" acabaría el script sin ningún mensaje.
previous="$(grep -E "^${var}=" .env | cut -d= -f2- || true)"
# Vacía tampoco vale: no habría versión a la que volver, y con el tag vacío Compose no arranca nada.
if [[ -z "$previous" ]]; then
  echo "ERROR: falta $var (o está vacía) en $COMPOSE_DIR/.env. No se ha desplegado nada." >&2
  echo "Si '$service' es un servicio nuevo, añade antes la línea $var=<tag publicado> (runbook-servidor.md § 13.5)." >&2
  exit 1
fi
set_tag() { sed -i "s/^${var}=.*/${var}=$1/" .env; }

log "Desplegando $tag (antes: $previous)"
set_tag "$tag"

# --wait: no termina hasta que el contenedor está healthy (o falla), con un máximo de 3 minutos.
# Spring + Flyway tardan alrededor de 1 minuto en arrancar.
if docker compose pull "$service" && docker compose up -d --wait --wait-timeout 180 "$service"; then
  log "OK: $tag está en marcha y healthy"
  docker image prune -f > /dev/null   # borra las imágenes que ya no usa nadie
else
  log "ERROR: $tag no arranca. Volviendo a $previous"
  set_tag "$previous"
  docker compose up -d --wait --wait-timeout 180 "$service" || log "ERROR: tampoco arranca $previous, revisar a mano"
  exit 1
fi
