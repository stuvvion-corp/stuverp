# ERP — informe de separación (base derivada de `einvoicing`)

Fecha: 2026-11-30. Alcance: Fase de separación aprobada (opción B). **Estado: escrito, NO compilado, NO probado.** No había Maven Central ni `kotlinc` en la sesión; la única verificación fue un escaneo estático de imports (0 colgantes reales tras los cambios).

## 1. Qué se retiró del ERP (63 archivos; 783 → 720 `.kt`)
| Bloque | Retirado | Destino |
|---|---|---|
| Núcleo fiscal SRI | `infrastructure/sri/**` (cliente SOAP, `XadesSigner`, parsers, DTO), `SRIService`, `SRISignatureService`, `SRIInboundService`, `GhostCompanyChecker`, `SRIController`, modelos/puertos/entidades/repos/adaptadores de `SRIDocument` y `SRISignature`, dependencias DSS | `stuvvion-einvoicing` (la parte que se reimplementó); recepción de comprobantes y verificación de RUC **no existen aún** allí |
| Auth propio | `JwtService`, `JwtReactive*`, `OAuth2*`, `RefreshCookieFactory`, `OpaqueTokenUtil`, `SecurityConfig` anterior, `AuthController`, `AuthService`, `OtpService`, `RefreshTokenService`, `TokenService`, casos de uso/puertos de sign-in/sign-up/refresh/reset, entidades `PasswordReset`/`RefreshToken`/`UserIdentity`, `TenantWebFilter`; deps `oauth2-client` y `session-*` | Management (ADR-006) |

Conservado y reubicado: `SequentialService` → `core/service/invoice` (numeración comercial interna, **no** fiscal); `UserRepositoryPort` → `core/port/output/user`.

## 2. Qué se añadió
- `ManagementSecurityConfig`: resource server RS256/JWKS; valida `iss`, `aud`; authorities `SCOPE_*` y `ROLE_*`; CORS por lista explícita (sin `*` + credenciales); `/api/v1/admin/**` y `/actuator/**` (salvo health/info) denegados.
- `TenantResolverFilter`: tenant solo desde `org_id` del token; sin él 403 (corrige además el patrón `switchIfEmpty` que reejecutaba la cadena).
- `FiscalInvoicingPort` + `UnconfiguredFiscalInvoicingAdapter` y `SyncWorker` reescrito: ya no simula envíos; falla explícito y reintentable.
- `application.properties`: sin `app.jwt.*`/sesión/cookie/OAuth/super-admin; URLs de infraestructura y clave de cifrado por variable de entorno; bloque `app.management.*`.

## 3. Hallazgos (ERP-F)
| ID | Sev. | Hallazgo | Estado |
|---|---|---|---|
| ERP-F-01 | Alta | `TenantWebFilter` aceptaba `X-Tenant-ID` del cliente ⇒ suplantación de tenant | **Corregido** (filtro eliminado) |
| ERP-F-02 | Alta | `SequentialService`: `count(*)+1` global ⇒ carrera y sin aislar por tenant (duplicados) | Abierto (ya no es fiscal; rediseñar con secuencia atómica por tenant) |
| ERP-F-03 | Alta | `queued_documents` sin `tenant_id`; `SyncWorker` corre sin contexto de tenant ⇒ imposible enrutar BD por tenant | Abierto (prerrequisito de integrar Facturación) |
| ERP-F-04 | Alta | Clave de cifrado con valor por defecto literal en `application.properties` | **Corregido** (sin default; `APP_ENCRYPTION_KEY` obligatoria). Rotar la clave si se usó |
| ERP-F-05 | Media | CORS `allowedOriginPatterns="*"` con `allowCredentials=true` | **Corregido** |
| ERP-F-06 | Media | URLs de BD/Redis literales en el properties | **Corregido** (a variables). Rotar si contenían credenciales |
| ERP-F-07 | Alta | `tenants.database_password` en `schema.sql`: contraseñas de BD de tenant guardadas en tabla | Abierto |
| ERP-F-08 | Alta | Planes/cuotas/cobro SaaS propios contradecían "planes y pagos solo en Management" | **Corregido en código (sin compilar):** eliminados `PlanLimits`, `TenantQuotaService`, `EnterprisePlan/PlanTier`, `SubscriptionBillingJob`, `TenantAdminService`, `AdminTenantController`, `ChangePlanRequest`, columna `plan_tier`, correos de plan. Sustituido por `EntitlementsPort` + `ManagementEntitlementsClient` (grant `erp.enabled`, app_key `stuverp`, fail-closed). `PaymentService` de cobros a clientes finales se conserva |
| ERP-F-09 | Alta | Usuarios con `password_hash NOT NULL` | **Parcial:** columna ahora NULL, DTO sin hash, `User.passwordHash` con `@JsonIgnore`, el mapper no persiste hash. **Pendiente:** retirar `UserController`/CRUD y validar JWT de Management (decisión ERP→Facturación) |
| ERP-F-10 | Media | Roles/permisos propios (`RoleController`, `PermissionController`) vs. `role`/scopes de Management | Abierto (decidir qué RBAC fino es del ERP) |
| ERP-F-11 | Media | Pines de build: Kotlin 2.4.10, Boot 4.1.0, repos SNAPSHOT/milestone, `resend-java:+`, Spring AI M4/SNAPSHOT mezclados | Abierto (alinear con Management y fijar versiones) |
| ERP-F-12 | Baja | ATS (`AtsGeneratorService`) se queda en el ERP como reporte contable; confirmar si pertenece a otra app | Decisión |
| ERP-F-13 | Baja | `schema.sql` vía `spring.sql.init` (sin Flyway) | Abierto |
| ERP-F-14 | Baja | `README`, `documentation.md`, `api-curl.md`, `prompt.md` describen auth y SRI ya retirados | Abierto |

