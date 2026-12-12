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
- **Datos bancarios:** número cifrado con AES-256-GCM (AAD = tenant|colaborador|cuenta), clave dedicada `APP_HR_ENCRYPTION_KEY` (Base64, 32 bytes; sin ella el submódulo falla cerrado). Solo se guardan en claro los 4 últimos dígitos; la auditoría nunca contiene el número.
- **Documentos:** binario en S3 privado (`APP_HR_DOCUMENTS_BUCKET`; credenciales por rol IAM), metadatos y SHA-256 en BD. Se sube el objeto y luego la transacción; si esta falla, se borra el objeto (compensación). Sin bucket ⇒ 503. **Pendiente infra:** el bucket no está en `stuvvion-infra` (solo el de respaldos).
- **Asistencia:** marcaciones inmutables (corrección = marcación MANUAL con motivo o anulación). El resumen diario se calcula, no se almacena; los minutos adicionales no se clasifican legalmente aquí (lo hará nómina con parámetros). Feriados por tenant como datos. Tabla `attendance_records` heredada queda sin uso.
- **Ausencias:** valores legales (p. ej. CT art. 69: 15 días, +1 por año desde el 6.º, tope 15) se cargan como política del tenant con vigencia; ninguna cifra en código. Sin política configurada, el saldo responde 409. Antes de la primera vigencia se aplica la primera versión. La solicitud copia `deductsVacation` del tipo (cambios posteriores del tipo no alteran saldos comprometidos). Vacaciones proporcionales de liquidación: pendiente en nómina/desvinculación.
- **Nómina:** el tenant carga los 12 parámetros (`PayrollParam`) con vigencia y la tabla IR del año; sin ellos el cálculo responde 409. Valor vigente = el del primer día del mes. Las tasas son fracciones (0.0945). Un parámetro o tabla que afecte un rol aprobado se rechaza. Sin configuración del colaborador: décimos provisionados y fondos de reserva mensualizados. IR: (base IESS − aporte personal) × 12 con la tabla del año, menos rebaja anual declarada, ÷ 12 (sin reliquidación por ingresos reales acumulados: pendiente). El detalle de cada línea guarda los conceptos y los parámetros aplicados (jsonb). Aprueba `PAYROLL_APPROVE` distinto de quien calculó (OWNER exento). Solo entran colaboradores ACTIVE con sueldo.
- **BD:** modo `shared` por defecto (ERP-F-17).
- **Expediente:** reutiliza la tabla `employees` (evolucionada con `ALTER … IF NOT EXISTS`); nómina/asistencia leen la misma fila vía `EmployeeRepositoryPort`. Sin FK a `tenants`; identificación única por tenant. La desvinculación (TERMINATED) se reserva al proceso §4.9. Edad mínima laboral y demás reglas legales irán como parámetros versionados, no en código.

## Incrementos
| # | Alcance | Estado |
|---|---|---|
| 0 | Build compila (JDK 25), schema idempotente, routing `shared`, tests ejecutables | Hecho |
| 1 | RBAC RR. HH., auditoría, unidades (empresa/sucursal/establecimiento/departamento/área/unidad), centros de costo, cargos (perfil, funciones, requisitos, línea de reporte, banda), organigrama | Hecho |
| 2 | Expediente: identificación EC (cédula módulo 10 / pasaporte), datos personales/contacto, estado (ACTIVE/SUSPENDED), alta con cargo/unidad/jefe, cambios con vigencia (historial de cargos y salarial), control de vacantes por headcount, contactos de emergencia; ERP-F-20 corregido | Hecho |
| 3 | Datos bancarios (AES-256-GCM, revelado auditado, solo HR_ADMIN/OWNER), formación, certificaciones con reporte de vencimientos | Hecho |
| 4 | Documentos del expediente: versiones inmutables, SHA-256 verificado en cada descarga, S3 (SSE), tipos PDF/PNG/JPEG validados por firma, máx. 10 MB, categorías confidenciales (MEDICAL/DISCIPLINARY), archivo en vez de borrado | Hecho |
| 5 | Competencias (nivel 1–5, origen, histórico; búsqueda de talento por nivel mínimo) y experiencia laboral previa | Hecho |
| 6 | Asistencia (§4.5): jornadas semanales (zona horaria, tolerancia, turnos nocturnos), horario por colaborador con vigencias, feriados como datos, vínculo colaborador↔usuario, marcación propia (hora del servidor, validación de secuencia), manual con motivo, importación de dispositivos idempotente, anulación auditada, resumen diario (atrasos, salidas anticipadas, trabajado, adicional, anomalías); ERP-F-21 corregido | Hecho |
| 7 | Permisos, licencias y vacaciones: tipos configurables (días/horas, calendario/laborables, remunerado, descuenta vacaciones, exige documento), política de vacaciones versionada por vigencia, saldo por años cumplidos + ajustes auditados, solicitud propia o por RR. HH., aprobación humana (jefe directo o `LEAVE_APPROVE`, sin autoaprobación), sin solapes, cancelación; asistencia muestra `ON_LEAVE` y descuenta permisos por horas | Hecho |
| 8 | Nómina (Ecuador): parámetros legales versionados por vigencia (sin cifras en código), tabla IR por año, elecciones del colaborador (décimos/fondos de reserva mensualizados o provisionados, rebaja IR), novedades (comisiones, bonos, ingresos no salariales, horas suplementarias/extraordinarias, anticipos, préstamos, descuentos), motor determinista (prorrateo por días, licencias no remuneradas, IESS, décimos, fondos de reserva, provisión de vacaciones, IR proyectado), rol mensual con aprobación segregada e inmutable, rol de pagos en autoservicio; ERP-F-25 corregido | Hecho |
| 9 | Liquidación/finiquito y desvinculación (§4.9) | Siguiente |
| 10+ | ATS; contratos/firma; desempeño; relaciones laborales; desvinculación; IA con supervisión | Pendiente |

