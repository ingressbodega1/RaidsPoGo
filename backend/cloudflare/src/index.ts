import { DurableObject } from "cloudflare:workers";

interface Env {
  QUEUE_COORDINATOR: DurableObjectNamespace<QueueCoordinator>;
  FIREBASE_PROJECT_ID: string;
  FIREBASE_CLIENT_EMAIL?: string;
  FIREBASE_PRIVATE_KEY?: string;
}

interface FirebaseJwk extends JsonWebKey {
  kid?: string;
}

interface FirebaseClaims {
  sub: string;
  aud: string;
  iss: string;
  exp: number;
  iat: number;
  auth_time: number;
}

interface TicketRow {
  [key: string]: string | number | ArrayBuffer | null;
  id: string;
  uid: string;
  boss_id: string;
  kind: "TRAINER" | "HOST";
  requested_count: number;
  status: string;
  seq: number;
  session_id: string | null;
  location_lat: number | null;
  location_lon: number | null;
  location_city: string | null;
  location_country: string | null;
}

interface SessionRow {
  [key: string]: string | number | ArrayBuffer | null;
  id: string;
  boss_id: string;
  host_uid: string;
  host_ticket_id: string;
  requested_count: number;
  status: string;
  host_deadline: number;
  created_at: number;
  completed_at: number | null;
}

const MAX_BODY_BYTES = 4_096;
const MAX_BOSS_ID_LENGTH = 160;
const MAX_ACTIVE_TICKETS_PER_USER = 20;
const MAX_WEBSOCKETS_PER_USER = 2;
const TRAINER_CONFIRM_MS = 120_000;
const HOST_DEADLINE_MS = 180_000;
const RAID_AUTO_COMPLETE_MS = 5 * 60_000;
const HOST_QUEUE_MAX_MS = 45 * 60_000;
const MAX_DAILY_NEW_TICKETS = 10_000;
const MAX_DAILY_TRACKED_MUTATIONS = 19_000;
const MAX_DAILY_NEW_MUTATIONS = 12_000;
const HOST_NON_PARTICIPATION_REASONS = [
  "Límite de pases remotos alcanzado",
  "No envío invitación al anfitrión",
  "No entró a la incursión",
  "Nickname incorrecto",
] as const;
const PARTICIPANT_NON_ENTRY_REASONS = [
  "Jefe de incursión incorrecto",
  "Sala llena de jugadores remotos",
  "No recibió invitación de unión a la incursión",
  "Límite diario de incursiones remotas alcanzado",
] as const;

let cachedKeys: { expiresAt: number; keys: FirebaseJwk[] } | null = null;
let cachedFcmAccessToken: { token: string; expiresAt: number } | null = null;
const trainerProfileCache = new Map<string, number>();

function base64UrlEncode(value: string): string {
  return btoa(value).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}

async function firebaseMessagingAccessToken(env: Env): Promise<string | null> {
  if (!env.FIREBASE_CLIENT_EMAIL || !env.FIREBASE_PRIVATE_KEY) return null;
  const now = Math.floor(Date.now() / 1000);
  if (cachedFcmAccessToken && cachedFcmAccessToken.expiresAt > now + 60) {
    return cachedFcmAccessToken.token;
  }
  const pem = env.FIREBASE_PRIVATE_KEY.replace(/\\n/g, "\n").replace(/\r/g, "");
  const encoded = pem.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const keyBytes = Uint8Array.from(atob(encoded), (character) => character.charCodeAt(0));
  const key = await crypto.subtle.importKey(
    "pkcs8",
    keyBytes.buffer as ArrayBuffer,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const header = base64UrlEncode(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = base64UrlEncode(JSON.stringify({
    iss: env.FIREBASE_CLIENT_EMAIL,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }));
  const unsigned = header + "." + claims;
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(unsigned),
  );
  const signatureBytes = new Uint8Array(signature);
  let binary = "";
  for (const byte of signatureBytes) binary += String.fromCharCode(byte);
  const assertion = unsigned + "." + btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  if (!response.ok) throw new Error("Firebase OAuth rechazó la credencial de notificaciones.");
  const result = await response.json() as { access_token?: string; expires_in?: number };
  if (!result.access_token) throw new Error("Firebase no devolvió un token para notificaciones.");
  cachedFcmAccessToken = {
    token: result.access_token,
    expiresAt: now + Math.max(60, result.expires_in ?? 3600),
  };
  return result.access_token;
}

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}

function base64UrlToBytes(value: string): Uint8Array {
  const normalized = value.replace(/-/g, "+").replace(/_/g, "/");
  const padded = normalized + "=".repeat((4 - normalized.length % 4) % 4);
  const binary = atob(padded);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

function decodeJsonPart<T>(value: string): T {
  return JSON.parse(new TextDecoder().decode(base64UrlToBytes(value))) as T;
}

async function firebasePublicKeys(): Promise<FirebaseJwk[]> {
  const now = Date.now();
  if (cachedKeys && cachedKeys.expiresAt > now) return cachedKeys.keys;

  const response = await fetch(
    "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com",
    { cf: { cacheTtl: 3_600, cacheEverything: true } },
  );
  if (!response.ok) throw new Error("No fue posible consultar las claves de Firebase.");
  const payload = (await response.json()) as { keys?: FirebaseJwk[] };
  if (!Array.isArray(payload.keys) || payload.keys.length === 0) {
    throw new Error("Firebase no devolvió claves públicas válidas.");
  }

  const cacheControl = response.headers.get("cache-control") ?? "";
  const maxAge = Number(cacheControl.match(/max-age=(\d+)/)?.[1] ?? 3600);
  cachedKeys = { keys: payload.keys, expiresAt: now + Math.min(maxAge, 21_600) * 1000 };
  return payload.keys;
}

async function verifyFirebaseToken(token: string, projectId: string): Promise<{ uid: string; exp: number }> {
  const parts = token.split(".");
  if (parts.length !== 3) throw new Error("Token de sesión inválido.");

  const header = decodeJsonPart<{ alg?: string; kid?: string }>(parts[0]);
  const claims = decodeJsonPart<FirebaseClaims>(parts[1]);
  if (header.alg !== "RS256" || !header.kid) throw new Error("Firma de sesión no admitida.");

  const now = Math.floor(Date.now() / 1000);
  if (
    claims.aud !== projectId ||
    claims.iss !== `https://securetoken.google.com/${projectId}` ||
    typeof claims.sub !== "string" ||
    claims.sub.length === 0 ||
    claims.sub.length > 128 ||
    !Number.isFinite(claims.exp) ||
    !Number.isFinite(claims.iat) ||
    !Number.isFinite(claims.auth_time) ||
    claims.exp <= now ||
    claims.iat > now ||
    claims.auth_time > now
  ) {
    throw new Error("La sesión de Firebase no es válida o ha vencido.");
  }

  const jwk = (await firebasePublicKeys()).find((key) => key.kid === header.kid);
  if (!jwk) {
    cachedKeys = null;
    const refreshed = await firebasePublicKeys();
    const retryKey = refreshed.find((key) => key.kid === header.kid);
    if (!retryKey) throw new Error("No se reconoce la clave de firma de Firebase.");
    return { uid: await verifySignature(token, retryKey, claims.sub), exp: claims.exp };
  }
  return { uid: await verifySignature(token, jwk, claims.sub), exp: claims.exp };
}

async function verifySignature(token: string, jwk: FirebaseJwk, uid: string): Promise<string> {
  const key = await crypto.subtle.importKey(
    "jwk",
    jwk,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"],
  );
  const parts = token.split(".");
  const valid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5",
    key,
    base64UrlToBytes(parts[2]),
    new TextEncoder().encode(`${parts[0]}.${parts[1]}`),
  );
  if (!valid) throw new Error("La firma de Firebase no coincide.");
  return uid;
}

async function validateTrainerProfile(uid: string, token: string, projectId: string): Promise<void> {
  const cachedUntil = trainerProfileCache.get(uid) ?? 0;
  if (cachedUntil > Date.now()) return;
  const path = "https://firestore.googleapis.com/v1/projects/" + projectId + "/databases/(default)/documents/trainerProfiles/" + encodeURIComponent(uid);
  const response = await fetch(path, { headers: { authorization: "Bearer " + token }, cf: { cacheTtl: 0 } });
  if (!response.ok) throw new Error("Debes completar tu perfil de entrenador antes de entrar en una cola.");
  const document = await response.json() as { fields?: { nickname?: { stringValue?: string }; trainerCode?: { stringValue?: string } } };
  const nickname = document.fields?.nickname?.stringValue ?? "";
  const trainerCode = document.fields?.trainerCode?.stringValue ?? "";
  if (nickname.trim().length < 1 || nickname.trim().length > 15 || !/^[0-9]{12}$/.test(trainerCode)) {
    throw new Error("Completa tu Nickname y Código de Entrenador de 12 dígitos en Perfil.");
  }
  if (trainerProfileCache.size >= 500) trainerProfileCache.delete(trainerProfileCache.keys().next().value as string);
  trainerProfileCache.set(uid, Date.now() + 5 * 60_000);
}
function readBearer(request: Request): string {
  const value = request.headers.get("authorization") ?? "";
  if (!value.startsWith("Bearer ")) throw new Error("Falta el token de sesión.");
  return value.slice(7).trim();
}

function validBossId(value: unknown): value is string {
  return typeof value === "string" &&
    value.length > 0 &&
    value.length <= MAX_BOSS_ID_LENGTH &&
    value.trim() === value &&
    !/[\u0000-\u001F\u007F]/.test(value);
}

function maxAdditionalParticipantsForBossId(bossId: string): number {
  const parts = bossId.split(":");
  if (parts.length === 3 && parts[0] === "pokebattler") {
    const tier = parts[1];
    const pokemon = parts[2];
    if (pokemon.endsWith("_GIGANTAMAX")) return 20;
    if (tier.includes("_MAX") && !tier.endsWith("_FUTURE") && !tier.endsWith("_LEGACY")) {
      return 3;
    }
  }
  return 10;
}