## 4. Integración ERP → Facturación (decisión pendiente)
Contrato propuesto: `POST /api/v1/invoices` de Facturación con `Idempotency-Key` = id del documento del ERP; el ERP guarda `fiscalDocumentId` y consulta/recibe el estado. **Cómo autentica el ERP en jobs de fondo** sigue abierto: (a) token de servicio sin `org_id` (requiere que Facturación acepte un claim/cabecera de organización firmada por Management), o (b) reenviar el token del usuario en la petición originadora (válido solo en línea, no en cola). Recomendación MVP: (b) emitiendo en línea y reservando la cola para reintentos de estado, hasta que Management defina delegación de servicio con `org_id`.

## 5. Separación de datos
Sin tablas ni entidades compartidas con Facturación. El ERP guarda solo el `fiscalDocumentId` y copias de lectura (estado, número de autorización) recibidas por API/evento. **No** debe leer la BD de Facturación.

## 6. Qué debe ejecutar el propietario
1. `./gradlew compileKotlin` → compartir errores literales (esperables por Boot 4/Jackson 3 y por los paquetes movidos).
2. Rotar secretos de los repos originales (JWT, DB, Redis, claves de API presentes en el properties/compose original).
3. Resolver F-03, F-07, F-08, F-09 antes de cualquier uso productivo.
4. Renombrar el paquete raíz `org.stuvvion.stuverp` → `org.stuvvion.erp` (mecánico) para no chocar en nombre con el repo de Facturación.


## Hallazgos nuevos (2026-11-30)
| ID | Sev. | Hallazgo | Estado |
|---|---|---|---|
| ERP-F-02 | Alta | Secuencial comercial con `count(*)+1` (carrera y duplicados) | **Corregido en código:** tabla `invoice_sequence` + `INSERT … ON CONFLICT … RETURNING` en `SequentialService`. Sin compilar ni probar concurrencia |
| ERP-F-15 | **Crítica** | `.env.dev/.env.staging/.env.prod` con secretos reales en el repo | Archivos retirados, `.gitignore` endurecido; **rotación pendiente del propietario** (ver Facturación docs/18) |
| ERP-F-16 | Media | Faltaba DDL de tablas de cola y `schema.sql` inconsistente con el código | Abierto |

Verificación estática: `check_imports.py` → 0 imports colgantes (el original tenía 1). El ERP **no se compiló**.

## Hallazgos nuevos (2026-12-12, auditoría Fase 1 RR. HH.)
| ID | Sev. | Hallazgo | Estado |
|---|---|---|---|
| ERP-F-17 | **Crítica** | Enrutamiento BD-por-tenant roto: enruta a una BD llamada `<org_id>` que nunca se crea (el provisionamiento crea `tenant_<hex>` con otro id y exige `tenant-schema.sql`, inexistente) ⇒ toda consulta autenticada fallaría | **Mitigado:** `app.db.tenant-routing=shared` (defecto, aislamiento por `tenant_id`); `database` sigue disponible pero no operativo |
| ERP-F-18 | Alta | El ERP no compilaba (32 errores: adaptador de correo duplicado, `PlanTier` retirado, nulabilidad JWT) | **Corregido** y verificado (`compileKotlin`) |
| ERP-F-19 | Alta | `schema.sql` con error de sintaxis (coma final en `roles`) y `CREATE TABLE` no idempotentes ⇒ fallo en el 2.º arranque | **Corregido**; aplicado 2 veces contra PostgreSQL 16 en test |
| ERP-F-20 | Alta | `EmployeeEntity` no coincide con `employees` (`ruc_or_cedula`/`tax_id`, `hire_date`/`hired_at`, falta `department_id`); `tax_id` UNIQUE global entre tenants | **Corregido** (incremento 2): adaptador SQL sobre columnas reales; FK a `tenants` y UNIQUE global retirados; único por tenant |
| ERP-F-21 | Alta | `AttendanceService.punchIn/punchOut` no validan tenant del empleado/registro | Corregido (incremento 6: servicio legacy reemplazado; toda consulta filtra `tenant_id`) |
| ERP-F-22 | Media | `EinvoicingApplicationTests.contextLoads` falla sin infraestructura completa (R2DBC_URL, Redis, Kafka, IA); `processTestAot` impedía ejecutar cualquier test | AOT de tests desactivado salvo `-PaotTests`; contextLoads sigue fallando (preexistente) |
| ERP-F-23 | Baja | Toolchain Java 24 (no LTS, sin soporte) | Cambiado a Java 25 LTS (build y Dockerfile) |
| ERP-F-24 | Media | `EncryptionService` usa `Cipher.getInstance("AES")` (ECB, sin IV ni integridad) y trunca la clave de texto | Abierto (sin usos actuales); RR. HH. usa `AesGcmFieldCipher`. Migrar o retirar |
| ERP-F-25 | Alta | Nómina heredada (`PayrollService` + calculadoras EC/CL/ES/US) con tasas legales fijas en código, sin IR, sin prorrateo ni décimos/fondos de reserva | Corregido (incremento 8: reemplazada por `/api/v1/hr/payroll` parametrizable; código heredado retirado) |
| ERP-F-26 | Media | `DocumentGeneratorService` simulado (sin uso, sin plantillas ni PDF reales) | Corregido (incremento 10: eliminado; generación real en `/api/v1/hr/document-templates` y contratos) |
