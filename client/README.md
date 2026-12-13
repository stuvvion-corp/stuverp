# STUVVION ERP — cliente Kotlin Multiplatform

Frontend del ERP con la misma arquitectura que `stuvvion-corp/manager`: lógica compartida en Kotlin y una UI nativa por plataforma.
Build independiente del backend (este directorio tiene su propio `settings.gradle.kts`).

| Módulo | Contenido |
|---|---|
| `sharedLogic` | Ktor + kotlinx.serialization: sesión, HTTP autenticado, contratos de `/api/v1/hr`. Targets Android, iOS (framework `SharedLogic`) y JS (librería npm `sharedLogic` con `.d.ts`). |
| `sharedUI` | Compose Multiplatform (Android): inicio/marcación, ausencias, aprobaciones, colaboradores, estructura, nómina, ajustes. |
| `androidApp` | Shell Android con flavors `dev`/`qa`/`prod`. |
| `webApp` | React + TypeScript + Vite (shadcn), consume `sharedLogic` vía `createWebSession`/`createWebGateway`. |

## Identidad
El ERP **no autentica**: la persona inicia sesión con su cuenta STUVVION contra Management (`/api/v1/tenant/auth/*`, realm de clientes)
y el cliente envía ese Bearer al backend del ERP, que lo valida por JWKS. Por eso hay dos URLs por ambiente:

| Variable | Qué es |
|---|---|
| `authBaseUrl` / `VITE_STUVVION_AUTH_BASE_URL` | Management API |
| `apiBaseUrl` / `VITE_STUVVION_API_BASE_URL` | Backend del ERP |

Android: `-Pstuvvion.<env>.authBaseUrl=… -Pstuvvion.<env>.apiBaseUrl=…` (o `~/.gradle/gradle.properties`). DEV usa `10.0.2.2:8080` (Management) y `10.0.2.2:8082` (ERP con `API_PORT=8082`).
Web: `webApp/.env.<mode>`; el origen web debe estar en `CORS_ALLOWED_ORIGINS` de Management y del ERP.

Permisos: la UI muestra módulos según `GET /api/v1/hr/me/access` (pista de UI; el backend es la autoridad).

## Comandos
```bash
./gradlew :sharedLogic:allTests          # pruebas de la lógica compartida
./gradlew :androidApp:assembleDevDebug   # APK de desarrollo (requiere Android SDK)
npm install && npm start                 # web en http://localhost:8091 (compila sharedLogic JS primero)
npm run build                            # build web de producción
```

## Pendiente
- `iosApp` (SwiftUI): `sharedLogic` ya exporta `createIosSession(authBaseUrl, apiBaseUrl, env)` e `IosApiGateway`; falta la app.
- Pantallas de reclutamiento, desempeño, desvinculación, contratos/firma y documentos del expediente (los contratos existen en el backend).
- Dominio público del ERP para `.env.production` (no definido aún en `stuvvion-infra`).
