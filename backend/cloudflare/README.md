# Backend de colas — Raids PoGo

## Estado

Backend desplegado en Cloudflare Workers el 25/12/2026: https://raidspogo-queue.zeajeison.workers.dev. El despliegue quedó validado por GitHub Actions [#51853576029](https://github.com/zeajeison-dot/RaidsPoGo/actions/runs/51853576029), incluyendo pruebas de integración, TypeScript y publicación con Wrangler. La integración Android está en revisión en el PR [#1](https://github.com/zeajeison-dot/RaidsPoGo/pull/1); todavía falta probar el flujo completo en dos dispositivos. La versión Release estable y la rama main no se han modificado.

## Arquitectura seleccionada

- Firebase Authentication: identidad de los entrenadores. El cliente enviará el Firebase ID token por HTTPS al abrir la conexión.
- Cloudflare Worker: puerta de entrada HTTPS, validación del token y control de solicitudes.
- Un Cloudflare Durable Object con SQLite: coordinador de las colas por jefe Pokémon, asignaciones FIFO, sesiones y vencimientos. Se empieza con un coordinador compartido para permitir una sola conexión en la pantalla de catálogo y evitar una conexión por cada Pokémon. Las filas se separan por bossId y tienen índices. La partición en varios coordinadores solo se hará si las métricas reales demuestran que hace falta.
- WebSocket Hibernation API: conexión persistente para actualizaciones; sin sondeo periódico de contadores.
- Firestore: se conserva para perfiles y salas ya existentes. La integración de las salas asignadas se hará en una fase separada, sin cambiar las reglas actuales hasta probar el flujo completo.

## Terminología de producto

La interfaz usará «Entrenadores esperando para unirse» y «Anfitriones esperando crear una sala». No se mostrarán abreviaturas de ejemplo como «U» o «Cs».

## Reglas de negocio que debe aplicar el coordinador

1. Las colas se separan por identificador de jefe Pokémon, pero cada entrenador dispone de un único espacio global de participación: solo puede mantener una solicitud WAITING/PRIORITY/ASSIGNED, como anfitrión o participante y para cualquier jefe. Reintentar la misma solicitud devuelve el ticket existente; intentar otra participación se rechaza.
2. FIFO para entrenadores y anfitriones.
3. Un anfitrión solicita entre 1 y 10 participantes adicionales; el anfitrión no cuenta dentro de esa cantidad.
4. Solo se asigna un anfitrión cuando hay suficientes entrenadores en espera para completar la cantidad solicitada.
5. Cada participante asignado tiene 60 segundos para confirmar con «Ya envié la solicitud de amistad».
6. El anfitrión dispone de 120 segundos desde la asignación para completar el proceso de aceptación.
7. Si el anfitrión vence, la sesión se cierra. Los participantes que confirmaron regresan con prioridad por delante de solicitudes nuevas; los que no confirmaron pierden el turno.
8. «Invitación incursión enviada» cierra inmediatamente la sesión y evita nuevas asignaciones a esa sesión.
9. Reintentos de red y pulsaciones repetidas deben ser idempotentes.
10. Ningún cliente puede escribir o cambiar el ticket de otro entrenador.

## Optimización de cuotas

- Una conexión WebSocket por sesión de catálogo, no una conexión por tarjeta o por Pokémon.
- Usar la API de hibernación para que conexiones inactivas no mantengan duración facturable.
- Enviar al cliente solo contadores y cambios incrementales; no descargar la cola completa.
- No usar polling periódico ni mensajes de latido de aplicación innecesarios; los pings de protocolo no generan cargo de mensajes.
- Un solo mecanismo alarm() para el coordinador: guardar todos los vencimientos en SQLite y programar únicamente el próximo vencimiento global.
- No reprogramar la alarma si la fecha límite más próxima no cambió.
- Procesar asignaciones y vencimientos en transacciones SQLite.
- No consultar Firestore en cada mensaje de cola. El Worker verificará el ID token y, cuando sea necesario, leerá el perfil mediante el token del propio usuario. El coordinador conservará en SQLite solo los datos mínimos necesarios durante la solicitud activa. El Código de Entrenador del anfitrión solo se enviará a los participantes que ya hayan sido asignados a esa sesión; nunca se incluirá en los contadores ni en difusiones generales. Se eliminará de la caché al cerrar o vencer la sesión.
- Aplicar deduplicación, límites por UID, límites de tamaño de mensajes y presupuestos internos conservadores.
- Mantener las filas necesarias para auditoría mínima. La política de retención y limpieza por lotes todavía está pendiente y deberá implementarse antes de producción; las eliminaciones también consumen escrituras.
- Reservar margen: no diseñar para consumir el 100 % de las cuotas gratuitas.

