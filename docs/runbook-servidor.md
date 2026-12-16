# Runbook del servidor de producción (Oracle Cloud)

Cómo se creó y se aseguró el servidor donde corre la app, para poder **repetirlo desde cero** o
entender por qué está configurado así. El despliegue de la app (Compose + Caddy) va aparte, en
`setup-prod.md` § 8.

> Tarea de Trello: *"Crear y asegurar el servidor en Oracle Cloud"*.

## Índice

1. [Resumen del servidor](#1-resumen-del-servidor)
2. [Cuenta de Oracle Cloud](#2-cuenta-de-oracle-cloud)
3. [Clave SSH](#3-clave-ssh)
4. [Red (VCN)](#4-red-vcn)
5. [Instancia e IP reservada](#5-instancia-e-ip-reservada)
6. [SSH endurecido y usuario propio](#6-ssh-endurecido-y-usuario-propio)
7. [Firewall en dos capas](#7-firewall-en-dos-capas)
8. [Docker](#8-docker)
9. [Dominio con DuckDNS](#9-dominio-con-duckdns)
10. [Comprobaciones](#10-comprobaciones)
11. [Problemas conocidos](#11-problemas-conocidos)
12. [Chuleta de operación](#12-chuleta-de-operación)

---

## 1. Resumen del servidor

| Qué | Valor |
|---|---|
| Proveedor / región | Oracle Cloud, **Spain Central (Madrid)**, `eu-madrid-1`, AD-1 |
| Instancia | `fitness-server` |
| Forma | `VM.Standard.A1.Flex` (ARM, **2 OCPU / 12 GB**) — Always Free |
| Sistema | Ubuntu 24.04 **aarch64** |
| Disco | Boot volume por defecto (~47 GB) |
| VCN | `fitness-vcn` (`10.0.0.0/16`) |
| Subred | `public subnet-fitness-vcn` (`10.0.0.0/24`) |
| Security List | `Default Security List for fitness-vcn` |
| IP pública | `143.47.44.36` (reservada, nombre `fitness-ip`) |
| Dominio | `forja-gym.duckdns.org` |
| Usuario SSH | `dani` (con `sudo` y grupo `docker`) |
| Clave SSH | `fitness_oracle` (ed25519, solo en el PC) |
| Puertos abiertos | 22 (SSH), 80 (HTTP), 443 (HTTPS) |

Los nombres de red (VCN, subred, Security List, IP) son los que habría que importar si algún
día se gestiona la infraestructura con Terraform.

---

## 2. Cuenta de Oracle Cloud

- Cuenta **Individual**, región de origen **Madrid**. La región de origen **no se puede cambiar**
  y los recursos Always Free solo se pueden crear en ella.
- Al registrarse, el banco tiene que aprobar la verificación 3-D Secure de la tarjeta. Si la
  notificación no llega, es el banco el que bloquea el cargo: hay que llamarles.
- La cuenta se pasó a **Pay As You Go** porque con la cuenta gratuita nunca había capacidad ARM
  en Madrid (ver § 11). Lo Always Free sigue siendo gratis; solo se cobra lo que **no** lleve la
  etiqueta *Always Free-eligible*.
  - Al hacer el upgrade Oracle **retiene ~93 €** en la tarjeta como comprobación. No es un cobro
    y se libera sola en unos días.
  - Datos fiscales: *Tax information is not available* → *Not Registered* (particular sin IVA).
- **Alerta de presupuesto** `presupuesto-cero`: presupuesto mensual mínimo, aviso por correo al
  **1 %** del gasto real. Solo avisa (no apaga nada) y llega con unas horas de retraso.
- Recomendado: **MFA** activado en el usuario de la consola.

Límites Always Free que no hay que pasar (en total, entre todas las instancias): **4 OCPU y
24 GB** en ARM, **200 GB** de disco.

---

## 3. Clave SSH

Se genera en el PC (PowerShell). La privada no sale nunca de ahí; al servidor solo va el `.pub`.

```powershell
ssh-keygen -t ed25519 -C "fitness-oracle" -f "$HOME\.ssh\fitness_oracle"
```

- Usar `"$HOME\.ssh\..."` y no `~/.ssh/...`: PowerShell no expande `~` al pasárselo a programas
  externos y `ssh-keygen` falla con *No such file or directory*.
- Con **passphrase**: si alguien copia el archivo, no le sirve sin ella.

---

## 4. Red (VCN)

Menú ☰ → **Networking** → **Virtual Cloud Networks** → **Start VCN Wizard** →
*Create VCN with Internet Connectivity*, nombre `fitness-vcn`, CIDR por defecto.

El asistente crea la VCN, una subred pública, otra privada (no se usa), el Internet Gateway, el
NAT Gateway y las Security Lists. Todo gratis. La subred pública usa la
`Default Security List for fitness-vcn`.

---

## 5. Instancia e IP reservada

**Compute** → **Instances** → **Create instance**:

- Nombre `fitness-server`, imagen **Canonical Ubuntu 24.04** (no la *Minimal*), forma
  **`VM.Standard.A1.Flex`** con 2 OCPU / 12 GB.
- Red: `fitness-vcn` / `public subnet-fitness-vcn`, con IP pública.
- SSH: subir **solo** `fitness_oracle.pub`, **una vez** (si se añade dos veces queda duplicada
  en la misma línea).
- Shielded instance (Secure Boot, etc.) desactivado; plugins del Cloud Agent por defecto.

Como casi nunca hay capacidad, se creó con el **script de reintento** de § 11.

**IP reservada**: instancia → **Networking** → VNIC primaria → **IP administration** → ⋮ en la IP
privada → **Edit** → *Reserved public IP* → crear `fitness-ip`. Si no deja pasar directamente de
*Ephemeral* a *Reserved*, primero *No public IP* y luego *Reserved*. Así la IP no cambia aunque
se borre y recree la instancia, y el dominio sigue apuntando bien.

Primera conexión (el usuario por defecto de la imagen es `ubuntu`):

```powershell
ssh -i "$HOME\.ssh\fitness_oracle" ubuntu@143.47.44.36
```

---

## 6. SSH endurecido y usuario propio

> Mantener **una sesión abierta** mientras se toca SSH y probar siempre desde **otra ventana**.
> Si algo sale mal, se arregla desde la sesión que sigue abierta.

**Sistema al día:**

```bash
sudo apt update && sudo apt full-upgrade -y
```

**Usuario propio con sudo** (su contraseña solo sirve para `sudo`, no para entrar):

```bash
sudo adduser dani
sudo usermod -aG sudo dani
sudo mkdir -p /home/dani/.ssh
sudo cp ~/.ssh/authorized_keys /home/dani/.ssh/
sudo chown -R dani:dani /home/dani/.ssh
sudo chmod 700 /home/dani/.ssh
sudo chmod 600 /home/dani/.ssh/authorized_keys
```

Comprobar en otra ventana que `dani` entra y que `sudo whoami` responde `root` **antes** de
seguir.

**Configuración de SSH** en `/etc/ssh/sshd_config.d/10-hardening.conf`:

```
# Solo se entra con clave, nunca con contraseña
PasswordAuthentication no
KbdInteractiveAuthentication no
PubkeyAuthentication yes
# Root no puede entrar por SSH (se usa sudo desde tu usuario)
PermitRootLogin no
# Solo tu usuario puede entrar por SSH (ni siquiera "ubuntu")
AllowUsers dani
```

¿Por qué un archivo en `sshd_config.d/` con `10-` delante? `sshd` lee esos archivos en orden
alfabético y, para cada opción, **se queda con el primer valor que encuentra**. Con un número
bajo, nuestra configuración gana a la que trae la imagen de Oracle (`60-cloudimg-settings.conf`).

```bash
sudo sshd -t                     # valida la sintaxis (sin salida = bien)
sudo systemctl restart ssh
sudo sshd -T | grep -Ei 'passwordauthentication|kbdinteractive|permitrootlogin|allowusers'
```

**Actualizaciones de seguridad automáticas**: en esta imagen ya vienen activadas.

```bash
cat /etc/apt/apt.conf.d/20auto-upgrades
# APT::Periodic::Update-Package-Lists "1";
# APT::Periodic::Unattended-Upgrade "1";
```

Si no existiera: `sudo apt install -y unattended-upgrades && sudo dpkg-reconfigure -plow unattended-upgrades`.

---

## 7. Firewall en dos capas

El tráfico de Internet pasa por **dos filtros** y hay que abrir los puertos en los dos.

**Capa 1 — Security List** (fuera de la máquina, en la consola): `fitness-vcn` → **Security** →
`Default Security List for fitness-vcn` → **Add Ingress Rules**:

| Stateless | Source CIDR | Protocolo | Puerto destino | Descripción |
|---|---|---|---|---|
| No | `0.0.0.0/0` | TCP | 22 | (ya venía) |
| No | `0.0.0.0/0` | TCP | 80 | HTTP |
| No | `0.0.0.0/0` | TCP | 443 | HTTPS |

**Capa 2 — iptables** (dentro de la máquina). La imagen de Ubuntu de Oracle trae reglas propias
que **rechazan todo menos SSH**. Es la trampa típica: se abre la Security List y no funciona nada.
Las reglas se evalúan de arriba abajo, así que 80 y 443 van **antes del `REJECT`**:

```bash
sudo iptables -L INPUT -n --line-numbers    # ver en qué posición está el REJECT
sudo iptables -I INPUT <pos-del-REJECT>     -p tcp -m state --state NEW --dport 80  -j ACCEPT
sudo iptables -I INPUT <pos-del-REJECT + 1> -p tcp -m state --state NEW --dport 443 -j ACCEPT
sudo netfilter-persistent save              # sin esto se pierden al reiniciar
```

Estado final:

```
num  target  prot  ...                          
1    ACCEPT  0     ... state RELATED,ESTABLISHED
2    ACCEPT  1     ...                          (icmp)
3    ACCEPT  0     ...                          (lo)
4    ACCEPT  6     ... state NEW tcp dpt:22
5    ACCEPT  6     ... state NEW tcp dpt:80
6    ACCEPT  6     ... state NEW tcp dpt:443
7    REJECT  0     ... reject-with icmp-host-prohibited
```

> **Docker se salta la cadena `INPUT`.** Un puerto publicado con `ports:` en Compose queda abierto
> aunque iptables no lo permita, porque Docker mete sus reglas por otro camino (NAT + `FORWARD`).
> Lo mismo pasa con `ufw`. Por eso la capa que de verdad protege los puertos de los contenedores
> es la **Security List**, y por eso en `compose.prod.yaml` **solo Caddy publica puertos**.

---

## 8. Docker

Desde el **repositorio oficial de Docker** (el paquete `docker.io` de Ubuntu va atrasado). apt
detecta solo que la máquina es ARM y baja los paquetes `arm64`.

```bash
sudo apt-get update
sudo apt-get install -y ca-certificates curl
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc

sudo tee /etc/apt/sources.list.d/docker.sources > /dev/null <<EOF
Types: deb
URIs: https://download.docker.com/linux/ubuntu
Suites: $(. /etc/os-release && echo "${UBUNTU_CODENAME:-$VERSION_CODENAME}")
Components: stable
Signed-By: /etc/apt/keyrings/docker.asc
EOF

sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
```

**Límite de logs** (por defecto crecen sin límite y pueden llenar el disco). Solo afecta a los
contenedores creados después:

```bash
sudo tee /etc/docker/daemon.json > /dev/null <<EOF
{
  "log-driver": "json-file",
  "log-opts": { "max-size": "10m", "max-file": "3" }
}
EOF
sudo systemctl restart docker
```

**Docker sin `sudo`**: `sudo usermod -aG docker dani` y volver a entrar por SSH.

> El grupo `docker` **equivale a root**: quien lanza contenedores puede montar el disco entero
> del servidor dentro de uno. Aquí no añade riesgo porque `dani` ya tiene `sudo`, pero no se
> mete nunca en ese grupo a un usuario que no deba ser administrador.

---

## 9. Dominio con DuckDNS

En [duckdns.org](https://www.duckdns.org): subdominio `forja-gym`, *current ip* `143.47.44.36`.

- El **token** de DuckDNS es una contraseña (permite cambiar a dónde apunta el dominio): no se
  comparte ni se sube a ningún repo.
- Como la IP es reservada, **no hace falta** el script de actualización automática de DuckDNS.
- Los nombres no admiten puntos: `forja.gym.duckdns.org` sería un subdominio de `gym.duckdns.org`
  (de otra persona) y resuelve a su IP.

```powershell
Resolve-DnsName forja-gym.duckdns.org     # debe dar 143.47.44.36
```

En la tarjeta del despliegue: `SITE_ADDRESS=forja-gym.duckdns.org` en el `.env` del servidor →
Caddy pide el certificado HTTPS a Let's Encrypt (ver `setup-prod.md` § 8).

---

## 10. Comprobaciones

Las de la tarjeta, todas superadas:

| Comprobación | Cómo (desde el PC salvo que se diga) | Resultado esperado |
|---|---|---|
| Entrar con clave | `ssh -i "$HOME\.ssh\fitness_oracle" dani@143.47.44.36` | Entra |
| Contraseña rechazada | `ssh -o PubkeyAuthentication=no -o PreferredAuthentications=password dani@143.47.44.36` | `Permission denied (publickey)` |
| Root rechazado | `ssh -i "$HOME\.ssh\fitness_oracle" root@143.47.44.36` | Rechazado |
| Arquitectura | `uname -m` (en el servidor) | `aarch64` |
| Docker | `docker run --rm hello-world` (en el servidor, sin sudo) | `Hello from Docker!` |
| Puerto 80 desde Internet | `docker run -d --name nginx-prueba --restart unless-stopped -p 80:80 nginx:alpine` en el servidor; `curl.exe -I http://forja-gym.duckdns.org` | `HTTP/1.1 200 OK` |
| Tras reiniciar | `sudo reboot` y repetir el `curl` | Sigue respondiendo (firewall persistente + Docker arranca solo) |

Después se borró la prueba: `docker rm -f nginx-prueba && docker image rm nginx:alpine`.

---

## 11. Problemas conocidos

### "Out of capacity for shape VM.Standard.A1.Flex"

Oracle no tiene máquinas ARM libres en la región. Madrid solo tiene un AD, así que no se puede
cambiar de zona. Lo que se probó:

1. Pedir menos (1 OCPU / 6 GB) o fijar el *fault domain* a mano: no bastó.
2. **Script de reintento** en Cloud Shell (abajo): con la cuenta gratuita estuvo horas sin éxito.
3. **Upgrade a Pay As You Go** + el mismo script con `2 12`: entró enseguida. Las cuentas de pago
   tienen prioridad.

El script va en **Cloud Shell** (icono `>_` de la consola: Linux con la CLI `oci` ya autenticada).
Antes hay que copiar allí la clave pública en `~/fitness_oracle.pub`. Uso:
`./crear-instancia.sh [OCPUS] [MEMORIA_GB]` (por defecto 1 / 6). Cloud Shell se cierra tras
~20 min sin tocar el teclado y el script se para con él.

```bash
#!/usr/bin/env bash
# Reintenta crear la instancia Always Free hasta que Oracle tenga capacidad.
# Uso: ./crear-instancia.sh [OCPUS] [MEMORIA_GB]   (por defecto 1 OCPU / 6 GB)
set -uo pipefail

OCPUS="${1:-1}"
MEMORY_GB="${2:-6}"
SHAPE="VM.Standard.A1.Flex"
NAME="fitness-server"
SUBNET_NAME="public subnet-fitness-vcn"
SSH_KEY_FILE="$HOME/fitness_oracle.pub"
WAIT_SECONDS=90

# En Cloud Shell el OCID del tenancy (compartment raíz) viene en esta variable
TENANCY="${OCI_TENANCY:?No encuentro OCI_TENANCY. ¿Estás en Cloud Shell?}"
[ -f "$SSH_KEY_FILE" ] || { echo "Falta $SSH_KEY_FILE"; exit 1; }

echo "Buscando zona, subred e imagen..."
AD=$(oci iam availability-domain list --compartment-id "$TENANCY" \
  --query 'data[0].name' --raw-output)
SUBNET_ID=$(oci network subnet list --compartment-id "$TENANCY" \
  --display-name "$SUBNET_NAME" --query 'data[0].id' --raw-output)
# Ubuntu 24.04 compatible con ARM (aarch64), la más reciente y sin "Minimal"
IMAGE_ID=$(oci compute image list --compartment-id "$TENANCY" \
  --operating-system "Canonical Ubuntu" --operating-system-version "24.04" \
  --shape "$SHAPE" --sort-by TIMECREATED --sort-order DESC \
  --query 'data[?!contains("display-name", `"Minimal"`)] | [0].id' --raw-output)

for var in AD SUBNET_ID IMAGE_ID; do
  if [ -z "${!var}" ] || [ "${!var}" = "null" ]; then
    echo "No he podido obtener $var. Revisa los nombres del script."; exit 1
  fi
done
echo "Zona:   $AD"
echo "Subred: $SUBNET_ID"
echo "Imagen: $IMAGE_ID"

# Por si ya existe (p. ej. creada a mano en la consola), no duplicarla
EXISTING=$(oci compute instance list --compartment-id "$TENANCY" --display-name "$NAME" \
  --query 'data[?"lifecycle-state"!=`"TERMINATED"`] | [0].id' --raw-output 2>/dev/null)
if [ -n "$EXISTING" ] && [ "$EXISTING" != "null" ]; then
  echo "Ya existe una instancia $NAME ($EXISTING). No hago nada."; exit 0
fi

attempt=0
while true; do
  attempt=$((attempt + 1))
  echo "[$(date '+%H:%M:%S')] Intento $attempt ($OCPUS OCPU / $MEMORY_GB GB)..."
  OUTPUT=$(oci compute instance launch \
    --compartment-id "$TENANCY" \
    --availability-domain "$AD" \
    --display-name "$NAME" \
    --shape "$SHAPE" \
    --shape-config "{\"ocpus\": $OCPUS, \"memoryInGBs\": $MEMORY_GB}" \
    --image-id "$IMAGE_ID" \
    --subnet-id "$SUBNET_ID" \
    --assign-public-ip true \
    --ssh-authorized-keys-file "$SSH_KEY_FILE" 2>&1)

  if [ $? -eq 0 ]; then
    echo "¡Instancia creada! Ve a Compute > Instances en la consola."
    break
  elif echo "$OUTPUT" | grep -qiE "out of (host )?capacity"; then
    echo "  Sin capacidad. Reintento en ${WAIT_SECONDS}s."
  elif echo "$OUTPUT" | grep -qi "TooManyRequests"; then
    echo "  Demasiadas peticiones. Espero el doble."
    sleep "$WAIT_SECONDS"
  else
    # Cualquier otro error (límites, permisos, datos mal) no se arregla reintentando
    echo "  Error inesperado, paro el script:"
    echo "$OUTPUT"
    exit 1
  fi
  sleep "$WAIT_SECONDS"
done
```

Entre intentos pasan ~3 min y no 90 s: cuando no hay capacidad, la CLI reintenta por dentro
antes de devolver el error. La hora que imprime es UTC.

### Se abrió la Security List pero el puerto no responde

Falta la capa 2: las reglas de iptables de la imagen de Oracle (§ 7). Comprobar que 80/443 están
**antes** del `REJECT` y que se guardaron con `netfilter-persistent save`.

### Me he quedado fuera por SSH

Consola → instancia → **Console connection** (*Launch Cloud Shell connection*): da acceso a la
consola serie sin pasar por SSH. Para entrar ahí hace falta un usuario con contraseña: `dani` la
tiene (la de `sudo`).

---

## 12. Chuleta de operación

```powershell
# Entrar (PC)
ssh -i "$HOME\.ssh\fitness_oracle" dani@forja-gym.duckdns.org
```

```bash
# En el servidor
docker ps                                  # contenedores en marcha
docker system df                           # espacio usado por Docker
df -h /                                    # espacio del disco
free -h                                    # memoria
sudo iptables -L INPUT -n --line-numbers   # reglas del firewall
cat /var/run/reboot-required 2>/dev/null   # ¿hay que reiniciar por actualizaciones?
sudo reboot
```

Costes: revisar de vez en cuando **Billing → Cost Analysis** en la consola (debe estar en 0 €).
