# RR. HH. — registro compacto de avances

Especificación: `prompt_maestro_erp_facturacion_rrhh_ia.md` §4. Hallazgos técnicos: `docs/ERP-SEPARACION.md`.

## Decisiones
- **Identidad/tenant:** JWT de Management (`sub`, `org_id`, `role`). `tenant_id` = `org_id`. Sin FK a `tenants` en tablas `hr_*`.
- **RBAC RR. HH.:** Management solo emite `OWNER|MEMBER`. `OWNER` ⇒ todos los permisos. `MEMBER` ⇒ roles de `hr_role_grants`
  (`HR_ADMIN`, `HR_MANAGER`, `HR_ANALYST`, `HR_AUDITOR`; permisos en `HrRole`). Fail-closed.
- **Permiso por campo:** remuneración (`COMPENSATION_READ/WRITE`) separada del expediente; banda salarial enmascarada sin permiso.
- **Auditoría:** `hr_audit_events` append-only, escrita en la misma transacción que el cambio (si falla, se revierte el cambio).
- **Concurrencia:** bloqueo optimista por `version` en toda actualización (409 en conflicto).
- **Persistencia:** SQL explícito con `DatabaseClient` (`writeDatabaseClient`); cada sentencia filtra `tenant_id`. Esquema en `hr-schema.sql` (idempotente).
- **BD:** modo `shared` por defecto (ERP-F-17).

## Incrementos
| # | Alcance | Estado |
|---|---|---|
| 0 | Build compila (JDK 25), schema idempotente, routing `shared`, tests ejecutables | Hecho |
| 1 | RBAC RR. HH., auditoría, unidades (empresa/sucursal/establecimiento/departamento/área/unidad), centros de costo, cargos (perfil, funciones, requisitos, línea de reporte, banda), organigrama | Hecho |
| 2 | Expediente: identificación EC (cédula/RUC/pasaporte), datos personales/contacto, estado, asignación cargo/unidad/jefe, historial de cargos y salarial, contactos de emergencia; corregir ERP-F-20 | Siguiente |
| 3+ | Documentos del expediente y versiones; asistencia (ERP-F-21); nómina parametrizable; ATS; contratos/firma; desempeño; relaciones laborales; desvinculación; IA con supervisión | Pendiente |

## API (base `/api/v1/hr`)
`GET /me/access` · `GET|POST /access/grants` · `DELETE /access/grants/{userId}/{role}` · `GET /audit?entityType&entityId&from&to&limit`
`/org/units` · `/org/cost-centers` · `/org/positions` (POST crear, GET listar `?includeInactive`, GET/PUT `/{id}` con `version`, POST `/{id}/activate|deactivate` `{version}`) · `GET /org/chart`

## Pruebas
`./gradlew test --tests 'org.stuvvion.stuverp.hr.*'` (integración con Testcontainers; requiere Docker, se omite sin él).
