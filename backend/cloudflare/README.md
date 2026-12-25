# Backend de colas — Raids PoGo

## Estado

Implementación inicial en desarrollo en la rama backend-cloudflare. Incluye Worker TypeScript, Durable Object SQLite, verificación criptográfica de Firebase ID tokens, validación del perfil Firestore, colas FIFO, confirmaciones, alarmas, estado privado y WebSocket. Todavía no está desplegado ni conectado a Android. La rama main y la APK estable permanecen intactas.

## Arquitectura seleccionada

- Firebase Authentication: identidad de los entrenadores. El cliente enviará el Firebase ID token por HTTPS al abrir la conexión.
- Cloudflare Worker: puerta de entrada HTTPS, validación del token y control de solicitudes.
- Un Cloudflare Durable Object con SQLite: coordinador de las colas por jefe Pokémon, asignaciones FIFO, sesiones y vencimientos. Se empieza con un coordinador compartido para permitir una sola conexión en la pantalla de catálogo y evitar una conexión por cada Pokémon. Las filas se separan por bossId y tienen índices. La partición en varios coordinadores solo se hará si las métricas reales demuestran que hace falta.
- WebSocket Hibernation API: conexión persistente para actualizaciones; sin sondeo periódico de contadores.
- Firestore: se conserva para perfiles y salas ya existentes. La integración de las salas asignadas se hará en una fase separada, sin cambiar las reglas actuales hasta probar el flujo completo.

## Terminología de producto

La interfaz usará «Entrenadores esperando para unirse» y «Anfitriones esperando crear una sala». No se mostrarán abreviaturas de ejemplo como «U» o «Cs».

## Reglas de negocio que debe aplicar el coordinador

1. Las solicitudes se separan por identificador de jefe Pokémon.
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

La ejecución de GitHub Actions [#51755722765](https://github.com/zeajeison-dot/RaidsPoGo/actions/runs/51755722765) terminó correctamente con 7 pruebas de integración, comprobación TypeScript y empaquetado de prueba de Wrangler. Después se añadió una prueba de concurrencia entre dos anfitriones y se optimizó la difusión de contadores mediante deltas; esa revisión ampliada está pendiente de la siguiente ejecución de CI.

Esta validación se ejecuta en entorno local de pruebas de Cloudflare; no significa que el Worker esté desplegado ni que se haya probado contra una cuenta Firebase/Cloudflare de producción.

## Preparación del despliegue (todavía no ejecutado)

El repositorio incluye el workflow manual `.github/workflows/desplegar-backend-cloudflare.yml`. No se despliega automáticamente.

Cuando llegue el momento de desplegar:

1. Crear una cuenta gratuita de Cloudflare y habilitar el subdominio `workers.dev`.
2. Crear inicialmente el Worker `raidspogo-queue` desde el panel de Cloudflare para que el recurso exista.
3. Crear un API Token de cuenta con rol **Workers Editor**, limitado al Worker `raidspogo-queue`. Cloudflare documenta que Wrangler necesita el Account ID y un token; los despliegues de un Worker existente pueden usar el rol Editor. <https://developers.cloudflare.com/workers/ci-cd/external-cicd/github-actions/>
4. En GitHub, abrir Settings → Secrets and variables → Actions y crear:
   - `CLOUDFLARE_API_TOKEN`: token creado en Cloudflare.
   - `CLOUDFLARE_ACCOUNT_ID`: identificador de la cuenta.
5. Abrir Actions → «Desplegar backend Cloudflare (manual)», seleccionar la rama `backend-cloudflare` y ejecutar el workflow.

El token no se debe pegar en el código ni enviarlo por el chat. El despliegue no debe ejecutarse hasta terminar las pruebas y revisar las reglas de Firebase. El Worker usará `workers.dev`; no requiere comprar un dominio.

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
