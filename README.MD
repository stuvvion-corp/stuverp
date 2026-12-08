> **STUVVION ERP — base derivada de `einvoicing`.** Se retiraron el núcleo fiscal SRI y el auth propio; lo que sigue describiendo login, JWT o SRI abajo está **obsoleto**. Ver `docs/ERP-SEPARACION.md` (estado, hallazgos y pendientes). Escrito, no compilado.

# Cambios aplicados — resumen

## 🔴 Causa raíz de tu error de build (`Broken pipe` descargando Gradle)

Tu `Dockerfile` usaba `eclipse-temurin:24-jdk`, que **no trae Gradle instalado**.
El `gradlew` intenta descargar `gradle-9.3.0-bin.zip` (~100MB) por HTTPS en
cada build limpio. En tus logs, extraer una sola capa base tardó entre 100 y
300+ segundos — eso es la señal de que el motor de Docker (la VM de Docker
Desktop) está muy justo de CPU/RAM/disco, y la conexión SSL se corta a mitad
de la descarga (`SocketException: Broken pipe`).

**Qué hice:**
1. Añadí `--mount=type=cache` (BuildKit) sobre `~/.gradle/wrapper` y
   `~/.gradle/caches`, así el distributable de Gradle y las dependencias
   **se descargan una sola vez** y persisten entre builds, aunque borres el
   contenedor final.
2. Añadí un reintento (3 intentos) específicamente en el paso `gradlew --version`,
   que es donde ocurre la descarga del wrapper.
3. **Acción tuya recomendada**: en Docker Desktop → *Settings → Resources*,
   sube la RAM asignada (mínimo 6-8GB) y CPUs (mínimo 4), y activa VirtioFS.
   Si estás detrás de VPN/proxy corporativo que hace *SSL inspection*, eso
   también corta descargas HTTPS grandes — prueba desconectando la VPN.
4. Asegúrate de tener BuildKit activo (`DOCKER_BUILDKIT=1`, ya es default en
   Docker Desktop reciente) para que los `--mount=type=cache` funcionen.

## 🐛 Bug crítico en `docker-compose.yml`

El servicio `redis` tenía un `healthcheck:` **duplicado** (una vez vacío,
sin la carga de la ACL/comando) fusionado con el bloque `command:`, dejando
un YAML inválido. Lo separé correctamente y, más importante, **saqué la
definición de usuarios ACL del `command:` inline** (esa concatenación de
`--user ... on >password ...` dentro de una sola línea de shell dentro de
YAML es extremadamente frágil y propensa a este tipo de errores).

Ahora los ACLs viven en `docker/redis/users.acl.template`, y un
`entrypoint.sh` los genera en el arranque sustituyendo `${REDIS_PASSWORD}`
de forma segura con `sed`.

## 🔒 Seguridad

- **`pg_hba.conf`**: eliminé `trust` hacia `0.0.0.0/0`. Con el puerto de
  Postgres publicado al host, eso permitía conectar sin contraseña a
  cualquiera que alcanzara ese puerto. Ahora usa `scram-sha-256` y restringe
  por red.
- **Puertos de Postgres/Redis**: ahora se bindéan a `127.0.0.1` en vez de
  `0.0.0.0`, para que no queden expuestos en la red local/VPN del host.
  En un servidor de producción real, lo ideal es no publicarlos en absoluto
  y dejar que solo `api`/`worker`/`scheduler` los alcancen por la red
  `backend` interna.
- `security_opt: no-new-privileges:true` en los servicios expuestos.
- Contenedor de la API corre como usuario no-root (`spring`), ya lo tenías
  bien.

## ⚙️ Confiabilidad

- **`init: true`** en `api`, `worker`, `scheduler` (y `tini` como
  `ENTRYPOINT` en la imagen) para que `SIGTERM` se propague bien al proceso
  Java y el apagado sea limpio (importante para no perder mensajes de Redis
  Streams a mitad de proceso).
- **`HEALTHCHECK`** real en el Dockerfile (`/actuator/health`) y en
  `docker-compose.yml`, con `depends_on: condition: service_healthy` en
  cadena: `nginx` espera a `api`, `api`/`worker`/`postgres-replica` esperan
  a `postgres-primary` y `redis` sanos.
- **Límites de memoria/CPU** (`deploy.resources.limits`) en todos los
  servicios, no solo en `api`/`worker`/`scheduler`.
- **Logging acotado** (`json-file`, `max-size: 10m`, `max-file: 3`) en todos
  los servicios para que los logs no llenen el disco del servidor con el
  tiempo — esto es fácil de olvidar y termina tumbando servidores en
  producción.

## 🚀 Rendimiento / Nginx

- `worker_processes auto`, `worker_rlimit_nofile`, `epoll`, `gzip`,
  `keepalive` hacia el upstream de la API (evita reabrir conexión TCP por
  cada request), `limit_req`/`limit_conn` básicos contra abuso, timeouts
  explícitos, headers de seguridad, y un bloque HTTPS ya preparado
  (comentado) para cuando actives certificados.

## 📦 JVM (Dockerfile runtime)

- Añadí `InitialRAMPercentage` (arranque más estable, sin resize constante
  del heap) y `ExitOnOutOfMemoryError` (el proceso muere limpio ante un OOM
  real en vez de quedar zombie; el orquestador lo reinicia).
- Heap dumps van a `/tmp/heapdumps` con permisos correctos para el usuario
  `spring`.

## Antes de desplegar

1. Ajusta el rango CIDR en `pg_hba.conf` si tu red Docker no cae en
   `172.16.0.0/12` (verifica con `docker network inspect`).
2. Confirma que `spring-boot-starter-actuator` esté en tus dependencias y
   que `/actuator/health` esté expuesto (lo usan el `HEALTHCHECK` de Docker
   y el `nginx.conf`).
3. Cuando tengas dominio + certificado, descomenta el bloque `server { listen
   443 ssl http2; ... }` de `nginx.conf` y monta tus certificados.
4. En producción real, considera quitar por completo la publicación de
   puertos de `postgres-primary`, `postgres-replica` y `redis` (deja solo
   `expose` interno) si no necesitas acceder a ellos desde el host.