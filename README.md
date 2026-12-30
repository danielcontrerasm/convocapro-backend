# API de ConvocaPro

Aplicación Spring Boot para una instalación de ConvocaPro existente con PostgreSQL 15 o posterior. El servicio admite cuentas, planes, control de intentos, historial de sesiones y repaso de simulacros. Las cuentas anteriores conservan su acceso hasta recibir un plan. Los registros públicos comienzan en Gratis.

## Preparar la actualización

1. Haz una copia de la base y confirma la zona horaria de la JVM anterior. Pausa las escrituras para el cambio de versión. Conserva las credenciales, el secreto JWT y la zona horaria para las sesiones vigentes.
2. Conecta psql como propietario de las tablas existentes. Ejecuta `psql -X -v ON_ERROR_STOP=1 -f migrations/001_historial.sql`. Si el servidor anterior usaba otra zona, añade por ejemplo `-c "SET cnsc.session_zone = 'America/Bogota'"` antes de `-f`. La zona predeterminada es UTC.
3. Carga las explicaciones autorizadas por un canal privado antes de arrancar la API. El importador usa una lista JSON con campos `question`, `answer` (texto de la opción correcta), `explanation` y el booleano opcional `reviewRecommended`. Cada par debe coincidir con el banco. Una carga idéntica se puede repetir. Una discrepancia cancela la carga completa. El script solo agrega explicaciones y nunca altera el banco.

```bash
set -o pipefail
python3 migrations/import_explanations.py "$ARCHIVO_PRIVADO" | psql -X -v ON_ERROR_STOP=1
```

4. Configura `SPRING_DATASOURCE_URL` (JDBC), `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `APP_JWT_SECRET` y `APP_JWT_EXPIRATION_MINUTES`. Usa `SPRING_JPA_HIBERNATE_DDL_AUTO=validate`. El puerto predeterminado es 8080 y admite `PORT`. Para otros dominios o desarrollo, define `APP_CORS_ORIGINS` con los orígenes exactos separados por comas, por ejemplo `http://localhost:5173`.
5. Compila con JDK 17 o superior y `mvn clean verify`. Ejecuta el jar de `target` o utiliza el Dockerfile. Comprueba `GET /api/health` y la sesión antes de activar la interfaz web.

## Historial y datos privados

El servicio carga las explicaciones al arrancar. Si se incorporan más, reinicia la API. Cada nuevo intento guarda su propia corrección. Los contadores previos no permiten reconstruir fechas ni respuestas ausentes. El historial personal identifica al usuario por su sesión y el historial por usuario requiere permisos de administrador.

Conserva datos, copias de seguridad, material de los exámenes y archivos de entorno fuera del repositorio. La aplicación utiliza las cuentas existentes. El arranque no genera usuarios de demostración.