## Cuotas oficiales consultadas (Workers Free)

- Workers Free: 100.000 solicitudes por día y 10 ms de CPU por invocación.
- Durable Objects Free: 100.000 solicitudes por día (incluye HTTP, invocaciones de alarmas y conexiones WebSocket iniciales) y 13.000 GB-s por día.
- Durable Objects SQLite: 5 millones de filas leídas por día, 100.000 filas escritas por día y 5 GB de almacenamiento total.
- Cada setAlarm() cuenta como una fila escrita; las eliminaciones también cuentan como escrituras.
- La conexión WebSocket inicial requiere una solicitud. Los mensajes WebSocket entrantes se computan con relación 20:1; los mensajes salientes y pings de protocolo no generan solicitudes facturables. El protocolo del backend no necesita mensajes de sondeo del cliente.
- Las cuotas diarias de Durable Objects se restablecen a las 00:00 UTC. Superar un límite gratuito puede impedir que los objetos se inicien hasta el siguiente restablecimiento.

Las cuotas son compartidas por la cuenta Cloudflare y pueden cambiar. No se garantiza un número mensual de usuarios o solicitudes sin medir el tamaño real de los mensajes, el número de operaciones y la concurrencia.

## Modelo de consumo que se medirá

El límite más sensible para las colas probablemente será el de 100.000 filas SQLite escritas al día, no el de 5 millones de lecturas. Cada alta, asignación, confirmación, cierre, vencimiento, cambio de prioridad y limpieza puede escribir una o varias filas. Por eso no se calculará capacidad suponiendo una escritura por acción: las pruebas contarán las filas reales que devuelve SQLite.

El código mantiene contadores SQLite mediante triggers para contabilizar mutaciones de tickets, sesiones y participantes. Los umbrales iniciales son deliberadamente conservadores: máximo 10.000 tickets nuevos al día, pausa de nuevas altas al llegar a 12.000 mutaciones registradas, pausa de asignaciones automáticas cerca de 13.000 y límite de 19.000 mutaciones antes de rechazar otras acciones del cliente. Cada mutación de negocio también actualiza la fila de medición, y cada ticket nuevo incrementa el contador diario; por tanto, el consumo real de filas escritas es mayor que el contador de mutaciones. Se reserva margen para alarmas y vencimientos. Estos umbrales son protecciones iniciales, no una garantía matemática de que nunca se alcance el límite compartido de la cuenta; deben ajustarse con mediciones de producción.

## Autenticación

El Worker verificará criptográficamente los Firebase ID tokens:
- algoritmo RS256;
- firma con las claves públicas oficiales de Firebase Authentication;
- aud igual al proyecto raids-pogo;
- iss igual a https://securetoken.google.com/raids-pogo;
- sub no vacío;
- exp, iat y auth_time válidos.

El UID se obtendrá del token verificado, nunca de un UID enviado libremente por Android. Las claves públicas se almacenarán en caché según sus cabeceras de vigencia.

## API implementada en esta fase

- `GET /health`: estado básico del Worker, sin datos personales.
- `GET /api/queue`: contadores públicos por jefe Pokémon; requiere Firebase ID token.
- `POST /api/queue` con `action=join`: solicitar plaza como entrenador.
- `POST /api/queue` con `action=host`: solicitar sala con 1–10 participantes adicionales.
- `POST /api/queue` con `action=myStatus`: consultar solo las solicitudes y asignaciones propias.
- `POST /api/queue` con `action=confirmFriendRequest`: confirmar que se envió la solicitud de amistad.
- `POST /api/queue` con `action=invitationSent`: el anfitrión cierra la sesión con el texto de interfaz «Invitación incursión enviada».
- `POST /api/queue` con `action=leave`: cancelar una solicitud que todavía no está asignada.
- `GET /api/queue/ws`: WebSocket autenticado; envía una instantánea inicial, luego solo deltas de contadores para los Pokémon modificados y el estado privado de los UID afectados, sin polling.

