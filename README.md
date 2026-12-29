# Raids PoGo

Aplicación Android para organizar grupos de incursiones de Pokémon GO.

## Identidad Android estable

- Nombre visible: Raids PoGo
- `applicationId`: `com.zeajeison.raidspogo`
- `namespace`: `com.zeajeison.raidspogo`
- Versión inicial: `1.0.0`
- `versionCode`: `1`
- `minSdk`: 26
- `compileSdk`: 36

**No cambiar el `applicationId` ni la clave de firma después de distribuir el primer APK.** Para cada actualización se conserva el mismo identificador, se usa la misma clave de firma y se aumenta `versionCode`. Así Android instala la nueva versión encima de la anterior y conserva sus datos.

## Compilación

El flujo de GitHub Actions compila el APK Release al publicar una etiqueta `v*`, por ejemplo `v1.0.0`, y adjunta `Raids PoGo.apk` al GitHub Release.

Configurar estos secretos del repositorio antes de publicar el primer Release:

- `RAIDS_KEYSTORE_BASE64`: archivo JKS/PKCS12 codificado en Base64.
- `RAIDS_KEYSTORE_PASSWORD`: contraseña del almacén.
- `RAIDS_KEY_ALIAS`: alias de la clave.
- `RAIDS_KEY_PASSWORD`: contraseña de la clave.

La misma clave debe conservarse de forma segura para todas las versiones futuras. No subir el keystore ni sus contraseñas al repositorio.

## Convención de código

Las funciones, variables, modelos y estados de negocio se nombran en español, por ejemplo `cargarCatalogoPokemon()`, `crearIncursion()` y `EN_PROGRESO`. Los nombres exigidos por Android, Kotlin y bibliotecas externas permanecen en su forma oficial.

## Recursos gráficos

No se incluyen sprites ni ilustraciones oficiales de Pokémon. Antes de incorporar imágenes se debe verificar que exista autorización o una licencia que permita expresamente su uso y redistribución en la aplicación.

## APK de validación de Pull Requests

Las compilaciones de validación publican el APK Debug como artefacto descargable de GitHub Actions, con una retención de 14 días. Entra a la ejecución correspondiente, abre **Artifacts** y descarga el archivo `Raids-PoGo-debug-<número>`. Las APK Debug son exclusivamente para pruebas y no sustituyen la versión Release.