async function readBody(request: Request): Promise<Record<string, unknown>> {
  const declaredLength = Number(request.headers.get("content-length") ?? 0);
  if (declaredLength > MAX_BODY_BYTES) {
    throw new Error("La solicitud supera el tamaño permitido.");
  }
  const reader = request.body?.getReader();
  if (!reader) throw new Error("La solicitud no contiene datos.");
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;
  for (;;) {
    const part = await reader.read();
    if (part.done) break;
    totalBytes += part.value.byteLength;
    if (totalBytes > MAX_BODY_BYTES) {
      await reader.cancel();
      throw new Error("La solicitud supera el tamaño permitido.");
    }
    chunks.push(part.value);
  }
  const bytes = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  const value: unknown = JSON.parse(new TextDecoder().decode(bytes));
  if (typeof value !== "object" || value === null || Array.isArray(value)) {
    throw new Error("El cuerpo de la solicitud no es válido.");
  }
  return value as Record<string, unknown>;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (url.pathname === "/health" && request.method === "GET") {
      return json({ ok: true, service: "raidspogo-queue", version: "0.1.0" });
    }

    if (!["/api/queue", "/api/queue/ws"].includes(url.pathname)) {
      return json({ error: "Ruta no encontrada." }, 404);
    }

    let uid: string;
    let tokenExpiry: number;
    const token = (() => { try { return readBearer(request); } catch { return ""; } })();
    try {
      if (!token) throw new Error("Missing token");
      const identity = await verifyFirebaseToken(token, env.FIREBASE_PROJECT_ID);
      uid = identity.uid;
      tokenExpiry = identity.exp;
    } catch {
      return json({ error: "Autenticación requerida o sesión vencida." }, 401);
    }

    if (request.method === "POST" && url.pathname === "/api/queue") {
      try {
        const body = await readBody(request.clone());
        if (body.action === "join" || body.action === "host") {
          await validateTrainerProfile(uid, token, env.FIREBASE_PROJECT_ID);
        }
      } catch (error) {
        const message = error instanceof Error ? error.message : "No fue posible validar el perfil.";
        return json({ error: message }, 403);
      }
    }

    const id = env.QUEUE_COORDINATOR.idFromName("global-queues-v1");
    const stub = env.QUEUE_COORDINATOR.get(id);
    const headers = new Headers(request.headers);
    headers.set("x-authenticated-uid", uid);
    headers.set("x-authenticated-exp", String(tokenExpiry));
    headers.delete("authorization");
    return stub.fetch(new Request(request, { headers }));
  },
};