## API (base `/api/v1/hr`)
`GET /me/access` · `GET|POST /access/grants` · `DELETE /access/grants/{userId}/{role}` · `GET /audit?entityType&entityId&from&to&limit`
`/employees` (POST alta, GET `?status&orgUnitId&positionId&search&limit&offset`, GET `/{id}`, PUT `/{id}/personal`, GET|POST `/{id}/assignments`, POST `/{id}/status`, GET|POST|DELETE `/{id}/emergency-contacts`, GET|POST|DELETE `/{id}/education` y `/{id}/certifications`, GET `/{id}/bank-accounts`, PUT `/{id}/bank-account`, POST `/{id}/bank-account/reveal`) · `GET /certifications/expiring?days` · `/employees/{id}/competencies` y `/{id}/experience` (GET/POST/DELETE) · `GET /competencies/search?name&minLevel` · `/employees/{id}/documents` (POST multipart `file` + `category`,`title`; GET; `/{docId}/versions` GET/POST multipart con `expectedVersion`; `/{docId}/content?version`; `/{docId}/archive|restore`) ·
`/attendance/schedules` (GET `?includeInactive`, POST, PUT `/{id}` con `version`, PATCH `/{id}/active`) · `/employees/{id}/schedules` (GET/POST) · PUT `/employees/{id}/user-link` · `/attendance/holidays` (GET `?from&to`, POST, DELETE `/{id}`) · POST `/attendance/me/punch` · GET `/attendance/me/daily?from&to` · POST `/attendance/punches` (manual), `/punches/import` (lote ≤1000), `/punches/{id}/void` · GET `/employees/{id}/attendance/punches|daily?from&to` (≤62 días) ·
`/leave/types` (GET/POST, PUT `/{id}` con `version`,`active`) · `/leave/policies` (GET/POST) · `/leave/me/balance` · `/leave/me/requests` (GET `?from&to`, POST) · `/leave/employees/{id}/balance?asOf` · `/leave/employees/{id}/adjustments` (GET/POST) · `/leave/employees/{id}/requests` (GET/POST) · GET `/leave/approvals` · POST `/leave/requests/{id}/approve|reject|cancel` `{version, comment}` ·
`/payroll/parameters` (GET, POST, GET `/effective?period=AAAA-MM`) · `/payroll/tax-tables/{year}` (GET, PUT) · `/payroll/employees/{id}/settings` (GET, PUT `version`) · `/payroll/items?period&employeeId` · POST `/payroll/employees/{id}/items` · DELETE `/payroll/items/{id}` · GET `/payroll/runs?year` · POST `/payroll/runs/{AAAA-MM}/calculate` · POST `/payroll/runs/{id}/approve` `{version}` · GET `/payroll/runs/{id}/lines` · GET `/payroll/employees/{id}/payslips` · GET `/payroll/me/payslips` ·
`/org/units` · `/org/cost-centers` · `/org/positions` (POST crear, GET listar `?includeInactive`, GET/PUT `/{id}` con `version`, POST `/{id}/activate|deactivate` `{version}`) · `GET /org/chart`

## Pruebas
`./gradlew test --tests 'org.stuvvion.stuverp.hr.*'` (integración con Testcontainers: PostgreSQL 16 y adobe/s3mock; requiere Docker, se omite sin él).
