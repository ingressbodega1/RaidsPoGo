# Backend de colas — Raids PoGo

## Estado

Diseño técnico inicial en la rama backend-cloudflare. No está desplegado y todavía no está conectado a Android ni a Firebase. La rama main y la APK estable permanecen intactas.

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
- Mantener las filas necesarias para auditoría mínima y hacer limpieza en lotes; las eliminaciones también consumen escrituras.
- Reservar margen: no diseñar para consumir el 100 % de las cuotas gratuitas.

## Cuotas oficiales consultadas (Workers Free)

- Workers: 100.000 solicitudes por día y 10 ms de CPU por invocación.
- Durable Objects: 100.000 solicitudes por día y 13.000 GB-s por día.
- Durable Objects SQLite: 5 millones de filas leídas por día, 100.000 filas escritas por día y 5 GB de almacenamiento total.
- Cada setAlarm() cuenta como una fila escrita; las eliminaciones también cuentan como escrituras.
- La conexión WebSocket inicial requiere una solicitud. Los mensajes WebSocket entrantes tienen una relación 20:1 para el cómputo de solicitudes facturables de Durable Objects; los mensajes salientes y los pings de protocolo no generan ese cargo.
- Las cuotas diarias de Durable Objects se restablecen a las 00:00 UTC. Superar un límite gratuito puede impedir que los objetos se inicien hasta el siguiente restablecimiento.

Las cuotas son compartidas por la cuenta Cloudflare y pueden cambiar. No se garantiza un número mensual de usuarios o solicitudes sin medir el tamaño real de los mensajes, el número de operaciones y la concurrencia.

## Modelo de consumo que se medirá

El límite más sensible para las colas probablemente será el de 100.000 filas SQLite escritas al día, no el de 5 millones de lecturas. Cada alta, asignación, confirmación, cierre, vencimiento, cambio de prioridad y limpieza puede escribir una o varias filas. Por eso no se calculará capacidad suponiendo una escritura por acción: las pruebas contarán las filas reales que devuelve SQLite.

Como presupuesto inicial de seguridad, el backend debe empezar a rechazar nuevas altas no críticas antes de consumir el 70 % del presupuesto diario estimado de escrituras. Las confirmaciones y cierres de sesiones ya asignadas deben conservar una reserva de capacidad. Este control interno es una protección adicional; no sustituye los límites reales de Cloudflare.

## Autenticación

El Worker verificará criptográficamente los Firebase ID tokens:
- algoritmo RS256;
- firma con las claves públicas oficiales de Firebase Authentication;
- aud igual al proyecto raids-pogo;
- iss igual a https://securetoken.google.com/raids-pogo;
- sub no vacío;
- exp, iat y auth_time válidos.

El UID se obtendrá del token verificado, nunca de un UID enviado libremente por Android. Las claves públicas se almacenarán en caché según sus cabeceras de vigencia.

## Antes de activar producción

- Pruebas de concurrencia con varios anfitriones y participantes.
- Pruebas de idempotencia, reconexión y tokens vencidos.
- Pruebas de los límites de 60 y 120 segundos.
- Pruebas de prioridad tras el vencimiento del anfitrión.
- Pruebas de presupuesto de CPU, filas SQLite y mensajes.
- Reglas de Firebase revisadas para asegurar que los clientes no puedan alterar colas ni sesiones.
- Integración controlada con la creación/cierre de salas Firestore.
- Despliegue de prueba separado de la APK Release.

## Importante

No introducir credenciales de Cloudflare, claves privadas ni secretos de Firebase en el repositorio. Los secretos de despliegue deben configurarse en el panel de Cloudflare o en los secretos de GitHub Actions.