export class QueueCoordinator extends DurableObject<Env> {
  private readonly pushEnv: Env;
  private readonly pendingStatusUids = new Set<string>();
  private readonly pendingBossIds = new Set<string>();

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.pushEnv = env;
    this.ctx.storage.sql.exec(`
      CREATE TABLE IF NOT EXISTS tickets (
        id TEXT PRIMARY KEY,
        uid TEXT NOT NULL,
        boss_id TEXT NOT NULL,
        kind TEXT NOT NULL CHECK(kind IN ('TRAINER','HOST')),
        requested_count INTEGER NOT NULL DEFAULT 0,
        weather TEXT NOT NULL DEFAULT 'SIN_CLIMA',
        gym_team TEXT NOT NULL DEFAULT 'NEUTRAL',
        status TEXT NOT NULL,
        seq INTEGER NOT NULL,
        session_id TEXT,
        location_lat REAL,
        location_lon REAL,
        location_city TEXT,
        location_country TEXT,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_tickets_match
        ON tickets(boss_id, kind, status, seq);
      CREATE INDEX IF NOT EXISTS idx_tickets_user
        ON tickets(uid, status);
      CREATE TABLE IF NOT EXISTS raid_sessions (
        id TEXT PRIMARY KEY,
        boss_id TEXT NOT NULL,
        host_uid TEXT NOT NULL,
        host_ticket_id TEXT NOT NULL,
        requested_count INTEGER NOT NULL,
        status TEXT NOT NULL,
        created_at INTEGER NOT NULL,
        host_deadline INTEGER NOT NULL,
        closed_at INTEGER
      );
      CREATE INDEX IF NOT EXISTS idx_sessions_deadline
        ON raid_sessions(status, host_deadline);
      CREATE TABLE IF NOT EXISTS session_members (
        session_id TEXT NOT NULL,
        ticket_id TEXT NOT NULL,
        uid TEXT NOT NULL,
        confirm_deadline INTEGER NOT NULL,
        confirmed_at INTEGER,
        status TEXT NOT NULL,
        PRIMARY KEY(session_id, uid)
      );
      CREATE TABLE IF NOT EXISTS push_tokens (
        uid TEXT NOT NULL,
        token TEXT NOT NULL,
        updated_at INTEGER NOT NULL,
        PRIMARY KEY(uid, token)
      );
      CREATE TABLE IF NOT EXISTS pending_push_notifications (
        id TEXT PRIMARY KEY,
        host_uid TEXT NOT NULL,
        recipient_uid TEXT,
        boss_id TEXT NOT NULL,
        session_id TEXT NOT NULL,
        notification_type TEXT NOT NULL DEFAULT 'participant_joined',
        title TEXT NOT NULL DEFAULT 'Nuevo participante en tu sala',
        body TEXT NOT NULL DEFAULT 'Un entrenador se ha unido a tu sala. Revisa la lista de participantes.',
        created_at INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_pending_push_host
        ON pending_push_notifications(host_uid, created_at);
      CREATE INDEX IF NOT EXISTS idx_push_tokens_uid ON push_tokens(uid, updated_at);
      CREATE INDEX IF NOT EXISTS idx_members_deadline
        ON session_members(status, confirm_deadline);
      CREATE INDEX IF NOT EXISTS idx_members_ticket
        ON session_members(ticket_id, uid, status);
      CREATE TABLE IF NOT EXISTS host_participant_reviews (
        session_id TEXT NOT NULL,
        participant_uid TEXT NOT NULL,
        host_uid TEXT NOT NULL,
        participated INTEGER NOT NULL CHECK(participated IN (0,1)),
        reason TEXT,
        created_at INTEGER NOT NULL,
        PRIMARY KEY(session_id, participant_uid)
      );
      CREATE TABLE IF NOT EXISTS participant_host_reviews (
        session_id TEXT NOT NULL,
        participant_uid TEXT NOT NULL,
        host_uid TEXT NOT NULL,
        entered INTEGER NOT NULL CHECK(entered IN (0,1)),
        reason TEXT,
        rating INTEGER NOT NULL CHECK(rating BETWEEN 1 AND 10),
        created_at INTEGER NOT NULL,
        PRIMARY KEY(session_id, participant_uid)
      );
      CREATE TABLE IF NOT EXISTS evaluation_discrepancies (
        session_id TEXT NOT NULL,
        participant_uid TEXT NOT NULL,
        host_participated INTEGER NOT NULL,
        participant_entered INTEGER NOT NULL,
        detected_at INTEGER NOT NULL,
        PRIMARY KEY(session_id, participant_uid)
      );

      CREATE TABLE IF NOT EXISTS daily_usage (
        day TEXT PRIMARY KEY,
        new_tickets INTEGER NOT NULL DEFAULT 0,
        tracked_mutations INTEGER NOT NULL DEFAULT 0
      );
      CREATE TRIGGER IF NOT EXISTS count_ticket_insert AFTER INSERT ON tickets BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_ticket_update AFTER UPDATE ON tickets BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_ticket_delete AFTER DELETE ON tickets BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_session_insert AFTER INSERT ON raid_sessions BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_session_update AFTER UPDATE ON raid_sessions BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_member_insert AFTER INSERT ON session_members BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_member_update AFTER UPDATE ON session_members BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_member_delete AFTER DELETE ON session_members BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
    `);
    try { this.ctx.storage.sql.exec("ALTER TABLE pending_push_notifications ADD COLUMN recipient_uid TEXT"); } catch { /* columna existente */ }
    try { this.ctx.storage.sql.exec("ALTER TABLE pending_push_notifications ADD COLUMN notification_type TEXT NOT NULL DEFAULT 'participant_joined'"); } catch { /* columna existente */ }
    try { this.ctx.storage.sql.exec("ALTER TABLE pending_push_notifications ADD COLUMN title TEXT NOT NULL DEFAULT 'Nuevo participante en tu sala'"); } catch { /* columna existente */ }
    try { this.ctx.storage.sql.exec("ALTER TABLE pending_push_notifications ADD COLUMN body TEXT NOT NULL DEFAULT 'Un entrenador se ha unido a tu sala. Revisa la lista de participantes.'"); } catch { /* columna existente */ }
    this.ctx.storage.sql.exec("UPDATE pending_push_notifications SET recipient_uid=host_uid WHERE recipient_uid IS NULL");
    this.ctx.storage.sql.exec("CREATE INDEX IF NOT EXISTS idx_pending_push_recipient ON pending_push_notifications(recipient_uid, created_at)");
    try { this.ctx.storage.sql.exec("ALTER TABLE tickets ADD COLUMN weather TEXT NOT NULL DEFAULT 'SIN_CLIMA'"); } catch { /* columna existente */ }
    try { this.ctx.storage.sql.exec("ALTER TABLE tickets ADD COLUMN gym_team TEXT NOT NULL DEFAULT 'NEUTRAL'"); } catch { /* columna existente */ }
    try { this.ctx.storage.sql.exec("ALTER TABLE tickets ADD COLUMN location_lat REAL"); } catch { /* columna existente */ }
    try { this.ctx.storage.sql.exec("ALTER TABLE tickets ADD COLUMN location_lon REAL"); } catch { /* columna existente */ }
    try { this.ctx.storage.sql.exec("ALTER TABLE tickets ADD COLUMN location_city TEXT"); } catch { /* columna existente */ }
    try { this.ctx.storage.sql.exec("ALTER TABLE tickets ADD COLUMN location_country TEXT"); } catch { /* columna existente */ }
    try {
      this.ctx.storage.sql.exec("ALTER TABLE raid_sessions ADD COLUMN completed_at INTEGER");
    } catch {
      // La columna ya existe en instalaciones que ejecutaron esta migración.
    }
    this.ctx.storage.sql.exec(`
      CREATE TRIGGER IF NOT EXISTS count_host_review_insert AFTER INSERT ON host_participant_reviews BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_participant_review_insert AFTER INSERT ON participant_host_reviews BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
      CREATE TRIGGER IF NOT EXISTS count_discrepancy_insert AFTER INSERT ON evaluation_discrepancies BEGIN
        INSERT INTO daily_usage(day,new_tickets,tracked_mutations)
        VALUES(strftime('%Y-%m-%d','now'),0,1)
        ON CONFLICT(day) DO UPDATE SET tracked_mutations=tracked_mutations+1;
      END;
    `);
  }

  async fetch(request: Request): Promise<Response> {
    const uid = request.headers.get("x-authenticated-uid");
    if (!uid) return json({ error: "No autorizado." }, 401);

    const url = new URL(request.url);
    if (!["/api/queue", "/api/queue/ws"].includes(url.pathname)) {
      return json({ error: "Ruta no encontrada." }, 404);
    }
    const expiredAtRequest = await this.processDueEvents(Date.now());
    await this.dispatchPendingPushNotifications();
    if (url.pathname.endsWith("/ws")) {
      if (expiredAtRequest) {
        await this.scheduleNextAlarm();
        this.broadcastSnapshot(true, true);
      }
      return this.openWebSocket(request, uid);
    }
    if (request.method === "GET") {
      if (expiredAtRequest) {
        await this.scheduleNextAlarm();
        this.broadcastSnapshot(true, true);
      }
      return json(this.snapshot());
    }

    if (request.method !== "POST") return json({ error: "Método no permitido." }, 405);

    let body: Record<string, unknown>;
    try {
      body = await readBody(request);
    } catch (error) {
      return json({ error: error instanceof Error ? error.message : "Datos inválidos." }, 400);
    }

    try {
      let result: unknown;
      let countsChanged = false;
      switch (body.action) {
        case "join":
          if (!validBossId(body.bossId)) return json({ error: "Jefe Pokémon inválido." }, 400);
          result = this.join(uid, body.bossId);
          countsChanged = true;
          break;
        case "host":
          if (!validBossId(body.bossId)) return json({ error: "Jefe Pokémon inválido." }, 400);
          const maxParticipants = maxAdditionalParticipantsForBossId(body.bossId);
          if (!Number.isInteger(body.requiredParticipants) ||
              Number(body.requiredParticipants) < 1 || Number(body.requiredParticipants) > maxParticipants) {
            return json({
              error: `Esta sala admite entre 1 y ${maxParticipants} participantes adicionales al anfitrión.`,
            }, 400);
          }
          const weather = typeof body.weather === "string" ? body.weather : "SOLEADO";
          const gymTeam = typeof body.gymTeam === "string" ? body.gymTeam : "NEUTRAL";
          const hasLatitude = typeof body.locationLatitude === "number" && Number.isFinite(body.locationLatitude);
          const hasLongitude = typeof body.locationLongitude === "number" && Number.isFinite(body.locationLongitude);
          const locationLatitude = hasLatitude ? Number(body.locationLatitude) : null;
          const locationLongitude = hasLongitude ? Number(body.locationLongitude) : null;
          const locationCity = typeof body.locationCity === "string" ? body.locationCity.trim() : "";
          const locationCountry = typeof body.locationCountry === "string" ? body.locationCountry.trim() : "";
          if (hasLatitude !== hasLongitude ||
              (hasLatitude && (locationLatitude! < -90 || locationLatitude! > 90 || locationLongitude! < -180 || locationLongitude! > 180)) ||
              (hasLatitude && (!locationCity || locationCity.length > 120 || !locationCountry || locationCountry.length > 120)) ||
              (!hasLatitude && (locationCity.length > 0 || locationCountry.length > 0))) {
            return json({ error: "La ubicación de la incursión no es válida." }, 400);
          }
          if (![ "SOLEADO","PARCIAL_NUBLADO","NUBLADO","LLUVIOSO","VIENTO","NIEVE","NIEBLA"].includes(weather)) {
            return json({ error: "Selecciona un clima válido." }, 400);
          }
          if (!["NEUTRAL","INSTINCT","VALOR","MYSTIC"].includes(gymTeam)) {
            return json({ error: "Selecciona un equipo de gimnasio válido." }, 400);
          }
          result = this.host(
            uid, body.bossId, Number(body.requiredParticipants), weather, gymTeam,
            locationLatitude, locationLongitude,
            locationCity || null, locationCountry || null,
          );
          countsChanged = true;
          break;
        case "registerPushToken":
          if (typeof body.token !== "string" || body.token.trim().length < 20 || body.token.length > 4096) {
            return json({ error: "Token de notificaciones inválido." }, 400);
          }
          result = this.registerPushToken(uid, body.token.trim());
          break;
        case "myStatus":
          result = this.myStatus(uid);
          break;
        case "confirmFriendRequest":
          if (typeof body.ticketId !== "string") return json({ error: "Solicitud inválida." }, 400);
          result = this.confirm(uid, body.ticketId);
          countsChanged = true;
          break;
        case "invitationSent":
          if (typeof body.sessionId !== "string") return json({ error: "Sala inválida." }, 400);
          result = this.closeByHost(uid, body.sessionId);
          countsChanged = true;
          break;
        case "cancelRoom":
          if (typeof body.sessionId !== "string") return json({ error: "Sala inválida." }, 400);
          result = this.cancelRoom(uid, body.sessionId);
          countsChanged = true;
          break;
        case "completeRaid":
          if (typeof body.sessionId !== "string") return json({ error: "Sala inválida." }, 400);
          result = this.completeRaid(uid, body.sessionId);
          break;
        case "evaluateParticipant":
          if (typeof body.sessionId !== "string" || typeof body.participantUid !== "string" ||
              typeof body.participated !== "boolean") return json({ error: "Evaluación del participante inválida." }, 400);
          if (body.reason !== undefined && body.reason !== null && typeof body.reason !== "string") {
            return json({ error: "Motivo inválido." }, 400);
          }
          result = this.evaluateParticipant(uid, body.sessionId, body.participantUid, body.participated, body.reason as string | null | undefined);
          break;
        case "evaluateHost":
          if (typeof body.sessionId !== "string" || typeof body.entered !== "boolean" ||
              !Number.isInteger(body.rating)) return json({ error: "Evaluación del anfitrión inválida." }, 400);
          if (body.reason !== undefined && body.reason !== null && typeof body.reason !== "string") {
            return json({ error: "Motivo inválido." }, 400);
          }
          result = this.evaluateHost(uid, body.sessionId, body.entered, body.reason as string | null | undefined, Number(body.rating));
          break;
        case "leave":
          if (typeof body.ticketId !== "string") return json({ error: "Solicitud inválida." }, 400);
          result = this.leave(uid, body.ticketId);
          countsChanged = true;
          break;
        default:
          return json({ error: "Acción no reconocida." }, 400);
      }
      const duplicate = typeof result === "object" && result !== null &&
        "duplicate" in result && (result as { duplicate?: boolean }).duplicate === true;
      if ((body.action !== "myStatus" && !duplicate) || expiredAtRequest) {
        await this.scheduleNextAlarm();
        this.broadcastSnapshot(
          countsChanged || expiredAtRequest,
          countsChanged || (body.action === "completeRaid" && !duplicate),
        );
      }
      await this.dispatchPendingPushNotifications();
      return json(result);
    } catch (error) {
      if (expiredAtRequest) {
        await this.scheduleNextAlarm();
        this.broadcastSnapshot(true, true);
      }
      const message = error instanceof Error ? error.message : "No fue posible procesar la solicitud.";
      const status = message.includes("límite") ? 429 : 409;
      return json({ error: message }, status);
    }
  }

  private registerPushToken(uid: string, token: string): unknown {
    const now = Date.now();
    this.ctx.storage.sql.exec(
      "INSERT INTO push_tokens(uid,token,updated_at) VALUES(?,?,?) ON CONFLICT(uid,token) DO UPDATE SET updated_at=excluded.updated_at",
      uid, token, now,
    );
    this.ctx.storage.sql.exec(
      "DELETE FROM push_tokens WHERE uid=? AND token NOT IN (SELECT token FROM push_tokens WHERE uid=? ORDER BY updated_at DESC LIMIT 5)",
      uid, uid,
    );
    return { registered: true };
  }

  private enqueuePushNotification(hostUid: string, recipientUid: string, bossId: string, sessionId: string, type: string, title: string, body: string): void {
    this.ctx.storage.sql.exec(
      "INSERT OR IGNORE INTO pending_push_notifications(id,host_uid,recipient_uid,boss_id,session_id,notification_type,title,body,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
      crypto.randomUUID(), hostUid, recipientUid, bossId, sessionId, type, title, body, Date.now(),
    );
  }

  private async dispatchPendingPushNotifications(): Promise<void> {
    if (!this.pushEnv.FIREBASE_CLIENT_EMAIL || !this.pushEnv.FIREBASE_PRIVATE_KEY) {
      console.error("FCM no configurado: faltan FIREBASE_CLIENT_EMAIL o FIREBASE_PRIVATE_KEY.");
      return;
    }

    const notifications = this.ctx.storage.sql.exec<{
      id: string; host_uid: string; recipient_uid: string; boss_id: string; session_id: string;
      notification_type: string; title: string; body: string;
    }>(
      "SELECT id,host_uid,COALESCE(recipient_uid,host_uid) AS recipient_uid,boss_id,session_id,notification_type,title,body FROM pending_push_notifications ORDER BY created_at ASC LIMIT 50",
    ).toArray();
    if (notifications.length === 0) return;

    let accessToken: string | null;
    try {
      accessToken = await firebaseMessagingAccessToken(this.pushEnv);
    } catch (error) {
      console.error("No se pudo obtener el token OAuth de Firebase Messaging:", error);
      return;
    }
    if (!accessToken) {
      console.error("Firebase no entregó un token OAuth; revisa FIREBASE_CLIENT_EMAIL y FIREBASE_PRIVATE_KEY.");
      return;
    }

    for (const notification of notifications) {
      const devices = this.ctx.storage.sql.exec<{ token: string }>(
        "SELECT token FROM push_tokens WHERE uid=? ORDER BY updated_at DESC LIMIT 5",
        notification.recipient_uid,
      ).toArray();
      if (devices.length === 0) {
        console.warn("Aviso FCM pendiente: el destinatario todavía no tiene tokens registrados.");
        continue;
      }

      let delivered = false;
      for (const device of devices) {
        try {
          const response = await fetch(
            "https://fcm.googleapis.com/v1/projects/" + encodeURIComponent(this.pushEnv.FIREBASE_PROJECT_ID) + "/messages:send",
            {
              method: "POST",
              headers: {
                authorization: "Bearer " + accessToken,
                "content-type": "application/json",
              },
              body: JSON.stringify({
                message: {
                  token: device.token,
                  notification: {
                    title: notification.title,
                    body: notification.body,
                  },
                  data: {
                    type: notification.notification_type,
                    sessionId: notification.session_id,
                    bossId: notification.boss_id,
                  },
                  android: {
                    priority: "high",
                    notification: {
                      channel_id: "raid_room_activity_v2",
                      sound: "default",
                    },
                  },
                },
              }),
            },
          );

          if (response.ok) {
            delivered = true;
          } else {
            const detail = (await response.text()).slice(0, 1000);
            console.error("FCM rechazó una notificación. HTTP", response.status, detail);
            if (response.status === 404 || response.status === 410) {
              this.ctx.storage.sql.exec(
                "DELETE FROM push_tokens WHERE uid=? AND token=?",
                notification.recipient_uid, device.token,
              );
            }
          }
        } catch (error) {
          console.error("Error de red enviando notificación FCM:", error);
        }
      }

      if (delivered) {
        this.ctx.storage.sql.exec(
          "DELETE FROM pending_push_notifications WHERE id=?",
          notification.id,
        );
      }
    }
  }

  private myStatus(uid: string): unknown {
    return this.getUserStatus(uid);
  }

  private getUserStatus(uid: string): unknown {
    const tickets = this.ctx.storage.sql.exec<TicketRow>(
      "SELECT * FROM tickets WHERE uid=? ORDER BY updated_at DESC LIMIT 10",
      uid,
    ).toArray();

    return {
      tickets: tickets.map((ticket) => {
        if (!ticket.session_id) {
          return {
            ticketId: ticket.id,
            bossId: ticket.boss_id,
            kind: ticket.kind,
            status: ticket.status,
            requestedParticipants: ticket.requested_count,
            queuePosition: ticket.kind === "HOST" && ticket.status === "WAITING"
              ? this.ctx.storage.sql.exec<{ position: number }>(
                  "SELECT (SELECT COUNT(*) FROM raid_sessions s WHERE s.boss_id=? AND s.status='ACTIVE' AND (SELECT COUNT(*) FROM session_members m WHERE m.session_id=s.id AND m.status IN ('PENDING','CONFIRMED')) < s.requested_count) + (SELECT COUNT(*) FROM tickets h WHERE h.boss_id=? AND h.kind='HOST' AND h.status='WAITING' AND h.seq<=?) AS position",
                  ticket.boss_id, ticket.boss_id, ticket.seq,
                ).one().position
              : null,
            hostQueueDeadline: ticket.kind === "HOST" ? Number(ticket.created_at) + HOST_QUEUE_MAX_MS : null,
          };
        }

        if (ticket.kind === "HOST") {
          const session = this.ctx.storage.sql.exec<SessionRow>(
            "SELECT * FROM raid_sessions WHERE id=? AND host_uid=?",
            ticket.session_id, uid,
          ).toArray()[0];
          if (!session) return { ticketId: ticket.id, bossId: ticket.boss_id, kind: ticket.kind, status: ticket.status };
          const participants = this.ctx.storage.sql.exec<{
            ticket_id: string; uid: string; status: string; confirm_deadline: number;
          }>(
            "SELECT m.ticket_id,m.uid,m.status,m.confirm_deadline FROM session_members m JOIN tickets t ON t.id=m.ticket_id WHERE m.session_id=? AND m.status IN ('PENDING','CONFIRMED','CLOSED') ORDER BY t.seq ASC",
            session.id,
          ).toArray().map((participant) => {
            const evaluation = this.ctx.storage.sql.exec<{ participated: number; reason: string | null }>(
              "SELECT participated,reason FROM host_participant_reviews WHERE session_id=? AND participant_uid=?",
              session.id, participant.uid,
            ).toArray()[0];
            const participantEvaluation = this.ctx.storage.sql.exec<{ entered: number }>(
              "SELECT entered FROM participant_host_reviews WHERE session_id=? AND participant_uid=?",
              session.id, participant.uid,
            ).toArray()[0];
            const discrepancy = this.ctx.storage.sql.exec<{ participant_uid: string }>(
              "SELECT participant_uid FROM evaluation_discrepancies WHERE session_id=? AND participant_uid=?",
              session.id, participant.uid,
            ).toArray()[0];
            return {
              ...participant,
              hostEvaluation: evaluation ? {
                participated: evaluation.participated === 1,
                reason: evaluation.reason,
              } : null,
              participantEntered: participantEvaluation ? participantEvaluation.entered === 1 : null,
              hasDiscrepancy: Boolean(discrepancy),
            };
          });
          return {
            ticketId: ticket.id,
            bossId: ticket.boss_id,
            kind: ticket.kind,
            status: ticket.status,
            sessionId: session.id,
            sessionStatus: session.status,
            hostDeadline: session.host_deadline,
            hostQueueDeadline: session.created_at + HOST_QUEUE_MAX_MS,
            queuePosition: session.status === "ACTIVE"
              ? this.ctx.storage.sql.exec<{ position: number }>(
                  "SELECT COUNT(*) AS position FROM raid_sessions s JOIN tickets h ON h.id=s.host_ticket_id WHERE s.boss_id=? AND s.status='ACTIVE' AND (SELECT COUNT(*) FROM session_members m WHERE m.session_id=s.id AND m.status IN ('PENDING','CONFIRMED')) < s.requested_count AND h.seq<=(SELECT seq FROM tickets WHERE id=?)",
                  session.boss_id, session.host_ticket_id,
                ).one().position || null
              : null,
            requestedParticipants: session.requested_count,
            weather: ticket.weather ?? "SIN_CLIMA",
            gymTeam: ticket.gym_team ?? "NEUTRAL",
            locationLatitude: ticket.location_lat ?? null,
            locationLongitude: ticket.location_lon ?? null,
            locationCity: ticket.location_city ?? null,
            locationCountry: ticket.location_country ?? null,
            participants,
          };
        }

        const session = this.ctx.storage.sql.exec<SessionRow>(
          "SELECT * FROM raid_sessions WHERE id=?",
          ticket.session_id,
        ).toArray()[0];
        const hostLocation = session ? this.ctx.storage.sql.exec<{
          location_lat: number | null;
          location_lon: number | null;
          location_city: string | null;
          location_country: string | null;
        }>(
          "SELECT location_lat,location_lon,location_city,location_country FROM tickets WHERE id=?",
          session.host_ticket_id,
        ).toArray()[0] : null;
        const member = this.ctx.storage.sql.exec<{
          status: string; confirm_deadline: number;
        }>(
          "SELECT status,confirm_deadline FROM session_members WHERE session_id=? AND ticket_id=? AND uid=?",
          ticket.session_id, ticket.id, uid,
        ).toArray()[0];
        return {
          ticketId: ticket.id,
          bossId: ticket.boss_id,
          kind: ticket.kind,
          status: ticket.status,
          sessionId: ticket.session_id,
          sessionStatus: session?.status ?? "UNKNOWN",
          hostUid: session?.host_uid ?? null,
          hostDeadline: session?.host_deadline ?? null,
          hostQueueDeadline: session ? session.created_at + HOST_QUEUE_MAX_MS : null,
          weather: session ? this.ctx.storage.sql.exec<{ weather: string }>(
            "SELECT weather FROM tickets WHERE id=?",
            session.host_ticket_id,
          ).one().weather : "SIN_CLIMA",
          gymTeam: session ? this.ctx.storage.sql.exec<{ gym_team: string }>(
            "SELECT gym_team FROM tickets WHERE id=?",
            session.host_ticket_id,
          ).one().gym_team : "NEUTRAL",
          locationLatitude: hostLocation?.location_lat ?? null,
          locationLongitude: hostLocation?.location_lon ?? null,
          locationCity: hostLocation?.location_city ?? null,
          locationCountry: hostLocation?.location_country ?? null,
          confirmationStatus: member?.status ?? "UNKNOWN",
          confirmDeadline: member?.confirm_deadline ?? null,
          participantReviewSubmitted: Boolean(this.ctx.storage.sql.exec<{ session_id: string }>(
            "SELECT session_id FROM participant_host_reviews WHERE session_id=? AND participant_uid=?",
            ticket.session_id, uid,
          ).toArray()[0]),
        };
      }),
    };
  }

  private requireNoPendingEvaluations(uid: string): void {
    const pendingHostReviews = this.ctx.storage.sql.exec<{ count: number }>(
      `SELECT COUNT(*) AS count
       FROM session_members m
       JOIN raid_sessions s ON s.id=m.session_id
       WHERE s.host_uid=? AND s.status='COMPLETED'
         AND NOT EXISTS (
           SELECT 1 FROM host_participant_reviews r
           WHERE r.session_id=m.session_id AND r.participant_uid=m.uid
         )`,
      uid,
    ).one().count;
    const pendingParticipantReviews = this.ctx.storage.sql.exec<{ count: number }>(
      `SELECT COUNT(*) AS count
       FROM session_members m
       JOIN raid_sessions s ON s.id=m.session_id
       WHERE m.uid=? AND s.status='COMPLETED'
         AND NOT EXISTS (
           SELECT 1 FROM participant_host_reviews r
           WHERE r.session_id=m.session_id AND r.participant_uid=m.uid
         )`,
      uid,
    ).one().count;
    if (pendingHostReviews > 0 || pendingParticipantReviews > 0) {
      throw new Error("Tienes evaluaciones pendientes de una incursión anterior. Complétalas antes de unirte o crear otra sala.");
    }
  }

  private join(uid: string, bossId: string): unknown {
    this.requireNoPendingEvaluations(uid);
    const existing = this.ctx.storage.sql.exec<TicketRow>(
      "SELECT * FROM tickets WHERE uid = ? AND boss_id = ? AND kind = 'TRAINER' AND status IN ('WAITING','PRIORITY','ASSIGNED','CLOSED') LIMIT 1",
      uid, bossId,
    ).toArray()[0];
    if (existing) return { ticketId: existing.id, status: existing.status, duplicate: true };

    const activeTicket = this.ctx.storage.sql.exec<{ id: string; boss_id: string; kind: string }>(
      "SELECT id,boss_id,kind FROM tickets WHERE uid=? AND status IN ('WAITING','PRIORITY','ASSIGNED','CLOSED') LIMIT 1",
      uid,
    ).toArray()[0];
    if (activeTicket) {
      throw new Error("Ya tienes una participación activa. Debes terminarla o abandonar la cola antes de unirte o crear otra sala.");
    }
    this.enforceUserTicketLimit(uid);
    this.enforceDailyMutationBudget(true);
    this.enforceDailyTicketLimit();

    const now = Date.now();
    const ticketId = crypto.randomUUID();
    this.ctx.storage.transactionSync(() => {
      this.incrementDailyTicketCount();
      this.ctx.storage.sql.exec(
        "INSERT INTO tickets (id,uid,boss_id,kind,requested_count,status,seq,created_at,updated_at) VALUES (?,?,?,'TRAINER',0,'WAITING',?,?,?)",
        ticketId, uid, bossId, this.nextSequence(), now, now,
      );
      this.matchBoss(bossId, now);
    });
    this.markStatus(uid);
    this.markBoss(bossId);
    const ticket = this.ticket(ticketId);
    return { ticketId, status: ticket?.status ?? "WAITING" };
  }

  private host(
    uid: string,
    bossId: string,
    requestedCount: number,
    weather: string,
    gymTeam: string,
    locationLatitude: number | null,
    locationLongitude: number | null,
    locationCity: string | null,
    locationCountry: string | null,
  ): unknown {
    this.requireNoPendingEvaluations(uid);
    const existing = this.ctx.storage.sql.exec<TicketRow>(
      "SELECT * FROM tickets WHERE uid = ? AND boss_id = ? AND kind = 'HOST' AND status IN ('WAITING','ASSIGNED') LIMIT 1",
      uid, bossId,
    ).toArray()[0];
    if (existing) return { ticketId: existing.id, status: existing.status, duplicate: true };

    const activeTicket = this.ctx.storage.sql.exec<{ id: string; boss_id: string; kind: string }>(
      "SELECT id,boss_id,kind FROM tickets WHERE uid=? AND status IN ('WAITING','PRIORITY','ASSIGNED','CLOSED') LIMIT 1",
      uid,
    ).toArray()[0];
    if (activeTicket) {
      throw new Error("Ya tienes una participación activa. Debes terminarla o abandonar la cola antes de unirte o crear otra sala.");
    }
    this.enforceUserTicketLimit(uid);
    this.enforceDailyMutationBudget(true);
    this.enforceDailyTicketLimit();
    const now = Date.now();
    const ticketId = crypto.randomUUID();
    this.ctx.storage.transactionSync(() => {
      this.incrementDailyTicketCount();
      this.ctx.storage.sql.exec(
        "INSERT INTO tickets (id,uid,boss_id,kind,requested_count,weather,gym_team,location_lat,location_lon,location_city,location_country,status,seq,created_at,updated_at) VALUES (?,?,?,'HOST',?,?,?,?,?,?,?, 'WAITING',?,?,?)",
        ticketId, uid, bossId, requestedCount, weather, gymTeam,
        locationLatitude, locationLongitude, locationCity, locationCountry,
        this.nextSequence(), now, now,
      );
      this.matchBoss(bossId, now);
    });
    this.markStatus(uid);
    this.markBoss(bossId);
    const ticket = this.ticket(ticketId);
    return { ticketId, status: ticket?.status ?? "WAITING" };
  }

  private matchBoss(bossId: string, now: number, excludedTicketId?: string): void {
    for (;;) {
      if (this.dailyTrackedMutations() >= MAX_DAILY_TRACKED_MUTATIONS - 6_000) return;
      const openSession = this.ctx.storage.sql.exec<SessionRow>(
        "SELECT s.* FROM raid_sessions s WHERE s.boss_id=? AND s.status='ACTIVE' AND (SELECT COUNT(*) FROM session_members m WHERE m.session_id=s.id AND m.status IN ('PENDING','CONFIRMED')) < s.requested_count ORDER BY s.created_at ASC LIMIT 1",
        bossId,
      ).toArray()[0];
      const host = openSession
        ? this.ctx.storage.sql.exec<TicketRow>("SELECT * FROM tickets WHERE id=?", openSession.host_ticket_id).toArray()[0]
        : this.ctx.storage.sql.exec<TicketRow>(
            "SELECT * FROM tickets WHERE boss_id=? AND kind='HOST' AND status='WAITING' ORDER BY seq ASC LIMIT 1",
            bossId,
          ).toArray()[0];
      if (!host) return;
      const assignedCount = openSession
        ? this.ctx.storage.sql.exec<{ count: number }>(
            "SELECT COUNT(*) AS count FROM session_members WHERE session_id=? AND status IN ('PENDING','CONFIRMED')",
            openSession.id,
          ).one().count
        : 0;
      const remaining = host.requested_count - assignedCount;
      if (remaining <= 0) return;
      const candidates = this.ctx.storage.sql.exec<TicketRow>(
        "SELECT * FROM tickets WHERE boss_id=? AND kind='TRAINER' AND status IN ('PRIORITY','WAITING') AND (? IS NULL OR id<>?) ORDER BY CASE status WHEN 'PRIORITY' THEN 0 ELSE 1 END,seq ASC LIMIT ?",
        bossId, excludedTicketId ?? null, excludedTicketId ?? null, remaining,
      ).toArray();
      if (candidates.length === 0) return;
      let sessionId = openSession?.id;
      if (!sessionId) {
        sessionId = crypto.randomUUID();
        this.ctx.storage.sql.exec(
          "INSERT INTO raid_sessions (id,boss_id,host_uid,host_ticket_id,requested_count,status,created_at,host_deadline) VALUES (?,?,?,?,?,'ACTIVE',?,0)",
          sessionId, bossId, host.uid, host.id, host.requested_count, host.created_at,
        );
        this.ctx.storage.sql.exec(
          "UPDATE tickets SET status='ASSIGNED',session_id=?,updated_at=? WHERE id=?",
          sessionId, now, host.id,
        );
      }
      if (openSession) {
        this.ctx.storage.sql.exec(
          "UPDATE raid_sessions SET host_deadline=0 WHERE id=? AND status='ACTIVE'",
          sessionId,
        );
      }
      this.markStatus(host.uid);
      for (const participant of candidates) {
        this.markStatus(participant.uid);
        this.ctx.storage.sql.exec(
          "UPDATE tickets SET status='ASSIGNED',session_id=?,updated_at=? WHERE id=?",
          sessionId, now, participant.id,
        );
        this.ctx.storage.sql.exec(
          "INSERT INTO session_members (session_id,ticket_id,uid,confirm_deadline,status) VALUES (?,?,?,?, 'PENDING')",
          sessionId, participant.id, participant.uid, now + TRAINER_CONFIRM_MS,
        );
        this.ctx.storage.sql.exec(
          "INSERT OR IGNORE INTO pending_push_notifications(id,host_uid,boss_id,session_id,created_at) VALUES(?,?,?,?,?)",
          crypto.randomUUID(), host.uid, bossId, sessionId, now,
        );
      }
      this.markBoss(bossId);
    }
  }

  private confirm(uid: string, ticketId: string): unknown {
    const member = this.ctx.storage.sql.exec<{ session_id: string; status: string; confirm_deadline: number; host_uid: string; requested_count: number; boss_id: string }>(
      "SELECT m.session_id,m.status,m.confirm_deadline,s.host_uid,s.requested_count,s.boss_id FROM session_members m JOIN raid_sessions s ON s.id=m.session_id WHERE m.ticket_id=? AND m.uid=? AND s.status='ACTIVE'",
      ticketId, uid,
    ).toArray()[0];
    if (!member) throw new Error("No existe una asignación activa para esta solicitud.");
    if (member.status === "CONFIRMED") return { status: "CONFIRMED", duplicate: true };
    const now = Date.now();
    if (member.status !== "PENDING" || member.confirm_deadline <= now) {
      throw new Error("El plazo de 120 segundos terminó. Debes volver a solicitar unirte.");
    }
    this.enforceDailyMutationBudget(false);
    let hostDeadline = 0;
    this.ctx.storage.transactionSync(() => {
      this.ctx.storage.sql.exec(
        "UPDATE session_members SET status='CONFIRMED',confirmed_at=? WHERE ticket_id=? AND uid=?",
        now, ticketId, uid,
      );
      const pending = this.ctx.storage.sql.exec<{ count: number }>(
        "SELECT COUNT(*) AS count FROM session_members WHERE session_id=? AND status='PENDING'",
        member.session_id,
      ).one().count;
      const assigned = this.ctx.storage.sql.exec<{ count: number }>(
        "SELECT COUNT(*) AS count FROM session_members WHERE session_id=? AND status IN ('PENDING','CONFIRMED')",
        member.session_id,
      ).one().count;
      // El plazo del anfitrión solo comienza cuando la sala está completa
      // y todos los participantes confirmaron el envío de su solicitud.
      hostDeadline = pending === 0 && assigned === member.requested_count
        ? now + HOST_DEADLINE_MS
        : 0;
      this.ctx.storage.sql.exec(
        "UPDATE raid_sessions SET host_deadline=? WHERE id=? AND status='ACTIVE'",
        hostDeadline, member.session_id,
      );
    });
    this.markStatus(uid);
    this.markStatus(member.host_uid);
    this.enqueuePushNotification(member.host_uid, member.host_uid, member.boss_id, member.session_id, "friend_request_sent", "Solicitud de amistad enviada", "Un participante ya envió su solicitud de amistad. Revisa la sala.");
    if (hostDeadline > 0) this.markBoss(member.boss_id);
    return {
      status: "CONFIRMED",
      sessionId: member.session_id,
      hostDeadline,
      waitingForOtherConfirmations: hostDeadline === 0,
    };
  }

  private cancelRoom(uid: string, sessionId: string): unknown {
    const session = this.ctx.storage.sql.exec<SessionRow>(
      "SELECT * FROM raid_sessions WHERE id=? AND host_uid=? AND status='ACTIVE'",
      sessionId, uid,
    ).toArray()[0];
    if (!session) throw new Error("La sala no está activa o no te pertenece.");
    this.enforceDailyMutationBudget(false);
    const members = this.ctx.storage.sql.exec<{ ticket_id: string; uid: string }>(
      "SELECT ticket_id,uid FROM session_members WHERE session_id=?",
      sessionId,
    ).toArray();
    const now = Date.now();
    this.ctx.storage.transactionSync(() => {
      this.ctx.storage.sql.exec(
        "UPDATE raid_sessions SET status='CANCELLED',closed_at=? WHERE id=? AND status='ACTIVE'",
        now, sessionId,
      );
      this.ctx.storage.sql.exec(
        "UPDATE tickets SET status='CANCELLED',session_id=NULL,updated_at=? WHERE id=?",
        now, session.host_ticket_id,
      );
      for (const member of members) {
        this.ctx.storage.sql.exec(
          "UPDATE tickets SET status='PRIORITY',session_id=NULL,updated_at=? WHERE id=?",
          now, member.ticket_id,
        );
        this.markStatus(member.uid);
      }
      this.ctx.storage.sql.exec("DELETE FROM session_members WHERE session_id=?", sessionId);
    });
    this.markStatus(uid);
    this.markBoss(session.boss_id);
    this.matchBoss(session.boss_id, now);
    return { status: "CANCELLED", sessionId, returnedToQueue: members.length };
  }

  private closeByHost(uid: string, sessionId: string): unknown {
    const session = this.ctx.storage.sql.exec<SessionRow>(
      "SELECT * FROM raid_sessions WHERE id=? AND host_uid=? AND status='ACTIVE'",
      sessionId, uid,
    ).toArray()[0];
    if (!session) throw new Error("La sala no está activa, el plazo terminó o no te pertenece.");
    if (session.host_deadline <= 0) {
      throw new Error("La sala debe estar completa y todos los participantes deben confirmar antes de enviar la invitación.");
    }
    this.enforceDailyMutationBudget(false);
    const participantUids = this.ctx.storage.sql.exec<{ uid: string }>(
      "SELECT uid FROM session_members WHERE session_id=? AND status='CONFIRMED'",
      sessionId,
    ).toArray();
    this.markStatus(uid);
    for (const participant of participantUids) this.markStatus(participant.uid);
    const now = Date.now();
    this.ctx.storage.sql.exec(
      "UPDATE raid_sessions SET status='CLOSED',closed_at=? WHERE id=?",
      now, sessionId,
    );
    this.ctx.storage.sql.exec(
      "UPDATE tickets SET status='CLOSED',updated_at=? WHERE id=?",
      now, session.host_ticket_id,
    );
    const pendingMembers = this.ctx.storage.sql.exec<{ ticket_id: string; uid: string }>(
      "SELECT ticket_id,uid FROM session_members WHERE session_id=? AND status='PENDING'",
      sessionId,
    ).toArray();
    for (const member of pendingMembers) {
      this.markStatus(member.uid);
      this.ctx.storage.sql.exec(
        "UPDATE tickets SET status='EXPIRED',session_id=NULL,updated_at=? WHERE id=? AND status='ASSIGNED'",
        now, member.ticket_id,
      );
    }
    this.ctx.storage.sql.exec(
      "UPDATE tickets SET status='CLOSED',updated_at=? WHERE id IN (SELECT ticket_id FROM session_members WHERE session_id=? AND status='CONFIRMED')",
      now, sessionId,
    );
    this.ctx.storage.sql.exec(
      "DELETE FROM session_members WHERE session_id=? AND status='PENDING'",
      sessionId,
    );
    this.ctx.storage.sql.exec(
      "UPDATE session_members SET status='CLOSED' WHERE session_id=? AND status='CONFIRMED'",
      sessionId,
    );
    for (const participant of participantUids) {
      this.enqueuePushNotification(uid, participant.uid, session.boss_id, sessionId, "raid_invitation_sent", "Invitación de incursión enviada", "El anfitrión ya envió las invitaciones para la incursión.");
    }
    return { status: "CLOSED", sessionId };
  }

  private completeRaid(uid: string, sessionId: string): unknown {
    const session = this.ctx.storage.sql.exec<SessionRow>(
      "SELECT * FROM raid_sessions WHERE id=? AND host_uid=?",
      sessionId, uid,
    ).toArray()[0];
    if (!session) throw new Error("La sala no existe o no te pertenece.");
    if (session.status === "COMPLETED") return { status: "COMPLETED", sessionId, duplicate: true };
    if (session.status !== "CLOSED") {
      throw new Error("Primero debes pulsar «Invitación incursión enviada» para cerrar la sala.");
    }
    this.enforceDailyMutationBudget(false);
    const members = this.ctx.storage.sql.exec<{ ticket_id: string; uid: string }>(
      "SELECT ticket_id,uid FROM session_members WHERE session_id=?",
      sessionId,
    ).toArray();
    const now = Date.now();
    this.ctx.storage.transactionSync(() => {
      this.ctx.storage.sql.exec(
        "UPDATE raid_sessions SET status='COMPLETED',completed_at=? WHERE id=? AND status='CLOSED'",
        now, sessionId,
      );
      this.ctx.storage.sql.exec(
        "UPDATE tickets SET status='COMPLETED',updated_at=? WHERE id=? AND uid=?",
        now, session.host_ticket_id, uid,
      );
      for (const member of members) {
        this.ctx.storage.sql.exec(
          "UPDATE tickets SET status='COMPLETED',updated_at=? WHERE id=? AND uid=?",
          now, member.ticket_id, member.uid,
        );
      }
    });
    this.markStatus(uid);
    for (const member of members) this.markStatus(member.uid);
    return { status: "COMPLETED", sessionId, participantsToEvaluate: members.length };
  }

  private evaluateParticipant(
    hostUid: string,
    sessionId: string,
    participantUid: string,
    participated: boolean,
    reason?: string | null,
  ): unknown {
    const session = this.ctx.storage.sql.exec<SessionRow>(
      "SELECT * FROM raid_sessions WHERE id=? AND host_uid=? AND status='COMPLETED'",
      sessionId, hostUid,
    ).toArray()[0];
    if (!session) throw new Error("La incursión no está completada o no te pertenece.");
    const member = this.ctx.storage.sql.exec<{ uid: string }>(
      "SELECT uid FROM session_members WHERE session_id=? AND uid=?",
      sessionId, participantUid,
    ).toArray()[0];
    if (!member) throw new Error("Ese entrenador no fue asignado a esta sala.");
    if (participated && reason) throw new Error("No debes indicar un motivo cuando el participante sí entró.");
    if (!participated && !(HOST_NON_PARTICIPATION_REASONS as readonly string[]).includes(reason ?? "")) {
      throw new Error("Selecciona un motivo válido de no participación.");
    }
    const existing = this.ctx.storage.sql.exec<{ session_id: string }>(
      "SELECT session_id FROM host_participant_reviews WHERE session_id=? AND participant_uid=?",
      sessionId, participantUid,
    ).toArray()[0];
    if (existing) return { status: "SAVED", duplicate: true };
    this.enforceDailyMutationBudget(false);
    const now = Date.now();
    this.ctx.storage.sql.exec(
      "INSERT INTO host_participant_reviews (session_id,participant_uid,host_uid,participated,reason,created_at) VALUES (?,?,?,?,?,?)",
      sessionId, participantUid, hostUid, participated ? 1 : 0, participated ? null : reason ?? null, now,
    );
    const participantReview = this.ctx.storage.sql.exec<{ entered: number }>(
      "SELECT entered FROM participant_host_reviews WHERE session_id=? AND participant_uid=?",
      sessionId, participantUid,
    ).toArray()[0];
    let discrepancy = false;
    if (participantReview && participantReview.entered !== (participated ? 1 : 0)) {
      this.ctx.storage.sql.exec(
        "INSERT OR REPLACE INTO evaluation_discrepancies (session_id,participant_uid,host_participated,participant_entered,detected_at) VALUES (?,?,?,?,?)",
        sessionId, participantUid, participated ? 1 : 0, participantReview.entered, now,
      );
      discrepancy = true;
    }
    this.markStatus(hostUid);
    this.markStatus(participantUid);
    return { status: "SAVED", discrepancy };
  }

  private evaluateHost(
    participantUid: string,
    sessionId: string,
    entered: boolean,
    reason: string | null | undefined,
    rating: number,
  ): unknown {
    if (!Number.isInteger(rating) || rating < 1 || rating > 10) {
      throw new Error("La calificación debe estar entre 1 y 10.");
    }
    if (entered && reason) throw new Error("No debes indicar un motivo cuando sí entraste a la incursión.");
    if (!entered && !(PARTICIPANT_NON_ENTRY_REASONS as readonly string[]).includes(reason ?? "")) {
      throw new Error("Selecciona un motivo válido de no ingreso.");
    }
    const member = this.ctx.storage.sql.exec<{ host_uid: string; status: string }>(
      "SELECT s.host_uid,s.status FROM session_members m JOIN raid_sessions s ON s.id=m.session_id WHERE m.session_id=? AND m.uid=?",
      sessionId, participantUid,
    ).toArray()[0];
    if (!member || member.status !== "COMPLETED") {
      throw new Error("No perteneces a una incursión completada de esta sala.");
    }
    const existing = this.ctx.storage.sql.exec<{ session_id: string }>(
      "SELECT session_id FROM participant_host_reviews WHERE session_id=? AND participant_uid=?",
      sessionId, participantUid,
    ).toArray()[0];
    if (existing) return { status: "SAVED", duplicate: true };
    this.enforceDailyMutationBudget(false);
    const now = Date.now();
    this.ctx.storage.sql.exec(
      "INSERT INTO participant_host_reviews (session_id,participant_uid,host_uid,entered,reason,rating,created_at) VALUES (?,?,?,?,?,?,?)",
      sessionId, participantUid, member.host_uid, entered ? 1 : 0, entered ? null : reason ?? null, rating, now,
    );
    const hostReview = this.ctx.storage.sql.exec<{ participated: number }>(
      "SELECT participated FROM host_participant_reviews WHERE session_id=? AND participant_uid=?",
      sessionId, participantUid,
    ).toArray()[0];
    let discrepancy = false;
    if (hostReview && hostReview.participated !== (entered ? 1 : 0)) {
      this.ctx.storage.sql.exec(
        "INSERT OR REPLACE INTO evaluation_discrepancies (session_id,participant_uid,host_participated,participant_entered,detected_at) VALUES (?,?,?,?,?)",
        sessionId, participantUid, hostReview.participated, entered ? 1 : 0, now,
      );
      discrepancy = true;
    }
    this.markStatus(participantUid);
    this.markStatus(member.host_uid);
    return { status: "SAVED", discrepancy };
  }

  private leave(uid: string, ticketId: string): unknown {
    const ticket = this.ctx.storage.sql.exec<TicketRow>(
      "SELECT * FROM tickets WHERE id=? AND uid=?",
      ticketId, uid,
    ).toArray()[0];
    if (!ticket) throw new Error("No se encontró tu solicitud.");
    if (ticket.status === "ASSIGNED" && ticket.kind === "TRAINER" && ticket.session_id) {
      const session = this.ctx.storage.sql.exec<SessionRow>(
        "SELECT * FROM raid_sessions WHERE id=? AND status='ACTIVE'",
        ticket.session_id,
      ).toArray()[0];
      if (!session) throw new Error("La sala ya no está activa.");
      this.enforceDailyMutationBudget(false);
      const now = Date.now();
      this.ctx.storage.sql.exec(
        "UPDATE tickets SET status='CANCELLED',session_id=NULL,updated_at=? WHERE id=?",
        now, ticketId,
      );
      this.ctx.storage.sql.exec(
        "DELETE FROM session_members WHERE session_id=? AND ticket_id=?",
        session.id, ticketId,
      );
      this.ctx.storage.sql.exec(
        "UPDATE raid_sessions SET host_deadline=0 WHERE id=? AND status='ACTIVE'",
        session.id,
      );
      this.markStatus(uid);
      this.markStatus(session.host_uid);
      this.markBoss(ticket.boss_id);
      this.matchBoss(ticket.boss_id, now);
      return { status: "CANCELLED", leftRoom: true };
    }
    if (!["WAITING", "PRIORITY"].includes(ticket.status)) {
      return { status: ticket.status, duplicate: true };
    }
    this.enforceDailyMutationBudget(false);
    this.ctx.storage.sql.exec(
      "UPDATE tickets SET status='CANCELLED',updated_at=? WHERE id=?",
      Date.now(), ticketId,
    );
    this.markStatus(uid);
    this.markBoss(ticket.boss_id);
    return { status: "CANCELLED" };
  }

  private async openWebSocket(request: Request, uid: string): Promise<Response> {
    if (request.headers.get("upgrade")?.toLowerCase() !== "websocket") {
      return json({ error: "Se requiere una conexión WebSocket." }, 426);
    }
    const tokenExpiry = Number(request.headers.get("x-authenticated-exp") ?? 0);
    if (!Number.isFinite(tokenExpiry) || tokenExpiry <= Math.floor(Date.now() / 1000)) {
      return json({ error: "La sesión de Firebase ha vencido." }, 401);
    }
    let userConnections = 0;
    for (const activeSocket of this.ctx.getWebSockets()) {
      const active = activeSocket.deserializeAttachment() as { uid?: string; exp?: number } | null;
      if (active?.uid === uid && (active.exp ?? 0) > Math.floor(Date.now() / 1000)) {
        userConnections++;
      }
    }
    if (userConnections >= MAX_WEBSOCKETS_PER_USER) {
      return json({ error: "Ya tienes el máximo de conexiones en tiempo real." }, 429);
    }
    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment({ uid, exp: tokenExpiry });
    server.send(JSON.stringify({ type: "snapshot", data: this.snapshot() }));
    server.send(JSON.stringify({ type: "my_status", data: this.getUserStatus(uid) }));
    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws: WebSocket, _message: string | ArrayBuffer): Promise<void> {
    // El servidor envía los cambios automáticamente; no se admiten mensajes de sondeo.
    ws.close(1008, "No se admiten mensajes de cliente en esta conexión.");
  }

  async webSocketClose(ws: WebSocket, code: number, reason: string): Promise<void> {
    try {
      if (code >= 1000 && code < 5000 && ![1004, 1005, 1006, 1015].includes(code)) {
        ws.close(code, reason);
      } else {
        ws.close();
      }
    } catch { /* conexión ya cerrada */ }
  }

  private async processDueEvents(now: number, force = false): Promise<boolean> {
    if (!force) {
      const scheduledAlarm = await this.ctx.storage.getAlarm();
      if (scheduledAlarm === null || scheduledAlarm > now) return false;
    }
    let changed = false;
    this.ctx.storage.transactionSync(() => {
      const expiredMembers = this.ctx.storage.sql.exec<{
        ticket_id: string; session_id: string; uid: string;
      }>(
        "SELECT ticket_id,session_id,uid FROM session_members WHERE status='PENDING' AND confirm_deadline<=?",
        now,
      ).toArray();
      if (expiredMembers.length > 0) changed = true;
      for (const member of expiredMembers) {
        const session = this.ctx.storage.sql.exec<{ boss_id: string; host_uid: string }>(
          "SELECT s.boss_id,s.host_uid FROM raid_sessions s WHERE s.id=?",
          member.session_id,
        ).toArray()[0];
        this.markStatus(member.uid);
        if (session) this.markStatus(session.host_uid);
        this.ctx.storage.sql.exec(
          "UPDATE tickets SET status='EXPIRED',session_id=NULL,updated_at=? WHERE id=? AND status='ASSIGNED'",
          now, member.ticket_id,
        );
        this.ctx.storage.sql.exec("DELETE FROM session_members WHERE ticket_id=?", member.ticket_id);
        if (session) {
          // Si no confirmó la solicitud de amistad dentro del plazo, queda
          // expulsado de la cola y su cupo se ofrece al siguiente entrenador.
          this.ctx.storage.sql.exec(
            "UPDATE raid_sessions SET host_deadline=0 WHERE id=? AND status='ACTIVE'",
            member.session_id,
          );
          this.markBoss(session.boss_id);
          this.matchBoss(session.boss_id, now);
        }
      }
       const expiredWaitingHosts = this.ctx.storage.sql.exec<TicketRow>(
        "SELECT * FROM tickets WHERE kind='HOST' AND status='WAITING' AND created_at+?<=?",
        HOST_QUEUE_MAX_MS, now,
      ).toArray();
      if (expiredWaitingHosts.length > 0) changed = true;
      for (const host of expiredWaitingHosts) {
        this.ctx.storage.sql.exec(
          "UPDATE tickets SET status='EXPIRED',updated_at=? WHERE id=? AND status='WAITING'",
          now, host.id,
        );
        this.markStatus(host.uid);
        this.markBoss(host.boss_id);
      }
      const expiredHosts = this.ctx.storage.sql.exec<SessionRow>(
        "SELECT * FROM raid_sessions WHERE status='ACTIVE' AND (created_at+?<=? OR (host_deadline>0 AND host_deadline<=?))",
        HOST_QUEUE_MAX_MS, now, now,
      ).toArray();
      if (expiredHosts.length > 0) changed = true;
      for (const session of expiredHosts) {
        this.ctx.storage.sql.exec(
          "UPDATE raid_sessions SET status='EXPIRED',closed_at=? WHERE id=?",
          now, session.id,
        );
        this.ctx.storage.sql.exec(
          "UPDATE tickets SET status='EXPIRED',updated_at=? WHERE id=?",
          now, session.host_ticket_id,
        );
        this.markBoss(session.boss_id);
        this.markStatus(session.host_uid);
        const participants = this.ctx.storage.sql.exec<{ ticket_id: string; uid: string }>(
          "SELECT ticket_id,uid FROM session_members WHERE session_id=?",
          session.id,
        ).toArray();
        for (const member of participants) {
          this.markStatus(member.uid);
          // La expiración de la sala no es responsabilidad del participante:
          // conserva su ticket y secuencia originales al volver a prioridad.
          this.ctx.storage.sql.exec(
            "UPDATE tickets SET status='PRIORITY',session_id=NULL,updated_at=? WHERE id=? AND status='ASSIGNED'",
            now, member.ticket_id,
          );
        }
        this.ctx.storage.sql.exec("DELETE FROM session_members WHERE session_id=?", session.id);
        this.matchBoss(session.boss_id, now);
      }

      const completedRaids = this.ctx.storage.sql.exec<SessionRow>(
        "SELECT * FROM raid_sessions WHERE status='CLOSED' AND closed_at IS NOT NULL AND closed_at+?<=?",
        RAID_AUTO_COMPLETE_MS, now,
      ).toArray();
      if (completedRaids.length > 0) changed = true;
      for (const session of completedRaids) {
        this.ctx.storage.sql.exec(
          "UPDATE raid_sessions SET status='COMPLETED',completed_at=? WHERE id=? AND status='CLOSED'",
          now, session.id,
        );
        this.ctx.storage.sql.exec(
          "UPDATE tickets SET status='COMPLETED',updated_at=? WHERE id=? AND status='CLOSED'",
          now, session.host_ticket_id,
        );
        this.markStatus(session.host_uid);
        const members = this.ctx.storage.sql.exec<{ ticket_id: string; uid: string }>(
          "SELECT ticket_id,uid FROM session_members WHERE session_id=? AND status='CLOSED'",
          session.id,
        ).toArray();
        for (const member of members) {
          this.ctx.storage.sql.exec(
            "UPDATE tickets SET status='COMPLETED',updated_at=? WHERE id=? AND status='CLOSED'",
            now, member.ticket_id,
          );
          this.markStatus(member.uid);
        }
      }

    });
    return changed;
  }

  async alarm(): Promise<void> {
    const changed = await this.processDueEvents(Date.now(), true);
    await this.dispatchPendingPushNotifications();
    await this.scheduleNextAlarm();
    this.broadcastSnapshot(changed, changed);
  }

  private snapshot(): {
    bosses: Array<{ bossId: string; trainersWaiting: number; hostsWaiting: number; openRoomsCount: number }>;
    topRaids: Array<{ bossId: string; activeRoomsCount: number }>;
  } {
    const rows = this.ctx.storage.sql.exec<{
      boss_id: string; kind: string; count: number;
    }>(
      "SELECT boss_id,kind,COUNT(*) AS count FROM tickets WHERE status IN ('WAITING','PRIORITY') GROUP BY boss_id,kind",
    ).toArray();
    const map = new Map<string, { bossId: string; trainersWaiting: number; hostsWaiting: number; openRoomsCount: number }>();
    for (const row of rows) {
      const item = map.get(row.boss_id) ?? { bossId: row.boss_id, trainersWaiting: 0, hostsWaiting: 0, openRoomsCount: 0 };
      if (row.kind === "TRAINER") item.trainersWaiting = row.count;
      if (row.kind === "HOST") item.hostsWaiting = row.count;
      map.set(row.boss_id, item);
    }
    // Una sala deja de contarse como abierta cuando todos confirman la solicitud de amistad.
    const openRoomRows = this.ctx.storage.sql.exec<{ boss_id: string; count: number }>(
      "SELECT t.boss_id,COUNT(*) AS count FROM tickets t LEFT JOIN raid_sessions s ON s.id=t.session_id WHERE t.kind='HOST' AND (t.status='WAITING' OR (t.status='ASSIGNED' AND s.status='ACTIVE' AND s.host_deadline=0)) GROUP BY t.boss_id",
    ).toArray();
    for (const row of openRoomRows) {
      const item = map.get(row.boss_id) ?? { bossId: row.boss_id, trainersWaiting: 0, hostsWaiting: 0, openRoomsCount: 0 };
      item.openRoomsCount = row.count;
      map.set(row.boss_id, item);
    }
    const topRaids = this.ctx.storage.sql.exec<{ boss_id: string; active_rooms_count: number }>(
      "SELECT t.boss_id,COUNT(*) AS active_rooms_count FROM tickets t LEFT JOIN raid_sessions s ON s.id=t.session_id WHERE t.kind='HOST' AND (t.status='WAITING' OR (t.status='ASSIGNED' AND s.status='ACTIVE' AND s.host_deadline=0)) GROUP BY t.boss_id ORDER BY active_rooms_count DESC,t.boss_id ASC LIMIT 3",
    ).toArray().map((row) => ({ bossId: row.boss_id, activeRoomsCount: row.active_rooms_count }));
    return { bosses: [...map.values()], topRaids };
  }

  private markStatus(uid: string): void {
    this.pendingStatusUids.add(uid);
  }

  private markBoss(bossId: string): void {
    this.pendingBossIds.add(bossId);
  }

  private countForBoss(bossId: string): {
    bossId: string; trainersWaiting: number; hostsWaiting: number; openRoomsCount: number;
  } {
    const rows = this.ctx.storage.sql.exec<{ kind: string; count: number }>(
      "SELECT kind,COUNT(*) AS count FROM tickets WHERE boss_id=? AND status IN ('WAITING','PRIORITY') GROUP BY kind",
      bossId,
    ).toArray();
    const result = { bossId, trainersWaiting: 0, hostsWaiting: 0, openRoomsCount: 0 };
    for (const row of rows) {
      if (row.kind === "TRAINER") result.trainersWaiting = row.count;
      if (row.kind === "HOST") result.hostsWaiting = row.count;
    }
    result.openRoomsCount = this.ctx.storage.sql.exec<{ count: number }>(
      "SELECT COUNT(*) AS count FROM tickets t LEFT JOIN raid_sessions s ON s.id=t.session_id WHERE t.boss_id=? AND t.kind='HOST' AND (t.status='WAITING' OR (t.status='ASSIGNED' AND s.status='ACTIVE' AND s.host_deadline=0))",
      bossId,
    ).one().count;
    return result;
  }

  private broadcastSnapshot(sendCounts: boolean, sendTopRaids = false): void {
    const sockets = this.ctx.getWebSockets();
    if (sockets.length === 0) {
      this.pendingStatusUids.clear();
      this.pendingBossIds.clear();
      return;
    }
    const countUpdates = sendCounts
      ? [...this.pendingBossIds].map((bossId) => this.countForBoss(bossId))
      : [];
    for (const ws of sockets) {
      try {
        const attachment = ws.deserializeAttachment() as { uid?: string; exp?: number } | null;
        if (attachment?.exp && attachment.exp <= Math.floor(Date.now() / 1000)) {
          ws.close(1008, "La sesión de Firebase ha vencido.");
          continue;
        }
        for (const update of countUpdates) {
          ws.send(JSON.stringify({ type: "count_update", data: update }));
        }
        if (sendTopRaids) {
          ws.send(JSON.stringify({
            type: "top_raids_update",
            data: { topRaids: this.snapshot().topRaids },
          }));
        }
        if (attachment?.uid && this.pendingStatusUids.has(attachment.uid)) {
          ws.send(JSON.stringify({ type: "my_status", data: this.getUserStatus(attachment.uid) }));
        }
      } catch { /* se elimina al cerrar */ }
    }
    this.pendingStatusUids.clear();
    this.pendingBossIds.clear();
  }

  private ticket(id: string): TicketRow | undefined {
    return this.ctx.storage.sql.exec<TicketRow>("SELECT * FROM tickets WHERE id=?", id).toArray()[0];
  }

  private nextSequence(): number {
    const row = this.ctx.storage.sql.exec<{ value: number }>(
      "SELECT COALESCE(MAX(seq),0)+1 AS value FROM tickets",
    ).one();
    return row.value;
  }

  private enforceUserTicketLimit(uid: string): void {
    const row = this.ctx.storage.sql.exec<{ count: number }>(
      "SELECT COUNT(*) AS count FROM tickets WHERE uid=? AND status IN ('WAITING','PRIORITY','ASSIGNED','CLOSED')",
      uid,
    ).one();
    if (row.count >= MAX_ACTIVE_TICKETS_PER_USER) {
      throw new Error("Has alcanzado el límite de solicitudes activas.");
    }
  }

  private enforceDailyTicketLimit(): void {
    const day = new Date().toISOString().slice(0, 10);
    const row = this.ctx.storage.sql.exec<{ new_tickets: number }>(
      "SELECT new_tickets FROM daily_usage WHERE day=?",
      day,
    ).toArray()[0];
    if ((row?.new_tickets ?? 0) >= MAX_DAILY_NEW_TICKETS) {
      throw new Error("Se alcanzó el límite preventivo diario de nuevas solicitudes.");
    }
  }

  private incrementDailyTicketCount(): void {
    const day = new Date().toISOString().slice(0, 10);
    this.ctx.storage.sql.exec(
      "INSERT INTO daily_usage(day,new_tickets,tracked_mutations) VALUES(?,1,0) ON CONFLICT(day) DO UPDATE SET new_tickets=new_tickets+1",
      day,
    );
  }

  private dailyTrackedMutations(): number {
    const day = new Date().toISOString().slice(0, 10);
    const row = this.ctx.storage.sql.exec<{ tracked_mutations: number }>(
      "SELECT tracked_mutations FROM daily_usage WHERE day=?",
      day,
    ).toArray()[0];
    return row?.tracked_mutations ?? 0;
  }

  private enforceDailyMutationBudget(isNewTicket: boolean): void {
    const limit = isNewTicket ? MAX_DAILY_NEW_MUTATIONS : MAX_DAILY_TRACKED_MUTATIONS;
    if (this.dailyTrackedMutations() >= limit) {
      throw new Error("Se alcanzó el límite preventivo diario de operaciones. Inténtalo después del reinicio de cuota.");
    }
  }

  private async scheduleNextAlarm(): Promise<void> {
    const row = this.ctx.storage.sql.exec<{ next_at: number | null }>(
      "SELECT MIN(value) AS next_at FROM (SELECT MIN(confirm_deadline) AS value FROM session_members WHERE status='PENDING' UNION ALL SELECT MIN(host_deadline) AS value FROM raid_sessions WHERE status='ACTIVE' AND host_deadline>0 UNION ALL SELECT MIN(created_at+?) AS value FROM tickets WHERE kind='HOST' AND status='WAITING' UNION ALL SELECT MIN(created_at+?) AS value FROM raid_sessions WHERE status='ACTIVE' UNION ALL SELECT MIN(closed_at+?) AS value FROM raid_sessions WHERE status='CLOSED' AND closed_at IS NOT NULL)",
      HOST_QUEUE_MAX_MS, HOST_QUEUE_MAX_MS, RAID_AUTO_COMPLETE_MS,
    ).one();
    const nextAt = row.next_at;
    const current = await this.ctx.storage.getAlarm();
    if (nextAt === null) {
      if (current !== null) await this.ctx.storage.deleteAlarm();
      return;
    }
    if (current === null || current !== nextAt) await this.ctx.storage.setAlarm(nextAt);
  }
}
