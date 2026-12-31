# Runbook del servidor de producción (Oracle Cloud)

Cómo se creó y se aseguró el servidor donde corre la app, cómo se despliega en él y cómo se
mantiene. Sirve para **repetirlo desde cero** y para **entender por qué está así**: cada sección
explica primero la idea y después los comandos, con lo que debe salir. El porqué de las piezas
del stack (Compose, Caddy, `SITE_ADDRESS`) está en `setup-prod.md` § 7 y § 8.

> Tareas de Trello: *"Crear y asegurar el servidor en Oracle Cloud"* (§ 1–10), *"Desplegar a
> mano con Docker Compose y Caddy"* y *"Publicar las imágenes en GitHub Container Registry"*
> (§ 11), *"Añadir backups de MySQL y monitorización básica"* (§ 12) y *"Desplegar
> automáticamente al hacer merge en main"* (§ 13).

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
11. [Despliegue de la app (a mano)](#11-despliegue-de-la-app-a-mano) (incluye § 11.9: consultar la base de datos, § 11.10: claves RSA de los JWT y § 11.11: migración de la configuración a la raíz)
12. [Backups y monitorización](#12-backups-y-monitorización)
13. [Despliegue automático (CI/CD)](#13-despliegue-automático-cicd)
14. [Problemas conocidos](#14-problemas-conocidos)
15. [Chuleta de operación](#15-chuleta-de-operación)

---

## 1. Resumen del servidor

**La idea.** Un servidor es un ordenador encendido las 24 horas en un centro de datos, con una
IP pública para que se pueda llegar a él desde Internet. Aquí es una **máquina virtual** (un
trozo de un servidor físico más grande) que Oracle presta gratis dentro de su plan *Always Free*.
Tu PC solo se usa para entrar por SSH y darle órdenes: con el PC apagado, la app sigue en marcha.

```
Tu PC ──SSH (22)──────────────┐
                              ▼
Internet ──80/443──▶ [Security List] ──▶ [iptables] ──▶ fitness-server (Ubuntu ARM)
                       (firewall de Oracle)  (firewall de la máquina)   └─ Docker: caddy, web, api, mysql
```

| Qué | Valor |
|---|---|
| Proveedor / región | Oracle Cloud, **Spain Central (Madrid)**, `eu-madrid-1`, AD-1 |
| Instancia | `fitness-server` |
| Forma | `VM.Standard.A1.Flex` (ARM, **2 OCPU / 12 GB**) — Always Free |
| Sistema | Ubuntu 24.04 **aarch64** (ARM de 64 bits) |
| Disco | Boot volume por defecto (~47 GB) |
| VCN | `fitness-vcn` (`10.0.0.0/16`) |
| Subred | `public subnet-fitness-vcn` (`10.0.0.0/24`) |
| Security List | `Default Security List for fitness-vcn` |
| IP pública | `143.47.44.36` (reservada, nombre `fitness-ip`) |
| Dominio | `forja-gym.duckdns.org` |
| Usuario SSH | `dani` (con `sudo` y grupo `docker`) |
| Usuario de despliegue | `deploy`: solo puede ejecutar `ops/deploy.sh` (§ 13) |
| Claves SSH | `fitness_oracle` (la tuya) y `fitness_deploy` (la de GitHub), ed25519, en el PC |
| Puertos abiertos | 22 (SSH), 80 (HTTP), 443 (HTTPS) |

- **OCPU / ARM.** Una OCPU de Oracle equivale a un núcleo físico. ARM es otra arquitectura de
  procesador (la de los móviles y los Mac recientes), distinta de la x86 de tu PC. Por eso las
  imágenes Docker tienen que construirse para ARM (`linux/arm64`, § 11.3).
- Los nombres de red (VCN, subred, Security List, IP) son los que habría que importar si algún
  día se gestiona la infraestructura con Terraform.

---

## 2. Cuenta de Oracle Cloud

**La idea.** *Always Free* son recursos gratis **para siempre** (no una prueba de 30 días), con
límites. La cuenta se pasó a *Pay As You Go* (pago por uso) solo para tener prioridad al pedir
máquinas ARM; lo que esté dentro de los límites sigue costando 0 €. Por eso hay una alerta de
presupuesto: si algo empezara a costar dinero, llega un correo.

- Cuenta **Individual**, región de origen **Madrid**. La región de origen **no se puede cambiar**,
  y los recursos Always Free solo se pueden crear en ella.
- Al registrarse, el banco tiene que aprobar la verificación 3-D Secure de la tarjeta. Si la
  notificación no llega, es el banco el que bloquea el cargo: hay que llamarles.
- Se pasó a **Pay As You Go** porque con la cuenta gratuita nunca había capacidad ARM en Madrid
  (ver § 14). Solo se cobra lo que **no** lleve la etiqueta *Always Free-eligible*.
  - Al hacer el upgrade, Oracle **retiene ~93 €** en la tarjeta como comprobación. No es un
    cobro y se libera sola en unos días.
  - Datos fiscales: *Tax information is not available* → *Not Registered* (particular sin IVA).
- **Alerta de presupuesto** `presupuesto-cero`: presupuesto mensual mínimo, con aviso por correo
  al **1 %** del gasto real. Solo avisa (no apaga nada) y llega con unas horas de retraso.
- Recomendado: **MFA** (un segundo factor, como una app de códigos) en el usuario de la consola.
  Quien entre en la consola puede borrar el servidor entero.

Límites Always Free que no hay que pasar (en total, entre todas las instancias): **4 OCPU y
24 GB** en ARM, **200 GB** de disco, **20 GB** de Object Storage (§ 12).

---

## 3. Clave SSH

**La idea.** SSH es la forma de abrir una terminal en el servidor a través de Internet, cifrada.
En vez de contraseña se usa un **par de claves**:

| Fichero | Qué es | Dónde está |
|---|---|---|
| `fitness_oracle` | Clave **privada**. Es la que demuestra que eres tú. | **Solo** en el PC. Nunca se copia ni se comparte. |
| `fitness_oracle.pub` | Clave **pública**. Se puede enseñar sin problema. | En el servidor (`~/.ssh/authorized_keys`) |

Al conectar, el servidor comprueba que tienes la privada que corresponde a una de las públicas
que tiene apuntadas, sin que la privada viaje nunca por la red. Es mucho más seguro que una
contraseña: no se puede adivinar probando.

Se genera en el PC (PowerShell):

```powershell
ssh-keygen -t ed25519 -C "fitness-oracle" -f "$HOME\.ssh\fitness_oracle"
```

- `-t ed25519`: el tipo de clave moderno (corta y segura). `-C`: un comentario para reconocerla.
  `-f`: dónde guardarla. Crea los dos ficheros de la tabla.
- Se usa `"$HOME\.ssh\..."` y no `~/.ssh/...`: PowerShell no expande `~` al pasárselo a programas
  externos y `ssh-keygen` falla con *No such file or directory*.
- Con **passphrase** (contraseña de la propia clave): si alguien copiara el fichero, no le
  serviría sin ella.

---

## 4. Red (VCN)

**La idea.** Antes de crear la máquina hay que crear **su red**: una VCN (*Virtual Cloud
Network*) es una red privada virtual dentro de Oracle, como la red de casa pero en la nube.
Dentro tiene **subredes**. La **pública** tiene salida a Internet a través de un *Internet
Gateway* (la "puerta" de la red); ahí va el servidor.

Menú ☰ → **Networking** → **Virtual Cloud Networks** → **Start VCN Wizard** →
*Create VCN with Internet Connectivity*, nombre `fitness-vcn`, CIDR por defecto.

- **CIDR** es la forma de escribir un rango de IPs: `10.0.0.0/16` son todas las que empiezan por
  `10.0.`. Son IPs privadas, solo valen dentro de la VCN.
- El asistente crea la VCN, una subred pública, otra privada (no se usa), el Internet Gateway, el
  NAT Gateway y las **Security Lists** (el firewall de la red, § 7). Todo gratis.
- La subred pública usa la `Default Security List for fitness-vcn`.

---

## 5. Instancia e IP reservada

**La idea.** La **instancia** es la máquina virtual. La **forma** (*shape*) es su tamaño: cuántas
CPU y cuánta memoria. Su IP pública, por defecto, es **efímera**: si se borra y se recrea la
instancia, cambia, y el dominio dejaría de apuntar a ella. Una IP **reservada** es tuya aunque la
instancia desaparezca.

**Compute** → **Instances** → **Create instance**:

- Nombre `fitness-server`, imagen **Canonical Ubuntu 24.04** (no la *Minimal*, que trae muy
  pocas herramientas), forma **`VM.Standard.A1.Flex`** con 2 OCPU / 12 GB.
- Red: `fitness-vcn` / `public subnet-fitness-vcn`, con IP pública.
- SSH: subir **solo** `fitness_oracle.pub`, **una vez** (si se añade dos veces queda duplicada en
  la misma línea de `authorized_keys`).
- Shielded instance (Secure Boot, etc.) desactivado; plugins del Cloud Agent por defecto.

Como casi nunca hay capacidad ARM libre, se creó con el **script de reintento** de § 14.

**IP reservada**: instancia → **Networking** → VNIC primaria → **IP administration** → ⋮ en la IP
privada → **Edit** → *Reserved public IP* → crear `fitness-ip`. Si no deja pasar directamente de
*Ephemeral* a *Reserved*, primero *No public IP* y luego *Reserved*. (La VNIC es la "tarjeta de
red" virtual de la instancia.)

Primera conexión (el usuario por defecto de la imagen es `ubuntu`):

```powershell
ssh -i "$HOME\.ssh\fitness_oracle" ubuntu@143.47.44.36
```

`-i` indica qué clave privada usar. La primera vez pregunta si confías en la **huella** del
servidor (su identificación): se contesta `yes` y queda guardada en `~/.ssh/known_hosts`. Si un
día cambiara, SSH avisaría, porque podría ser otro servidor haciéndose pasar por el tuyo.

---

## 6. SSH endurecido y usuario propio

**La idea.** En cuanto un servidor tiene IP pública, empiezan a llegar robots probando
contraseñas por SSH (miles al día). "Endurecer" es cerrar todo lo que no hace falta:

- Solo se entra con **clave**, nunca con contraseña: los robots no tienen nada que adivinar.
- **Root** (el administrador total) no puede entrar directamente. Se entra con un usuario normal
  y se usa `sudo` para lo que necesite permisos de administrador: queda registrado y hay que
  hacerlo a propósito.
- Solo pueden entrar los usuarios de una **lista** (`AllowUsers`).

> Mantener **una sesión abierta** mientras se toca SSH y probar siempre desde **otra ventana**.
> Si algo sale mal, se arregla desde la sesión que sigue abierta. Si se cierran todas con una
> configuración rota, no hay forma de volver a entrar (§ 14).

**Sistema al día:**

```bash
sudo apt update && sudo apt full-upgrade -y
```

`apt update` descarga la lista de versiones disponibles; `full-upgrade` instala las nuevas.
`-y` contesta "sí" a la pregunta de confirmación.

**Usuario propio con sudo** (su contraseña solo sirve para `sudo`, no para entrar):

```bash
sudo adduser dani                                   # crea el usuario (pide una contraseña)
sudo usermod -aG sudo dani                          # lo añade (-a) al grupo (-G) "sudo"
sudo mkdir -p /home/dani/.ssh
sudo cp ~/.ssh/authorized_keys /home/dani/.ssh/     # la misma clave pública que "ubuntu"
sudo chown -R dani:dani /home/dani/.ssh             # que sea de dani, no de root
sudo chmod 700 /home/dani/.ssh                      # carpeta: solo dani
sudo chmod 600 /home/dani/.ssh/authorized_keys      # fichero: solo dani (lectura y escritura)
```

SSH **ignora** `authorized_keys` si otros usuarios pueden escribir en él: por eso los `chown` y
`chmod`. Los números de `chmod` son permisos: `7` = leer, escribir y entrar; `6` = leer y
escribir; `0` = nada; en orden: dueño, grupo, resto.

Comprobar en otra ventana que `dani` entra y que `sudo whoami` responde `root` **antes** de
seguir.

**Configuración de SSH** en `/etc/ssh/sshd_config.d/10-hardening.conf` (`sudo nano` para editar):

```
# Solo se entra con clave, nunca con contraseña
PasswordAuthentication no
KbdInteractiveAuthentication no
PubkeyAuthentication yes
# Root no puede entrar por SSH (se usa sudo desde tu usuario)
PermitRootLogin no
# Solo estos usuarios pueden entrar por SSH (ni siquiera "ubuntu"); "deploy" se añadió en § 13
AllowUsers dani deploy
```

¿Por qué un archivo en `sshd_config.d/` con `10-` delante? `sshd` lee esos archivos en orden
alfabético y, para cada opción, **se queda con el primer valor que encuentra**. Con un número
bajo, nuestra configuración gana a la que trae la imagen de Oracle (`60-cloudimg-settings.conf`).

```bash
sudo sshd -t                     # valida la sintaxis (sin salida = bien)
sudo systemctl restart ssh       # aplica los cambios (las sesiones abiertas siguen)
sudo sshd -T | grep -Ei 'passwordauthentication|kbdinteractive|permitrootlogin|allowusers'
```

`sshd -T` muestra la configuración **que de verdad se aplica**, ya juntados todos los ficheros.
Debe salir `passwordauthentication no`, `kbdinteractiveauthentication no`, `permitrootlogin no`
y `allowusers dani deploy`.

**Actualizaciones de seguridad automáticas**: en esta imagen ya vienen activadas. Ubuntu instala
solo los parches de seguridad cada día (*unattended upgrades*):

```bash
cat /etc/apt/apt.conf.d/20auto-upgrades
# APT::Periodic::Update-Package-Lists "1";
# APT::Periodic::Unattended-Upgrade "1";
```

Si no existiera: `sudo apt install -y unattended-upgrades && sudo dpkg-reconfigure -plow unattended-upgrades`.
Algunas actualizaciones (las del núcleo) necesitan reiniciar: lo indica
`/var/run/reboot-required` (ver la chuleta, § 15).

---

## 7. Firewall en dos capas

**La idea.** Un firewall decide qué conexiones pueden entrar según el **puerto** (el "número de
puerta" de cada servicio: 22 = SSH, 80 = HTTP, 443 = HTTPS). Aquí hay **dos** firewalls seguidos,
y una conexión solo llega si los dos la dejan pasar:

```
Internet ──▶ Capa 1: Security List (Oracle, fuera de la máquina) ──▶ Capa 2: iptables (dentro) ──▶ servicio
```

**Capa 1 — Security List** (en la consola): `fitness-vcn` → **Security** →
`Default Security List for fitness-vcn` → **Add Ingress Rules** (*ingress* = tráfico de entrada):

| Stateless | Source CIDR | Protocolo | Puerto destino | Descripción |
|---|---|---|---|---|
| No | `0.0.0.0/0` | TCP | 22 | (ya venía) |
| No | `0.0.0.0/0` | TCP | 80 | HTTP |
| No | `0.0.0.0/0` | TCP | 443 | HTTPS |

- `0.0.0.0/0` = desde cualquier IP. El 22 tiene que estar abierto a todo porque GitHub entra por
  SSH desde IPs que cambian (§ 13); lo protege que solo se entra con clave (§ 6).
- *Stateless: No* = las respuestas a una conexión permitida salen solas, sin reglas extra.

**Capa 2 — iptables** (dentro de la máquina). La imagen de Ubuntu de Oracle trae reglas propias
que **rechazan todo menos SSH**. Es la trampa típica: se abre la Security List y no funciona nada.
Las reglas se miran de arriba abajo y gana la primera que encaja, así que 80 y 443 van **antes
del `REJECT`**:

```bash
sudo iptables -L INPUT -n --line-numbers    # ver en qué posición está el REJECT
sudo iptables -I INPUT <pos-del-REJECT>     -p tcp -m state --state NEW --dport 80  -j ACCEPT
sudo iptables -I INPUT <pos-del-REJECT + 1> -p tcp -m state --state NEW --dport 443 -j ACCEPT
sudo netfilter-persistent save              # sin esto se pierden al reiniciar
```

- `-L INPUT -n --line-numbers`: lista las reglas de entrada, numeradas.
- `-I INPUT <pos>`: **inserta** la regla en esa posición (empujando el `REJECT` hacia abajo).
- `--state NEW --dport 80 -j ACCEPT`: acepta conexiones nuevas al puerto 80.

Estado final:

```
num  target  prot  ...
1    ACCEPT  0     ... state RELATED,ESTABLISHED   ← respuestas de conexiones ya aceptadas
2    ACCEPT  1     ...                          (icmp, el "ping")
3    ACCEPT  0     ...                          (lo, el propio servidor hablando consigo)
4    ACCEPT  6     ... state NEW tcp dpt:22
5    ACCEPT  6     ... state NEW tcp dpt:80
6    ACCEPT  6     ... state NEW tcp dpt:443
7    REJECT  0     ... reject-with icmp-host-prohibited   ← todo lo demás, rechazado
```

> **Docker se salta la cadena `INPUT`.** Un puerto publicado con `ports:` en Compose queda abierto
> aunque iptables no lo permita, porque Docker mete sus reglas por otro camino (NAT + `FORWARD`).
> Lo mismo pasa con `ufw`. Por eso la capa que de verdad protege los puertos de los contenedores
> es la **Security List**, y por eso en `compose.prod.yaml` **solo Caddy publica puertos**.

---

## 8. Docker

**La idea.** La app corre en **contenedores** Docker (§ 11.0). En el servidor hace falta el
motor de Docker y el plugin de Compose. Se instalan desde el **repositorio oficial de Docker**,
porque el paquete `docker.io` de Ubuntu va atrasado. apt detecta solo que la máquina es ARM y
baja los paquetes `arm64`.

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

- El `curl ... gpg` descarga la **firma** de Docker: apt la usa para comprobar que los paquetes
  vienen de verdad de Docker y no han sido manipulados.
- El fichero `docker.sources` le dice a apt **dónde** está el repositorio de Docker. `Suites`
  se rellena solo con el nombre de la versión de Ubuntu (`noble` en la 24.04).
- `docker-ce` es el motor; `docker-compose-plugin` añade `docker compose`.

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

Es el límite **por defecto** de este servidor. `compose.prod.yaml` lo repite (§ 12.5) para que
el límite viaje con el proyecto y no dependa de cómo esté configurado cada servidor.

**Docker sin `sudo`**: `sudo usermod -aG docker dani` y volver a entrar por SSH (los grupos se
leen al iniciar sesión).

> El grupo `docker` **equivale a root**: quien lanza contenedores puede montar el disco entero
> del servidor dentro de uno. Aquí no añade riesgo porque `dani` ya tiene `sudo`, pero no se
> mete nunca en ese grupo a un usuario que no deba ser administrador. Por eso `deploy` (§ 13)
> **no** está en él.

---

## 9. Dominio con DuckDNS

**La idea.** Un **dominio** es un nombre fácil de recordar que apunta a una IP. El **DNS** es la
"agenda" de Internet que traduce el nombre a la IP. **DuckDNS** da subdominios gratis
(`algo.duckdns.org`). Hace falta un dominio por dos motivos: es más cómodo que una IP, y
**Let's Encrypt no da certificados HTTPS a IPs sueltas**, solo a dominios (§ 11.0).

En [duckdns.org](https://www.duckdns.org): subdominio `forja-gym`, *current ip* `143.47.44.36`.

- El **token** de DuckDNS es una contraseña (permite cambiar a dónde apunta el dominio): no se
  comparte ni se sube a ningún repo.
- Como la IP es reservada (§ 5), **no hace falta** el script de actualización automática de
  DuckDNS (ese script es para IPs que cambian, como las de casa).
- Los nombres no admiten puntos: `forja.gym.duckdns.org` sería un subdominio de
  `gym.duckdns.org` (de otra persona) y resuelve a su IP.

Comprobar desde el PC:

```powershell
Resolve-DnsName forja-gym.duckdns.org     # debe dar 143.47.44.36
```

Con `SITE_ADDRESS=forja-gym.duckdns.org` en el `.env` del servidor, Caddy pide el certificado
HTTPS a Let's Encrypt (§ 11.0 y `setup-prod.md` § 8).

---

## 10. Comprobaciones

Las de la tarjeta, todas superadas. Cada una demuestra una de las cosas de las secciones
anteriores:

| Comprobación | Cómo (desde el PC salvo que se diga) | Resultado esperado | Qué demuestra |
|---|---|---|---|
| Entrar con clave | `ssh -i "$HOME\.ssh\fitness_oracle" dani@143.47.44.36` | Entra | La clave y el usuario (§ 3, § 6) |
| Contraseña rechazada | `ssh -o PubkeyAuthentication=no -o PreferredAuthentications=password dani@143.47.44.36` | `Permission denied (publickey)` | Ni siquiera ofrece la contraseña (§ 6) |
| Root rechazado | `ssh -i "$HOME\.ssh\fitness_oracle" root@143.47.44.36` | Rechazado | `PermitRootLogin no` (§ 6) |
| Arquitectura | `uname -m` (en el servidor) | `aarch64` | Es ARM: las imágenes deben ser `arm64` |
| Docker | `docker run --rm hello-world` (en el servidor, sin sudo) | `Hello from Docker!` | Docker instalado y `dani` en el grupo (§ 8) |
| Puerto 80 desde Internet | `docker run -d --name nginx-prueba --restart unless-stopped -p 80:80 nginx:alpine` en el servidor; `curl.exe -I http://forja-gym.duckdns.org` | `HTTP/1.1 200 OK` | Las dos capas del firewall y el dominio (§ 7, § 9) |
| Tras reiniciar | `sudo reboot` y repetir el `curl` | Sigue respondiendo | Reglas de iptables guardadas y Docker arranca solo |

Después se borró la prueba: `docker rm -f nginx-prueba && docker image rm nginx:alpine`.

---

## 11. Despliegue de la app (a mano)

La app está en `https://forja-gym.duckdns.org`. Esta sección explica **cómo se puso ahí** y
**cómo funciona por dentro**, para poder repetirlo o arreglar algo sin tener que adivinar.

Se hizo **a mano a propósito**: así se entiende cada pieza antes de automatizarla en las
tarjetas siguientes. Desde la tarjeta de GHCR, el servidor ya **no construye** las imágenes:
las descarga ya hechas (ver § 11.3).

### 11.0 Las ideas antes de los comandos

**Qué hay corriendo en el servidor.** Cuatro contenedores, cada uno con una sola tarea:

| Contenedor | Qué hace | ¿Se puede llegar desde Internet? |
|---|---|---|
| `caddy` | La puerta de entrada: recibe todas las visitas y las reparte. También se encarga del HTTPS. | **Sí**, puertos 80 y 443 |
| `web` | Nginx con el front de Angular ya compilado (HTML, JS, CSS). | No, solo a través de Caddy |
| `api` | El backend de Spring Boot. | No, solo a través de Caddy |
| `mysql` | La base de datos. | No, solo la usa el `api` |

**El camino de una petición.** Cuando alguien abre la app en el móvil:

```
Móvil ──HTTPS──▶ caddy ──¿la ruta empieza por /api/?──── sí ──▶ api ──▶ mysql
                        └──────────────────────────────── no ──▶ web (devuelve el front)
```

1. El móvil pide `https://forja-gym.duckdns.org`. DuckDNS traduce el nombre a la IP del servidor.
2. Caddy recibe la petición. Como no empieza por `/api/`, se la pasa a `web`, que devuelve la
   app de Angular.
3. Ya en el navegador, la app llama a `/api/workout-service/...` (por ejemplo, para hacer login).
   Caddy ve el `/api/` y se lo pasa a `api`, que consulta `mysql` y responde.

A esto se le llama **proxy inverso** (*reverse proxy*): un único punto que recibe todo y lo
reenvía al servicio que toca. Ventajas:

- **Solo hay una puerta abierta.** MySQL y el API no son accesibles desde fuera, así que nadie
  puede atacarlos directamente.
- **Un solo origen.** Para el navegador, el front y el API vienen del mismo dominio, así que no
  hay problemas de CORS.
- **HTTPS en un solo sitio.** Solo Caddy tiene que saber de certificados.

**Cómo se hablan los contenedores entre sí.** Docker Compose crea una **red interna** para los
servicios de un mismo fichero, y cada uno se puede llamar **por su nombre** como si fuera un
dominio: Caddy habla con `api:8080`, el API con `mysql:3306`. Esa red no se ve desde fuera.

**Cómo consigue Caddy el candado (HTTPS).** Let's Encrypt es una entidad que da certificados
gratis. Antes de darte uno comprueba que el dominio es tuyo: se conecta por el puerto 80 a
`forja-gym.duckdns.org` y Caddy le responde con una prueba. Por eso hacía falta que el dominio
apuntara ya a la IP y que el 80 estuviera abierto. Caddy hace todo esto solo, y renueva el
certificado antes de que caduque (duran 90 días).

**Dónde se guardan los datos.** Un contenedor es desechable: si se borra, se pierde lo que haya
dentro. Por eso los datos de MySQL van en un **volumen** (`mysql-data`), un espacio de disco que
gestiona Docker y que sobrevive aunque se borre o se actualice el contenedor. Caddy guarda sus
certificados en otro volumen (`caddy-data`).

**Qué ficheros intervienen** (en `fitness-api/`):

| Fichero | Qué es | ¿En git? |
|---|---|---|
| `compose.prod.yaml` | La "receta": qué contenedores hay, de qué imagen sale cada uno, cómo se configuran y cómo se conectan. | Sí |
| `Caddyfile` | Las reglas de reparto de Caddy (qué rutas van al API y cuáles al front). | Sí |
| `.env` | Las contraseñas y secretos. Compose los mete donde el YAML pone `${...}`. | **No, nunca** |

### 11.1 Traer el código al servidor

```bash
mkdir -p ~/fitness-app && cd ~/fitness-app
git clone https://github.com/Fandikoos/fitness-api.git
```

Del repo solo se usan `compose.prod.yaml` y el `Caddyfile`: el código ya viene compilado dentro
de las imágenes, así que el repo del front no hace falta en el servidor. (En el primer despliegue
se clonó también `fitness-web` porque las imágenes se construían aquí; puede quedarse o borrarse.)
Los repos son públicos, así que no hace falta ninguna clave para clonarlos.

### 11.2 Crear el `.env` con los secretos

El `.env` guarda cuatro secretos que solo existen en el servidor:

| Variable | Para qué sirve |
|---|---|
| `MYSQL_ROOT_PASSWORD` | Contraseña del administrador de MySQL. La app no la usa; existe porque MySQL la exige. |
| `WORKOUT_DB_PASSWORD` | Contraseña del usuario `workout`, el que usa la app. Ese usuario solo tiene permisos sobre la base de datos `workout_db`. |
| `JWT_SECRET` | Firmaba los tokens antes de RS256. La versión actual no lo usa, pero sin él no arrancaría un rollback a una versión anterior. Los tokens se firman ahora con las claves RSA (§ 11.10). |
| `INVITE_CODE` | El código que pide el formulario de registro. Solo quien lo tenga puede crear cuenta: es lo que impide que los bots llenen la BD de cuentas basura (ver `docs/spring-security.md` § 12). Se lo das a tus amigos; si se filtra, lo cambias y recreas el API (`docker compose up -d api`). |

Se crea así:

```bash
cd ~/fitness-app/fitness-api
umask 077   # los ficheros que se creen a partir de ahora solo los podrá leer mi usuario
cat > .env <<EOF
MYSQL_ROOT_PASSWORD=$(openssl rand -base64 32)
WORKOUT_DB_PASSWORD=$(openssl rand -base64 32)
JWT_SECRET=$(openssl rand -base64 48)
INVITE_CODE=$(openssl rand -base64 12)
JWT_KEYS_DIR=/etc/fitness/jwt
SITE_ADDRESS=forja-gym.duckdns.org
CORS_ORIGIN=https://forja-gym.duckdns.org
COMPOSE_FILE=compose.prod.yaml
API_TAG=latest
WEB_TAG=latest
EOF
chmod 600 .env   # por si acaso: lectura y escritura solo para mi usuario
ls -l .env       # debe mostrar -rw-------
```

- `cat > .env <<EOF ... EOF` escribe en el fichero todo lo que hay entre las dos `EOF`.
- `$(openssl rand -base64 32)` genera 32 bytes aleatorios en texto. Cada secreto es distinto y
  nadie lo ha escrito a mano.
- `INVITE_CODE` es más corto (12 bytes → 16 caracteres) porque hay que dárselo a personas. Con el
  límite de 10 intentos por minuto, adivinarlo es imposible en la práctica. Lo ves con
  `grep INVITE_CODE .env`.
- `JWT_KEYS_DIR` es la carpeta de las claves RSA. En un servidor nuevo hay que generarlas **antes** del
  primer `up` (§ 11.10, paso 1).
- `SITE_ADDRESS` le dice a Caddy el dominio. Al ver un dominio real, Caddy activa HTTPS solo.
- `COMPOSE_FILE` es una comodidad: Compose lo lee del `.env` y así basta con escribir
  `docker compose ps` en vez de `docker compose -f compose.prod.yaml ps`.
- `CORS_ORIGIN` no hace falta (front y API comparten dominio), pero no estorba.
- `API_TAG` y `WEB_TAG` no son secretos: dicen **qué versión** de cada imagen se despliega
  (ver § 11.3). `latest` vale para empezar; al actualizar se pone el tag exacto (§ 11.5).

> 🔑 Los tres secretos están guardados también en el **gestor de contraseñas**. Si se perdiera
> el servidor, sin ellos no se podría restaurar una copia de la base de datos.

> 📍 **Todos los comandos `docker compose` se ejecutan en `~/fitness-app/fitness-api`.**
> Ahí están el `compose.prod.yaml` y el `.env`. Desde otra carpeta, Compose no los encuentra.

### 11.3 Descargar las imágenes y arrancar

**De dónde salen las imágenes.** No se construyen en el servidor. Tras cada merge a `main`, la
CI (job `publish` de `.github/workflows/ci-workout.yml` aquí, y de `ci.yml` en `fitness-web`) construye la imagen para ARM y la
sube a **GHCR** (GitHub Container Registry, `ghcr.io`), un almacén de imágenes Docker. El
servidor solo las descarga:

```
merge a main ─▶ CI: tests ─▶ construye la imagen ─▶ ghcr.io ─▶ servidor: docker compose pull
```

Cada imagen se publica con dos **tags** (etiquetas de versión):

| Tag | Qué es |
|---|---|
| `sha-1a2b3c4` | Los 7 primeros caracteres del commit. Dice **exactamente** qué código hay dentro. |
| `latest` | La última de `main`. Cómodo, pero no dice qué versión es. |

El `.env` elige cuál usar con `API_TAG` y `WEB_TAG`, y `compose.prod.yaml` monta el nombre
completo, p. ej. `ghcr.io/fandikoos/fitness-api:${API_TAG}`. Si falta alguno, Compose no arranca
y avisa con "Falta API_TAG en el .env".

```bash
docker compose pull    # descarga las imágenes de los tags del .env (y las de mysql y caddy)
docker compose up -d   # arranca los 4 contenedores; -d = en segundo plano
docker compose ps      # muestra en qué estado está cada uno
```

- **`pull`** descarga las imágenes. Los paquetes de GHCR son **públicos**, así que no hace falta
  iniciar sesión. Es mucho más rápido que construir, y el servidor no gasta CPU compilando.
- **`up -d`** crea la red, los volúmenes y los contenedores. Los arranca **en orden**, porque
  cada uno espera al anterior (`depends_on` en el YAML):

  ```
  mysql (crea la BD y el usuario la 1ª vez)
    └─▶ api (espera a que MySQL esté healthy; Spring + Flyway tardan ~1 min)
          └─▶ caddy (espera a que api y web estén healthy)
  web (arranca enseguida)
  ```

- **`ps`** muestra el estado de cada contenedor. Hay que repetirlo hasta ver los cuatro en `Up`,
  y `mysql`, `api` y `web` como `(healthy)`. **Healthy** significa que Docker ha comprobado que
  el servicio responde de verdad, no solo que el proceso está en marcha.

**Cómo leer la columna `PORTS` de `docker compose ps`:**

```
caddy   0.0.0.0:443->443/tcp   ← con flecha: publicado, se llega desde fuera
api     8080/tcp               ← sin flecha: solo se ve dentro de la red interna
mysql   3306/tcp               ← sin flecha: ídem
```

**Revisar los logs del primer arranque.** Los logs son lo que escribe cada programa mientras
funciona. Hay dos cosas que confirmar:

```bash
docker compose logs api | grep -iE "flyway|migrat|Started|ERROR"
#   Esperado: "Successfully applied N migrations" y "Started WorkoutServiceApplication"
docker compose logs caddy | grep -iE "certificate|obtain|error"
#   Esperado: "certificate obtained successfully" para forja-gym.duckdns.org
```

- **Flyway** es la herramienta que crea las tablas a partir de los ficheros de migración del
  backend. Con la base de datos vacía, las aplica todas.
- **`grep -iE "a|b"`** filtra el log y muestra solo las líneas que contienen alguna de esas
  palabras, sin distinguir mayúsculas.

### 11.4 Comprobar que todo está bien (todo superado)

| Qué se comprueba | Cómo | Qué debe pasar | Por qué importa |
|---|---|---|---|
| HTTPS | Abrir `https://forja-gym.duckdns.org` | Candado, carga el front | Caddy consiguió el certificado |
| API vivo | Abrir `https://forja-gym.duckdns.org/actuator/health` | `{"status":"UP"}` | El API arrancó y llega a MySQL |
| La app de verdad | Desde el móvil **con datos, no wifi**: registro → programa → rutina → sesión | Todo funciona | Prueba desde Internet, como un usuario real |
| Recargar una página interna | Recargar en `/programs` | No da 404 | Nginx devuelve el front para cualquier ruta de Angular |
| Puertos cerrados | En PowerShell del PC: `Test-NetConnection 143.47.44.36 -Port 3306` (y `-Port 8080`) | `TcpTestSucceeded : False` | MySQL y el API no son accesibles desde fuera |
| Reinicio | `sudo reboot`, entrar de nuevo y `docker compose ps` | Los 4 vuelven solos y los datos siguen | `restart: unless-stopped` + el volumen |

### 11.5 Actualizar la app con cambios nuevos

> Desde la § 13 esto lo hace **GitHub solo** en cada merge a `main`. Queda aquí como
> procedimiento manual (si GitHub no puede entrar, o para entender qué hace `deploy.sh`).

Actualizar es **cambiar el tag** en el `.env` y descargar esa versión.

1. **Buscar el tag.** En GitHub → *Actions*, el último run de `main` con `publish` en verde: el
   commit sale con sus 7 caracteres (`1a2b3c4`), y el tag es `sha-1a2b3c4`. También aparece en el
   perfil de GitHub → *Packages* → `fitness-api` / `fitness-web`.
2. **Desplegarlo:**

```bash
cd ~/fitness-app/fitness-api
sed -i 's/^API_TAG=.*/API_TAG=sha-1a2b3c4/' .env   # cambia SOLO la línea API_TAG (WEB_TAG igual)
docker compose pull                                 # descarga la versión nueva
docker compose up -d                                # recrea solo los contenedores que han cambiado
docker image prune -f                               # borra las imágenes viejas que ya no se usan
```

- `sed -i 's/^API_TAG=.*/.../' .env` busca la línea que empieza por `API_TAG=` y la reemplaza
  entera, sin abrir el fichero (y sin enseñar los secretos en pantalla).
- Si cambian `compose.prod.yaml` o el `Caddyfile`, antes hay que hacer `git pull` en
  `~/fitness-app/fitness-api`.

**Volver a la versión anterior (rollback).** Es lo mismo, pero con el tag anterior: como cada
versión tiene su propio tag, la imagen vieja sigue en GHCR. Ojo: si la versión nueva aplicó una
migración que borra columnas o tablas, la anterior puede no arrancar (lo trata la tarjeta de
despliegue automático).

Los datos no se pierden: viven en el volumen `mysql-data`, no dentro del contenedor. Si hay
migraciones nuevas, Flyway aplica **solo las nuevas** al arrancar el API.

### 11.6 Cualquiera puede registrarse (temporal)

Hasta la tarjeta *"Proteger el login y el registro frente a abusos"* (`INVITE_CODE`), cualquier
persona que llegue a la web puede crear una cuenta. Es una fase de pruebas y se acepta.

Si hiciera falta cerrarlo antes, se puede bloquear en Caddy, sin tocar el API. Hay que añadir
esto al `Caddyfile` del servidor, **antes** del `handle /api/*` (Caddy usa la primera regla que
coincide):

```
	handle /api/workout-service/auth/register {
		respond "Registro cerrado" 403
	}
```

Y aplicarlo con `docker compose restart caddy`. El login sigue funcionando, y los intentos de
registro reciben un 403 sin llegar al API.

### 11.7 Borrar los datos y empezar de cero

Para vaciar la base de datos (por ejemplo, si se llena de cuentas basura):

```bash
docker compose down                          # para y borra los contenedores (los volúmenes se quedan)
docker volume rm workout-prod_mysql-data     # borra SOLO el volumen de la BD
docker compose up -d                         # MySQL arranca vacío y Flyway crea las tablas otra vez
```

Existe un atajo, `docker compose down -v`, que borra **todos** los volúmenes, también
`caddy-data` con el certificado. Caddy pediría otro sin problema, pero Let's Encrypt limita
cuántos da por semana, así que mejor el método de arriba.

> El volumen se llama `workout-prod_mysql-data` y no solo `mysql-data` porque Compose le pone
> delante el nombre del proyecto (`name: workout-prod` en el YAML). `docker volume ls` los lista.

### 11.8 Si algo falla

| Síntoma | Dónde mirar |
|---|---|
| Un contenedor no pasa de `(health: starting)` o aparece como `Restarting` | `docker compose logs --tail 100 <servicio>`: el error suele estar al final |
| `api` falla al arrancar | Normalmente es la conexión con MySQL o una variable que falta en el `.env`. Si falta una variable, Compose avisa con "Falta ... en el .env". |
| `bind source path does not exist: .../jwt-private.pem` | Falta la clave o `JWT_KEYS_DIR` apunta a otra carpeta (§ 11.10) |
| La web no carga o el navegador da un error de certificado | `docker compose logs caddy`. Comprobar que el dominio apunta a la IP (`Resolve-DnsName forja-gym.duckdns.org` en el PC). |
| La web carga pero las acciones fallan | `docker compose logs -f api` mientras se repite la acción en la web |
| Todo parece colgado | `docker stats --no-stream`: memoria y CPU de cada contenedor |

### 11.9 Consultar la base de datos de producción

MySQL no publica ningún puerto (en `compose.prod.yaml` no tiene `ports`), así que nadie de
fuera puede conectarse a él, tampoco desde el PC. Para ver los datos hay que pasar siempre por
el SSH: primero se entra al servidor y desde ahí se llega a MySQL.

> **Es producción.** Para mirar, usar solo `SELECT`. El usuario `workout` puede modificar y
> borrar datos, y todavía no hay copias de seguridad.

#### Opción 1: desde la terminal del servidor (rápida, sin instalar nada)

```bash
cd ~/fitness-app/fitness-api
docker compose exec mysql sh -c 'mysql -u workout -p"$MYSQL_PASSWORD" workout_db'
```

- `docker compose exec mysql` ejecuta un comando **dentro** del contenedor de MySQL, que ya está en marcha.
- `mysql -u workout ... workout_db` abre el cliente de MySQL con el usuario de la app, sobre la base de datos `workout_db`.
- `$MYSQL_PASSWORD` es una variable que ya existe dentro del contenedor (Compose se la pasa
  desde el `.env`), así que no hace falta copiar la contraseña. Las comillas simples hacen que
  la variable se lea dentro del contenedor y no en el servidor.

Aparece el prompt `mysql>`. Consultas útiles:

```sql
SHOW TABLES;                        -- qué tablas hay
DESCRIBE users;                     -- columnas de una tabla (nombre según SHOW TABLES)
SELECT * FROM users LIMIT 10;       -- primeras 10 filas
SELECT COUNT(*) FROM users;         -- cuántos registros hay
SELECT version, description, success FROM flyway_schema_history;  -- migraciones aplicadas
```

`exit` para salir. Las contraseñas de los usuarios se ven como hashes (`$2a$10$...`), no en
claro: es lo esperado.

#### Opción 2: con una herramienta gráfica en el PC (DBeaver, IntelliJ…)

Se usa un **túnel SSH**: el PC abre un puerto local, y todo lo que entra por él viaja cifrado
por la conexión SSH hasta el servidor, y de ahí a MySQL.

1. **En el servidor**, averiguar la IP interna del contenedor de MySQL (algo como `172.18.0.2`;
   es de la red interna de Docker y solo se alcanza desde el propio servidor):
   ```bash
   docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' workout-prod-mysql-1
   ```
2. **En el PC**, abrir el túnel y dejar la terminal abierta mientras se usa:
   ```powershell
   ssh -i "$HOME\.ssh\fitness_oracle" -N -L 3307:172.18.0.2:3306 dani@forja-gym.duckdns.org
   ```
   - `-L 3307:172.18.0.2:3306`: "lo que llegue a mi puerto 3307, llévalo a 172.18.0.2:3306 a
     través del servidor". Se usa 3307 para no chocar con el MySQL de desarrollo del PC.
   - `-N`: solo el túnel, sin abrir una consola en el servidor.
3. **En DBeaver o IntelliJ**, conectar a `localhost:3307`, usuario `workout`, base de datos
   `workout_db` y la contraseña `WORKOUT_DB_PASSWORD` del gestor de contraseñas.

Ctrl+C cierra el túnel. La IP del contenedor puede cambiar si se recrea (`down`/`up`, al
actualizar): si deja de conectar, repetir el paso 1.

### 11.10 Claves RSA de los JWT

Los tokens se firman con RS256 (ADR-0005), con dos claves: la **privada** firma y la **pública** solo
valida. Estos pasos se hicieron **antes** de desplegar RS256, con la app todavía en HS256. `JWT_SECRET`
**no se quita** aún: lo necesita el rollback a una versión anterior.

> ⚠️ El orden importa. `compose.prod.yaml` exige `JWT_KEYS_DIR` y los dos ficheros. Si se hace
> `git pull` antes de los pasos 1 y 2, fallan todos los `docker compose` de esa carpeta, también
> los del despliegue automático y los del backup nocturno.

**Paso 1. Generar las claves**, en el servidor y fuera del clon del repo:

```bash
sudo install -d -m 755 /etc/fitness/jwt   # crea la carpeta, con dueño root
sudo openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out /etc/fitness/jwt/jwt-private.pem
sudo openssl pkey -in /etc/fitness/jwt/jwt-private.pem -pubout -out /etc/fitness/jwt/jwt-public.pem

# Dueño = UID del usuario "app" del contenedor (Dockerfile). No hace falta que exista en el servidor.
sudo chown 10001:10001 /etc/fitness/jwt/jwt-private.pem
sudo chmod 400 /etc/fitness/jwt/jwt-private.pem   # solo la lee su dueño, y nadie la modifica
sudo chmod 444 /etc/fitness/jwt/jwt-public.pem    # la pública la puede leer cualquiera

ls -ln /etc/fitness/jwt
#   -r-------- 1 10001 10001 ... jwt-private.pem
#   -r--r--r-- 1     0     0 ... jwt-public.pem
head -n 1 /etc/fitness/jwt/jwt-private.pem        # sin sudo: Permission denied
```

Guardar una copia de la privada en el **gestor de contraseñas** (`sudo cat` y copiar el bloque
entero, con las líneas `BEGIN` y `END`). La pública se puede volver a sacar de la privada.

**Paso 2. Decirle a Compose dónde están:**

```bash
cd ~/fitness-app/fitness-api
echo 'JWT_KEYS_DIR=/etc/fitness/jwt' >> .env
tail -c 200 .env | grep JWT_KEYS_DIR      # debe salir sola en su línea
```

**Paso 3. Hacer el merge** y esperar a que termine el despliegue automático (§ 13). Ese despliegue
trae la imagen con el UID fijo, pero **no** el Compose nuevo: la CI no hace `git pull` en el servidor.

**Paso 4. Aplicar el Compose nuevo:**

```bash
git pull
docker compose config --quiet && docker compose up -d --wait api   # valida y recrea el API
```

**Paso 5. Comprobar:**

```bash
docker compose exec api id
#   uid=10001(app) gid=10001(app) groups=10001(app)
docker compose exec api head -n 1 /run/secrets/jwt-private.pem
#   -----BEGIN PRIVATE KEY-----
docker compose ps                         # api en (healthy); y probar un login en la web
```

- Si `head` da *Permission denied*, el dueño del fichero no coincide con el UID del contenedor:
  comparar `ls -ln /etc/fitness/jwt` con `docker compose exec api id`.
- Al sustituir una clave hay que recrear el contenedor (`docker compose up -d --force-recreate api`):
  el montaje apunta al fichero antiguo, no a su nombre.

### 11.11 Migración de la configuración a la raíz del repo

Los compose, el `Caddyfile`, el `.env` y `ops/` estaban en `fitness-api/workout-service/` y pasaron a
`fitness-api/` (ADR-0007). El `git pull` mueve los ficheros, pero **no** el `.env` (no está en git) ni
las rutas escritas fuera del repo: `authorized_keys`, `sudoers` y el cron.

> ⚠️ Desde el `git pull` hasta el final no funcionan ni los despliegues (tampoco los de `fitness-web`,
> que usan el mismo `deploy.sh`) ni el backup nocturno. No mergear nada en ninguno de los dos repos y
> **no reiniciar el servidor**: Caddy sigue montando el `Caddyfile` de la ruta antigua, que ya no existe.

**Paso 1. Merge y esperar** a que termine en verde su despliegue automático: todavía usa la ruta
antigua, que sigue existiendo porque la CI no hace `git pull` en el servidor.

**Paso 2. Copia de seguridad**, con la ruta antigua. Dejar además **otra sesión SSH abierta** hasta el final:

```bash
cd ~/fitness-app/fitness-api
BACKUP_REMOTE=oci:fitness-backups workout-service/ops/backup.sh
ls -lh ~/backups | tail -n 1      # el fichero de ahora mismo
docker volume ls | grep workout-prod    # anotar: workout-prod_mysql-data
```

**Paso 3. Traer los ficheros y mover el `.env`:**

```bash
git status --short                # vacío: sin cambios locales que choquen
git pull
mv -n workout-service/.env .env   # -n: no sobrescribe si ya hubiera uno
ls -l .env                        # -rw------- (mv conserva los permisos)
git status --short                # vacío: git ignora el .env en la raíz
```

**Paso 4. La ruta en `authorized_keys` y en `sudoers`:**

```bash
sudo sed -i 's#/fitness-api/workout-service/ops/#/fitness-api/ops/#' /home/deploy/.ssh/authorized_keys
sudo grep -o 'command="[^"]*"' /home/deploy/.ssh/authorized_keys   # .../fitness-api/ops/deploy.sh
sudo ls -l /home/deploy/.ssh/authorized_keys                       # -rw------- deploy deploy

sudo visudo -f /etc/sudoers.d/deploy    # quitar "workout-service/" de la ruta y guardar
sudo cat /etc/sudoers.d/deploy          # la misma ruta que en authorized_keys
```

**Paso 5. La ruta en el cron:** `crontab -e`, quitar `workout-service/` de la línea de `backup.sh`, y
comprobar con `crontab -l`.

**Paso 6. Revisar y aplicar.** `docker compose config` a secas enseña los secretos en pantalla; así no:

```bash
docker compose config --quiet && echo OK                  # el .env se lee y no falta nada
docker compose config | grep -E '^name:|source:.*Caddyfile'    # workout-prod y la ruta nueva
docker compose up -d --dry-run    # simula: solo debe recrear caddy (cambia la ruta del Caddyfile)
docker compose up -d --wait       # unos segundos de corte mientras se recrea Caddy
```

Si `config` no dice `name: workout-prod`, **parar**: MySQL arrancaría con un volumen vacío.

**Paso 7. Comprobar:**

```bash
docker compose ps                          # los 4 en marcha
docker volume ls | grep workout-prod       # los mismos volúmenes que en el paso 2
BACKUP_REMOTE=oci:fitness-backups ops/backup.sh    # la ruta nueva
```

- Desde el PC, `ssh -i ~/.ssh/fitness_deploy deploy@forja-gym.duckdns.org "nada sha-1234567"` debe
  responder `ERROR: servicio no válido`. Si pide contraseña de `sudo`, las rutas del paso 4 no coinciden.
- En la web, iniciar sesión y ver los datos de siempre.
- Relanzar *Deploy* a mano en **los dos** repos, con el tag que ya está desplegado (`grep TAG .env`).
- Al día siguiente, `tail ~/backups/backup.log`.

**Si hay que volver atrás:** `mv .env workout-service/.env`, `git switch --detach <commit anterior>`,
deshacer los pasos 4 y 5, y `docker compose up -d --wait` desde `workout-service/`. Los datos no se tocan
en ningún caso.

---

## 12. Backups y monitorización

En cuanto haya amigos registrando entrenamientos, esos datos **no se pueden perder**. Y hay
muchas formas de perderlos: una migración mal escrita, un `docker compose down -v` sin querer, el
disco lleno o que Oracle reclame la instancia. El otro problema: si la app se cae de madrugada,
hay que enterarse **antes** que los usuarios.

Esta sección cubre los mínimos de cualquier servicio en producción:

| Pieza | Qué resuelve |
|---|---|
| `backup.sh` + cron | Una copia de la BD cada noche, guardada 7 días en el servidor |
| Bucket de Object Storage | Una copia **fuera** del servidor, por si se pierde entero |
| `restore.sh` | Volver a un backup (probado de verdad, ver § 12.6) |
| Límite de logs | Que los logs de Docker no llenen el disco |
| UptimeRobot | Un email cuando la app deja de responder |

> **Estado (2026-12-17):** todo en marcha. Backup diario por cron con copia en el bucket,
> monitor de UptimeRobot avisando por email, límite de logs aplicado, y restauración probada en
> el PC con un backup real de producción.

### 12.0 Las ideas antes de los comandos

**`mysqldump`.** Genera un fichero `.sql` con las sentencias para recrear la base de datos:
`CREATE TABLE` de cada tabla y `INSERT` con todas las filas. Restaurar es "ejecutar ese fichero".
Con `--single-transaction`, la copia es una foto coherente de un instante, sin bloquear las
tablas: la app sigue funcionando mientras se hace.

**Regla 3-2-1.** 3 copias de los datos, en 2 soportes distintos, 1 fuera del sitio. La idea
clave: **un backup en el mismo disco no es un backup**. Si se pierde el servidor, se pierden la
BD y sus copias a la vez. Aquí: la BD + las copias en el servidor + las copias en el bucket.

**Un backup que no se ha restaurado no es un backup.** Es muy habitual descubrir el día del
desastre que los ficheros estaban vacíos o incompletos. Por eso `backup.sh` comprueba cada copia
y la restauración se ha probado (§ 12.6).

**Cuántos datos se pueden perder.** El backup es a las 4:00. Si la BD se rompe a las 23:00, se
pierde lo del día (como mucho 24 horas). Para una app de entrenamientos entre amigos es
aceptable; una tienda online necesitaría copias continuas.

**Por qué el servidor no guarda ninguna clave para subir al bucket.** Oracle permite que una
instancia se identifique **como ella misma** (*instance principal*): la propia nube sabe qué
máquina hace la petición. Se le da permiso a "esta instancia" y listo, sin claves en un fichero
que alguien pudiera robar. Además, el permiso solo deja **subir y leer**, no borrar: si alguien
entrara en el servidor, no podría borrar las copias de fuera.

**Monitor externo.** Un servicio que llama a la app cada 5 minutos y avisa por email si deja de
responder. **Tiene que estar fuera del servidor**: si estuviera dentro, se caería con él y no
avisaría nunca.

**Ficheros** (en `fitness-api/`):

| Fichero | Qué es |
|---|---|
| `ops/backup.sh` | Dump → gzip → comprobación → subida al bucket → borra los de más de 7 días |
| `ops/restore.sh` | Para el API, carga un backup en la BD y vuelve a arrancarlo. Pide confirmación. |
| `compose.prod.yaml` | El bloque `x-logging` con el límite de logs |
| `~/backups/` (solo en el servidor) | Las copias locales y `backup.log`. No está en git: son datos. |

### 12.1 El bucket en Oracle (consola web)

1. **Crear el bucket.** Menú → *Storage* → *Buckets* → *Create Bucket*.
   - Nombre: `fitness-backups`. Tier: *Standard*. El resto, por defecto. Es **privado** por
     defecto: no lo cambies.
   - Al abrirlo, apunta el **Namespace** que aparece en los detalles (lo pide rclone).
   - Coste: el cupo gratuito es de 20 GB, y cada backup ocupa unos KB.
2. **Grupo dinámico** (el "quién"). Menú → *Identity & Security* → *Domains* → *Default* →
   *Dynamic groups* → *Create*.
   - Nombre: `fitness-servidor`.
   - Regla: `instance.id = '<OCID de la instancia>'` (el OCID se copia de *Compute* → *Instances*
     → la instancia → *OCID*). Así el grupo contiene **solo** esa máquina.
3. **Política** (el "qué puede hacer"). Menú → *Identity & Security* → *Policies* → *Create
   Policy*, en el compartimento raíz. Nombre `fitness-backups`. Con el editor manual:

   ```
   Allow dynamic-group fitness-servidor to read buckets in tenancy where target.bucket.name = 'fitness-backups'
   Allow dynamic-group fitness-servidor to manage objects in tenancy where all {target.bucket.name = 'fitness-backups', any {request.permission = 'OBJECT_CREATE', request.permission = 'OBJECT_INSPECT', request.permission = 'OBJECT_READ'}}
   ```

   - La primera línea deja ver **ese** bucket (no los demás).
   - La segunda deja crear, listar y leer objetos dentro de él. `manage objects` incluiría borrar,
     pero el `where` lo limita a esos tres permisos. **No hay `OBJECT_DELETE`**: desde el servidor
     no se puede borrar nada del bucket.

### 12.2 rclone en el servidor

**rclone** es una herramienta para copiar ficheros a almacenamientos en la nube (Object Storage,
S3, Google Drive…). La versión de los repositorios de Ubuntu es antigua y no trae Oracle Object
Storage, así que se instala la oficial:

```bash
cd /tmp
curl -fsSLO https://downloads.rclone.org/rclone-current-linux-arm64.deb   # paquete para ARM
sudo apt install ./rclone-current-linux-arm64.deb
rclone version                                                         # 1.6x o superior
```

Configuración: un "remoto" llamado `oci`, sin ninguna clave:

```bash
mkdir -p ~/.config/rclone
cat > ~/.config/rclone/rclone.conf <<'EOF'
[oci]
type = oracleobjectstorage
provider = instance_principal_auth
namespace = <Namespace del bucket>
compartment = <OCID de la tenancy>
region = eu-madrid-1
EOF
```

- `provider = instance_principal_auth`: rclone se identifica como la instancia (§ 12.0).
- El OCID de la tenancy está en el menú de usuario → *Tenancy*.

Comprobar que tiene permiso (puede tardar un par de minutos tras crear la política):

```bash
rclone lsf oci:fitness-backups     # lista el bucket: vacío y sin error = funciona
```

### 12.3 El primer backup, a mano

```bash
BACKUP_REMOTE=oci:fitness-backups ~/fitness-app/fitness-api/ops/backup.sh
```

Salida esperada:

```
2026-12-18 10:00:00 Inicio: /home/dani/backups/workout_db_2026-12-18_1000.sql.gz
2026-12-18 10:00:01 OK: 8.0K
2026-12-18 10:00:02 Subido a oci:fitness-backups
2026-12-18 10:00:02 Fin
```

- `BACKUP_REMOTE=... comando` define la variable **solo** para ese comando.
- Comprobar: `ls -lh ~/backups` y `rclone lsf oci:fitness-backups`. En los dos tiene que aparecer
  el fichero (y en la consola de Oracle, dentro del bucket).
- Para ver qué hay dentro sin descomprimir: `zcat ~/backups/workout_db_*.sql.gz | less`
  (`q` para salir).

### 12.4 Programarlo cada noche con cron

**cron** es el programador de tareas de Linux. Cada usuario tiene su lista (`crontab`):

```bash
timedatectl | grep "Time zone"   # zona horaria del servidor (normalmente UTC)
crontab -e                       # abre la lista; la primera vez pregunta el editor: nano (1)
```

Añadir al final esta línea (una sola línea):

```
0 4 * * * BACKUP_REMOTE=oci:fitness-backups $HOME/fitness-app/fitness-api/ops/backup.sh >> $HOME/backups/backup.log 2>&1
```

- `0 4 * * *` = minuto 0, hora 4, cualquier día del mes, cualquier mes, cualquier día de la
  semana. Es decir, todos los días a las 4:00 **en la hora del servidor**: con UTC, son las 5:00
  en España en invierno y las 6:00 en verano.
- `>> $HOME/backups/backup.log 2>&1` guarda la salida (y los errores, `2>&1`) en un log, al
  final del fichero. Cron no tiene pantalla: sin esto, un fallo pasaría sin que nadie lo viera.

Comprobar: `crontab -l` muestra la línea. Al día siguiente: `tail ~/backups/backup.log` y
`ls -lh ~/backups`.

### 12.5 Límite de logs de Docker

Por defecto, Docker guarda los logs de cada contenedor **sin límite**. Con meses de logs de
Spring pueden llenar el disco, y con el disco lleno se cae todo (MySQL incluido). En
`compose.prod.yaml`, el bloque `x-logging` limita cada contenedor a 3 ficheros de 10 MB: al
llenarse uno, Docker empieza otro y borra el más viejo.

```yaml
x-logging: &logs-limitados   # & = "ancla": le pone nombre a este bloque
  driver: json-file
  options:
    max-size: "10m"
    max-file: "3"
# ...y en cada servicio:
    logging: *logs-limitados   # * = "pega aquí el bloque con ese nombre"
```

El límite solo se aplica a contenedores **nuevos**. Tras hacer `git pull`, `docker compose up -d`
recrea los cuatro (su configuración ha cambiado). Para comprobarlo:

```bash
docker inspect workout-prod-api-1 --format '{{.HostConfig.LogConfig}}'
# Esperado: {json-file map[max-file:3 max-size:10m]}
```

### 12.6 Restaurar un backup

> ⚠️ Restaurar **sustituye** las tablas por las del backup. Lo que haya ahora se pierde.

**En el servidor** (si algo ha ido mal en producción):

```bash
ls -lh ~/backups                    # elegir el backup (o bajarlo del bucket, ver abajo)
~/fitness-app/fitness-api/ops/restore.sh ~/backups/workout_db_<fecha>.sql.gz
# Pide escribir "si". Para el API, carga el backup y vuelve a arrancarlo.
docker compose ps                   # esperar a que api esté healthy
```

Si el servidor se ha perdido entero, los backups están en el bucket: consola de Oracle →
*Buckets* → `fitness-backups` → el fichero → *Download*. O, desde un servidor nuevo con rclone:
`rclone copy oci:fitness-backups/workout_db_<fecha>.sql.gz ~/backups/`.

**La prueba en el PC** (comprobar que un backup de verdad sirve, sin tocar producción):

1. Bajar un backup al PC (PowerShell):
   ```powershell
   scp -i "$HOME\.ssh\fitness_oracle" dani@forja-gym.duckdns.org:backups/workout_db_<fecha>.sql.gz $HOME\Downloads\
   ```
2. Levantar el stack de producción en local (en `fitness-api`, Git Bash; el
   `.env` del PC necesita `API_TAG=local` y `WEB_TAG=local`):
   ```bash
   docker compose -f compose.prod.yaml -f compose.build.yaml up -d --build --wait
   ```
3. Restaurar:
   ```bash
   COMPOSE_FILE="compose.prod.yaml;compose.build.yaml" ops/restore.sh ~/Downloads/workout_db_<fecha>.sql.gz
   ```
   `COMPOSE_FILE` hace lo mismo que los dos `-f`, pero para los `docker compose` de dentro del script.
4. Abrir `http://localhost` e iniciar sesión con una cuenta de producción: tienen que aparecer
   sus programas y sesiones.
5. Al acabar, **borrar los datos de producción del PC**: el fichero de `Downloads` y la BD local
   (`docker compose -f compose.prod.yaml -f compose.build.yaml down -v`). Son datos de otras
   personas y no deben quedarse por ahí.

**Qué se ha comprobado** (con un MySQL 8.4 de prueba): el ciclo backup → borrar datos →
restaurar devuelve las filas (con tildes) y el historial de Flyway; con MySQL parado,
`backup.sh` termina con error y no deja ningún fichero a medias; la retención borra los de más de
7 días; `restore.sh` rechaza un fichero roto y cancela si no se escribe "si".

### 12.7 Monitor de disponibilidad (UptimeRobot)

1. Crear una cuenta gratuita en `uptimerobot.com`.
2. *New monitor*:
   - Tipo: **Keyword**. Busca un texto en la respuesta, así que avisa también si responde algo
     raro (una página de error de Caddy, por ejemplo), no solo si no responde.
   - URL: `https://forja-gym.duckdns.org/actuator/health`
   - Keyword: `UP`, con la opción de alertar cuando **no** aparece.
   - Intervalo: 5 minutos. Contacto de alerta: tu email.
3. Probarlo de verdad, en el servidor:
   ```bash
   docker compose stop api    # la web sigue, pero el health devuelve un error 502
   # ...esperar el email de "down" (5-10 minutos)...
   docker compose start api   # ...y después el de "up"
   ```

Cuando salte un aviso, lo primero es mirar qué pasa:
`docker compose ps` y `docker compose logs --tail 200 api`.

---

## 13. Despliegue automático (CI/CD)

Hasta ahora, actualizar producción era entrar por SSH, cambiar el tag, `pull` y `up -d` (§ 11.5).
Es fácil olvidarse, equivocarse de tag o desplegar algo sin comprobar que arranca. Desde esta
sección, **al hacer merge en `main` GitHub despliega solo**:

```
PR → CI (tests) → merge → publish (imagen en GHCR) → deploy (servidor) → prueba de humo
```

Sin tocar el servidor. Eso es CI/CD completo.

### 13.0 Las ideas antes de los comandos

**Continuous Delivery y Continuous Deployment.** *Delivery*: cada merge deja una versión lista
para desplegar (lo que daba GHCR). *Deployment*: además se despliega sola (esta sección).

**Cómo entra GitHub en el servidor.** Por SSH, como tú, pero con **su propio usuario (`deploy`) y
su propia clave**. Nunca con la tuya: si se filtrara, tendrían tu acceso completo. Y con una
clave aparte, se puede revocar sin tocar la tuya.

**Por qué `deploy` casi no puede hacer nada.** Lo habitual es meterlo en el grupo `docker`, pero
eso **equivale a ser root** (con Docker se puede montar todo el disco en un contenedor). Aquí se
hace más estricto, con dos candados:

1. En su `authorized_keys`, la clave lleva `command="..."`: entre con ella quien entre, SSH
   ejecuta **siempre ese comando** y nada más (no hay terminal). Lo que GitHub "manda"
   (`api sha-1a2b3c4`) le llega al comando como texto, en `SSH_ORIGINAL_COMMAND`.
2. Ese comando es `sudo -u dani .../ops/deploy.sh`, y `sudoers` solo le permite **ese** script,
   como `dani`. El script valida los argumentos: solo `api`, `web`, `progress` o `gateway`, y un tag `sha-` + 7
   caracteres hexadecimales.

Resultado: si alguien robara la clave, lo único que podría hacer es desplegar una versión que
**ya está publicada** en tu GHCR.

**`known_hosts`: comprobar que el servidor es el tuyo.** La primera vez que haces SSH a un
servidor, pregunta "¿confías en esta huella?". En un workflow no hay nadie para contestar, y la
tentación es desactivar la pregunta (`StrictHostKeyChecking=no`). Eso permitiría que alguien se
hiciera pasar por el servidor. Aquí la huella **real** va en un secreto (`SSH_KNOWN_HOSTS`), y se
comprobó que coincide con la que ya conocía tu PC.

**GitHub Environments.** Un *environment* (`production`) es un grupo de secretos que **solo**
puede leer un job que lo declare (`environment: production`). Además, GitHub guarda el historial
de despliegues (qué versión, cuándo) en la portada del repo → *Deployments*. Opcionalmente puede
exigir tu aprobación antes de cada despliegue (*Required reviewers*).

**Prueba de humo (*smoke test*).** Una comprobación mínima tras desplegar, desde fuera y a
través de Caddy, como un usuario: ¿el API responde `UP`?, ¿el front sirve la app? Si no, el job
sale en rojo y GitHub te manda un email.

**Vuelta atrás automática.** `deploy.sh` espera a que el contenedor nuevo esté *healthy*. Si no
lo consigue en 3 minutos, vuelve **solo** al tag anterior y termina con error: producción no se
queda rota.

**Rollback a mano.** Como cada versión tiene su tag, volver atrás es desplegar el tag anterior:
*Actions* → *Deploy* → *Run workflow* → elegir el servicio y escribir el tag (en `fitness-web`, solo el
tag). El tag tiene que ser de **ese** servicio: cada uno publica solo los commits que lo tocan.

**El problema de Flyway y el rollback.** Las migraciones se aplican al arrancar el API. Si la
versión nueva **borra** una columna y se vuelve a la anterior, la anterior espera esa columna y no
arranca (`ddl-auto=validate`). Por eso las migraciones se escriben **compatibles hacia atrás**
(*expand and contract*): primero se añade lo nuevo; lo viejo se borra en un despliegue posterior,
cuando ya nadie lo usa.

**Las piezas:**

| Dónde | Pieza | Qué hace |
|---|---|---|
| Servidor | Usuario `deploy` + `authorized_keys` con `command=` | Entrada de GitHub, limitada a un comando |
| Servidor | `/etc/sudoers.d/deploy` | Le deja ejecutar solo `deploy.sh`, como `dani` |
| Servidor | `ops/deploy.sh` (raíz del repo) | Valida, cambia el tag, `pull`, `up --wait`, vuelta atrás si falla |
| GitHub (cada repo) | Environment `production` | Secretos `SSH_KEY` y `SSH_KNOWN_HOSTS` |
| GitHub (cada repo) | `.github/workflows/deploy.yml` | SSH al servidor + prueba de humo. También a mano (rollback). |
| GitHub (cada repo) | Job `deploy` en el CI (`ci-workout.yml`; en `fitness-web`, `ci.yml`) | Llama a `deploy.yml` tras `publish`, con el tag recién publicado (y aquí, con el servicio) |
| PC | `~/.ssh/fitness_deploy` (+ `.pub`) | La clave de `deploy`. La privada solo está aquí y en los secretos de GitHub. |

### 13.1 La clave y los secretos de GitHub

En el PC (Git Bash). La clave no lleva contraseña porque la usa una máquina:

```bash
ssh-keygen -t ed25519 -N "" -C "github-actions-deploy" -f ~/.ssh/fitness_deploy
ssh-keyscan -t ed25519 forja-gym.duckdns.org > ~/.ssh/fitness_known_hosts_ci   # huella del servidor
ssh-keygen -lf ~/.ssh/fitness_known_hosts_ci         # huella recibida...
ssh-keygen -F forja-gym.duckdns.org -l               # ...tiene que ser IGUAL a la que ya conocías
```

Environment y secretos en **los dos repos** (también se puede hacer en *Settings* →
*Environments* → *New environment* → `production` → *Add environment secret*):

```bash
for r in fitness-api fitness-web; do
  gh api -X PUT "repos/Fandikoos/$r/environments/production"
  gh secret set SSH_KEY         --env production -R "Fandikoos/$r" < ~/.ssh/fitness_deploy
  gh secret set SSH_KNOWN_HOSTS --env production -R "Fandikoos/$r" < ~/.ssh/fitness_known_hosts_ci
done
```

`< fichero` le pasa el contenido a `gh` sin que se vea en pantalla. Una vez guardado, un secreto
no se puede volver a leer desde GitHub, solo sustituir.

### 13.2 El usuario `deploy` en el servidor

> Como en § 6: mantener una sesión SSH abierta mientras se toca SSH y probar desde otra ventana.

```bash
# Usuario sin contraseña (no puede entrar con contraseña ni usar sudo por su cuenta)
sudo adduser --disabled-password --gecos "" deploy

# Su authorized_keys: la clave .pub, precedida de las restricciones (TODO EN UNA LÍNEA)
sudo install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
echo 'command="sudo -n -u dani /home/dani/fitness-app/fitness-api/ops/deploy.sh $SSH_ORIGINAL_COMMAND",restrict <contenido de fitness_deploy.pub>' \
  | sudo tee /home/deploy/.ssh/authorized_keys > /dev/null
sudo chown deploy:deploy /home/deploy/.ssh/authorized_keys
sudo chmod 600 /home/deploy/.ssh/authorized_keys
```

- `command="..."`: lo único que se ejecuta al entrar con esa clave (§ 13.0).
- `restrict`: sin terminal, sin reenvío de puertos, sin nada extra.
- `sudo -n`: si `sudo` fuera a pedir contraseña, falla en vez de quedarse esperando.

**Permiso de `sudo`**, solo para ese script y como `dani`. Se edita siempre con `visudo`, que
comprueba la sintaxis antes de guardar (un `sudoers` roto puede dejarte sin `sudo`):

```bash
sudo visudo -f /etc/sudoers.d/deploy
```

Contenido (una línea):

```
deploy ALL=(dani) NOPASSWD: /home/dani/fitness-app/fitness-api/ops/deploy.sh
```

Se lee: "el usuario `deploy`, en cualquier máquina (`ALL`), puede ejecutar como `dani`, sin
contraseña, **solo** este fichero".

**Dejar entrar a `deploy` por SSH** (en § 6 solo podía `dani`):

```bash
sudo sed -i 's/^AllowUsers dani$/AllowUsers dani deploy/' /etc/ssh/sshd_config.d/10-hardening.conf
sudo sshd -t && sudo systemctl restart ssh
sudo sshd -T | grep -i allowusers     # → allowusers dani deploy
```

**Comprobar desde el PC** (en otra ventana):

```bash
ssh -i ~/.ssh/fitness_deploy deploy@forja-gym.duckdns.org "nada sha-1234567"
# → ERROR: servicio no válido: 'nada' (api, web, progress o gateway)      ← entra, y solo puede usar deploy.sh
ssh -i ~/.ssh/fitness_deploy deploy@forja-gym.duckdns.org
# → el mismo tipo de error, sin terminal: no hay forma de tener una consola con esta clave
```

### 13.3 Probarlo

- **Despliegue normal**: cambiar algo visible del front, PR, merge. En *Actions*:
  `build-and-test` → `publish` → `deploy / deploy`, con la prueba de humo en verde. Unos minutos
  después el cambio está en producción sin haber entrado al servidor.
- **Historial**: portada del repo → *Deployments* (o *Settings* → *Environments*).
- **Rollback**: *Actions* → *Deploy* → *Run workflow* → servicio y tag anterior. El cambio desaparece.
  Después, otra vez el tag nuevo.
- **Lo que ve el servidor**: en `~/fitness-app/fitness-api/.env` cambian
  `API_TAG` / `WEB_TAG` solos (`grep TAG .env`).

### 13.4 Si algo falla

| Síntoma en *Actions* | Causa probable |
|---|---|
| `Host key verification failed` | `SSH_KNOWN_HOSTS` no coincide con el servidor (¿se recreó?). Repetir el `ssh-keyscan` y comprobar la huella. |
| `Permission denied (publickey)` | La clave de `SSH_KEY` no está en `/home/deploy/.ssh/authorized_keys`, o falta `deploy` en `AllowUsers`. |
| `sudo: a password is required` | Falta `/etc/sudoers.d/deploy`, o la ruta del script no coincide exactamente. |
| `ERROR: ... no arranca. Volviendo a ...` | La versión nueva no llega a healthy. Producción sigue en la anterior. Mirar `docker compose logs --tail 200 api` en el servidor. |
| `An error occurred trying to start process '/usr/bin/bash' with working directory '.../workout-service'. No such file or directory` | Un paso `run:` **antes** del checkout. En `ci-workout.yml` todos los `run:` se ejecutan en `workout-service/` (`defaults.run.working-directory`), y esa carpeta no existe hasta descargar el código. Pasó al estrenar el despliegue automático (PR #40): el paso que calcula el tag iba antes del checkout. Regla: en ese workflow, ningún `run:` antes de `actions/checkout`. |
| `ERROR: falta PROGRESS_TAG (o está vacía)...` | El servicio no está dado de alta en el `.env` del servidor (§ 13.5). |
| Falla la prueba de humo pero el deploy fue bien | Mirar Caddy (`docker compose logs caddy`) y abrir la URL a mano. |

**¿Y si el servidor está apagado al hacer merge?** El job `deploy` falla (no conecta) y llega el
email de GitHub. Cuando vuelva a estar encendido, *Re-run failed jobs* en ese run de *Actions*.

### 13.5 Varios servicios en el repo

Cada servicio tiene su workflow de CI y se publica y despliega por separado (ADR-0007):

| Evento | Qué se ejecuta |
|---|---|
| Pull request | Los tests de todos los servicios, toque lo que toque |
| Push a `main` | Solo el servicio cuya carpeta (o workflow) ha cambiado: tests → publish → deploy |

- **¿Por qué el PR no filtra por rutas?** `test-workout` es un check obligatorio de `main`. Si el
  workflow no arranca por el filtro, GitHub deja el check pendiente para siempre y bloquea el merge.
- **¿Por qué `concurrency` por servicio?** GitHub guarda una sola ejecución en espera por grupo: si
  llega otra, cancela la que esperaba. Con un grupo común, un servicio cancelaría el despliegue de otro.
- **Lo que no se despliega solo:** los cambios en la raíz (Compose, `Caddyfile`, `ops/`). Tras el merge,
  `git pull` en `~/fitness-app/fitness-api` y aplicarlos a mano. `deploy.sh` también es de este grupo:
  el servidor sigue usando el antiguo hasta ese `git pull`.

**Añadir un servicio** (ejemplo: `progress`):

1. Copiar `ci-workout.yml` a `ci-progress.yml` y cambiar carpeta, job (`test-progress`), imagen,
   `concurrency`, `scope` y `service: progress`. Añadir la carpeta a `dependabot.yml`.
2. Añadir el servicio a `compose.prod.yaml` y su `PROGRESS_TAG` a `.env.example`.
3. En el servidor, `git pull` y añadir `PROGRESS_TAG=<tag publicado>` al `.env`. Sin esa línea,
   `deploy.sh` da error y no toca nada: el primer `deploy` saldrá en rojo si aún no se ha hecho. Después,
   *Re-run failed jobs*.
4. Cuando `test-progress` salga en verde en un PR, añadirlo a los checks obligatorios de `main`
   (*Settings* → *Rules* → *Rulesets* → `proteger-main`).

---

## 14. Problemas conocidos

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

## 15. Chuleta de operación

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

```bash
# La app (en ~/fitness-app/fitness-api)
docker compose ps                          # estado de los 4 servicios
docker compose logs -f --tail 100 api      # logs en directo (Ctrl+C para salir)
docker compose restart caddy               # tras tocar el Caddyfile
docker stats --no-stream                   # memoria y CPU por contenedor
# Despliegues: los hace GitHub en cada merge (§ 13). Rollback: Actions → Deploy → Run workflow
grep TAG .env                              # versión desplegada de cada imagen
# Backups (§ 12)
tail ~/backups/backup.log                  # resultado de los últimos backups
ls -lh ~/backups                           # copias locales (7 días)
rclone lsf oci:fitness-backups             # copias en el bucket
# Consola de la BD, solo para mirar (§ 11.9)
docker compose exec mysql sh -c 'mysql -u workout -p"$MYSQL_PASSWORD" workout_db'
```

Costes: revisar de vez en cuando **Billing → Cost Analysis** en la consola (debe estar en 0 €).