Los campos de identidad se obtienen del token verificado, nunca de un UID indicado por el cliente. Para altas nuevas el Worker valida el documento trainerProfiles del propio usuario en Firestore; el resultado válido se conserva en caché de memoria por cinco minutos para reducir lecturas. El Código de Entrenador y el Nickname no se copian a las colas. Los participantes asignados reciben los UID de sus compañeros y consultan los perfiles mediante las reglas existentes de Firestore.

## Validación automatizada

La revisión ampliada del backend pasó las 8 pruebas de integración, la comprobación TypeScript y el empaquetado de Wrangler en GitHub Actions. El despliegue posterior se ejecutó correctamente en [#51853576029](https://github.com/zeajeison-dot/RaidsPoGo/actions/runs/51853576029), que publicó el Worker en workers.dev.

El despliegue correcto confirma que Wrangler publicó la versión del Worker. Todavía deben completarse pruebas funcionales autenticadas desde la app Android, incluyendo concurrencia real, reconexión WebSocket y vencimientos de 60/120 segundos.

## Despliegue actual

El workflow manual `.github/workflows/desplegar-backend-cloudflare.yml` ya se ejecutó correctamente. Se configuraron los secretos `CLOUDFLARE_API_TOKEN` y `CLOUDFLARE_ACCOUNT_ID` en GitHub Actions; sus valores no se guardan en el repositorio ni se comparten por chat.

URL desplegada: <https://raidspogo-queue.zeajeison.workers.dev>.

El workflow continúa siendo manual. Los siguientes despliegues se harán solo cuando cambie el backend y después de revisar las pruebas.

## Antes de activar producción

- Pruebas de concurrencia con varios anfitriones y participantes.
- Pruebas de idempotencia, reconexión y tokens vencidos.
- Pruebas de los límites de 60 y 120 segundos.
- Pruebas de prioridad tras el vencimiento del anfitrión.
- Pruebas de presupuesto de CPU, filas SQLite y mensajes.
- Implementar retención y limpieza por lotes de sesiones y tickets antiguos.
- Reglas de Firebase revisadas para asegurar que los clientes no puedan alterar colas ni sesiones.
- Integración controlada con la creación/cierre de salas Firestore.
- Despliegue de prueba separado de la APK Release.

## Importante

No introducir credenciales de Cloudflare, claves privadas ni secretos de Firebase en el repositorio. Los secretos de despliegue deben configurarse en el panel de Cloudflare o en los secretos de GitHub Actions.


## Notificaciones push al anfitrión

Cuando `matchBoss` asigna un participante a una sala, el coordinador encola un aviso individual al anfitrión. Cada participante asignado genera su propio mensaje; el aviso no espera a que la sala esté completa ni a la confirmación de amistad.

- Android registra el token FCM del dispositivo usando el Firebase ID token del usuario.
- El Durable Object conserva hasta cinco tokens por UID en SQLite.
- El Worker envía cada aviso mediante Firebase Cloud Messaging HTTP v1.
- El texto enviado es «Nuevo participante en tu sala» y «Un entrenador se ha unido a tu sala. Revisa la lista de participantes».
- Si FCM falla, la operación de cola continúa; una falla de notificaciones nunca revierte la asignación.

### Configuración obligatoria de credenciales

El Worker necesita una cuenta de servicio del mismo proyecto Firebase `raids-pogo` con permiso para enviar mensajes de Firebase Cloud Messaging. En Cloudflare, abre el Worker `raidspogo-queue`, entra a **Settings → Variables and Secrets** y crea estos dos valores como **Secrets** (no como variables públicas):

- `FIREBASE_CLIENT_EMAIL`: campo `client_email` del JSON de la cuenta de servicio.
- `FIREBASE_PRIVATE_KEY`: campo `private_key` del mismo JSON, conservando los saltos de línea o usando los caracteres `\\n`.

No subas el JSON de la cuenta de servicio al repositorio ni lo compartas en el chat. Habilita Firebase Cloud Messaging API en el proyecto de Google Cloud asociado. Después de guardar los secretos será necesario desplegar el Worker actualizado para activar el envío. La app debe estar instalada con permiso de notificaciones concedido.
