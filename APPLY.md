# Aplicar el delta ERP
En la raíz del ERP: `patch -p1 --dry-run < delta.patch && patch -p1 < delta.patch` (el parche ya borra los archivos; `DELETED.txt` es la lista). El overlay contiene solo los archivos nuevos/cambiados.
Variables nuevas: `MANAGEMENT_BASE_URL`, `MANAGEMENT_TOKEN_URL`, `MANAGEMENT_CLIENT_ID`, `MANAGEMENT_CLIENT_SECRET`, `MANAGEMENT_APP_KEY` (def. `stuverp`). En Management: crear cuenta de servicio y grant `erp.enabled`. Ejecutar la nueva tabla `invoice_sequence` (schema.sql). NO compilado.
