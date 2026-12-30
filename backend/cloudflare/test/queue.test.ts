import { env } from "cloudflare:workers";
import { runInDurableObject, runDurableObjectAlarm } from "cloudflare:test";
import { beforeEach, describe, expect, it } from "vitest";

type QueueBinding = {
  idFromName(name: string): DurableObjectId;
  get(id: DurableObjectId): DurableObjectStub;
};

const namespace = (env as unknown as { QUEUE_COORDINATOR: QueueBinding }).QUEUE_COORDINATOR;

function newStub() {
  return namespace.get(namespace.idFromName(crypto.randomUUID()));
}

async function post(stub: DurableObjectStub, uid: string, payload: Record<string, unknown>) {
  const response = await stub.fetch("https://queue.test/api/queue", {
    method: "POST",
    headers: {
      "content-type": "application/json",
      "x-authenticated-uid": uid,
    },
    body: JSON.stringify(payload),
  });
  return {
    statusCode: response.status,
    body: await response.json() as Record<string, unknown>,
  };
}

describe("Coordinador de colas Raids PoGo", () => {
  let stub: DurableObjectStub;

  beforeEach(() => {
    stub = newStub();
  });

  it("guarda la ubicación del anfitrión y la entrega a todos los participantes", async () => {
    const host = await post(stub, "location-host", {
      action: "host",
      bossId: "location-raid",
      requiredParticipants: 1,
      locationLatitude: 40.7552,
      locationLongitude: -73.983,
      locationCity: "Nueva York",
      locationCountry: "Estados Unidos",
    });
    expect(host.statusCode).toBe(200);

    const trainer = await post(stub, "location-trainer", {
      action: "join",
      bossId: "location-raid",
    });
    expect(trainer.statusCode).toBe(200);

    const hostStatus = await post(stub, "location-host", { action: "myStatus" });
    const hostTicket = (hostStatus.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(hostTicket).toMatchObject({
      locationLatitude: 40.7552,
      locationLongitude: -73.983,
      locationCity: "Nueva York",
      locationCountry: "Estados Unidos",
    });

    const trainerStatus = await post(stub, "location-trainer", { action: "myStatus" });
    const trainerTicket = (trainerStatus.body.tickets as Array<Record<string, unknown>>)[0];
    expect(trainerTicket).toMatchObject({
      locationLatitude: 40.7552,
      locationLongitude: -73.983,
      locationCity: "Nueva York",
      locationCountry: "Estados Unidos",
    });
  });

  it("rechaza coordenadas de ubicación fuera de rango o incompletas", async () => {
    const invalid = await post(stub, "invalid-location-host", {
      action: "host",
      bossId: "invalid-location-raid",
      requiredParticipants: 1,
      locationLatitude: 91,
      locationLongitude: -73.983,
      locationCity: "Lugar",
      locationCountry: "País",
    });
    expect(invalid.statusCode).toBe(400);
  });

  it("acepta identificadores exactos del catálogo con espacios y Unicode", async () => {
    const bossId = "raid:5_star:Shadow Dialga";
    const result = await post(stub, "catalog-user", { action: "join", bossId });
    expect(result.statusCode).toBe(200);
    expect(result.body.status).toBe("WAITING");
  });

  it("abre la sala parcialmente y la completa conforme llegan entrenadores", async () => {
    await post(stub, "trainer-1", { action: "join", bossId: "lugia" });
    await post(stub, "trainer-2", { action: "join", bossId: "lugia" });

    const hostWaiting = await post(stub, "host-1", {
      action: "host",
      bossId: "lugia",
      requiredParticipants: 3,
    });
    expect(hostWaiting.body.status).toBe("ASSIGNED");
    const initialHostTicket = (await post(stub, "host-1", { action: "myStatus" })).body.tickets as Array<Record<string, unknown>>;
    const initialRoom = initialHostTicket.find((ticket) => ticket.kind === "HOST");
    expect((initialRoom?.participants as unknown[])).toHaveLength(2);

    await post(stub, "trainer-3", { action: "join", bossId: "lugia" });
    const hostStatus = await post(stub, "host-1", { action: "myStatus" });
    const tickets = hostStatus.body.tickets as Array<Record<string, unknown>>;
    const assigned = tickets.find((ticket) => ticket.kind === "HOST");

    expect(assigned?.status).toBe("ASSIGNED");
    expect(assigned?.requestedParticipants).toBe(3);
    expect((assigned?.participants as unknown[])).toHaveLength(3);
  });

  it("asigna participantes en orden FIFO", async () => {
    await post(stub, "trainer-first", { action: "join", bossId: "dialga" });
    await post(stub, "trainer-second", { action: "join", bossId: "dialga" });
    await post(stub, "host-fifo", {
      action: "host",
      bossId: "dialga",
      requiredParticipants: 2,
    });

    const status = await post(stub, "host-fifo", { action: "myStatus" });
    const tickets = status.body.tickets as Array<Record<string, unknown>>;
    const host = tickets.find((ticket) => ticket.kind === "HOST");
    const participants = host?.participants as Array<{ uid: string }>;

    expect(participants.map((participant) => participant.uid)).toEqual([
      "trainer-first",
      "trainer-second",
    ]);
  });

  it("no asigna al mismo entrenador a dos anfitriones concurrentes", async () => {
    const trainers = Array.from({ length: 10 }, (_, index) => "parallel-trainer-" + index);
    await Promise.all(trainers.map((uid) =>
      post(stub, uid, { action: "join", bossId: "groudon" }),
    ));

    const hostRequests = await Promise.all([
      post(stub, "parallel-host-1", {
        action: "host",
        bossId: "groudon",
        requiredParticipants: 5,
      }),
      post(stub, "parallel-host-2", {
        action: "host",
        bossId: "groudon",
        requiredParticipants: 5,
      }),
    ]);
    expect(hostRequests.every((result) => result.statusCode === 200)).toBe(true);

    const hostStatuses = await Promise.all([
      post(stub, "parallel-host-1", { action: "myStatus" }),
      post(stub, "parallel-host-2", { action: "myStatus" }),
    ]);
    const assignedUids = hostStatuses.flatMap((status) => {
      const tickets = status.body.tickets as Array<Record<string, unknown>>;
      const host = tickets.find((ticket) => ticket.kind === "HOST");
      return (host?.participants as Array<{ uid: string }> | undefined)?.map((member) => member.uid) ?? [];
    });

    expect(assignedUids).toHaveLength(10);
    expect(new Set(assignedUids).size).toBe(10);
    expect(assignedUids.every((uid) => trainers.includes(uid))).toBe(true);
  });

  it("evita duplicados y que un entrenador ocupe dos roles para el mismo jefe", async () => {
    const first = await post(stub, "same-user", { action: "join", bossId: "mewtwo" });
    const duplicate = await post(stub, "same-user", { action: "join", bossId: "mewtwo" });
    expect(duplicate.body.ticketId).toBe(first.body.ticketId);
    expect(duplicate.body.duplicate).toBe(true);

    const conflictingHost = await post(stub, "same-user", {
      action: "host",
      bossId: "mewtwo",
      requiredParticipants: 1,
    });
    expect(conflictingHost.statusCode).toBe(409);
  });

  it("impide participar en dos incursiones distintas o en dos roles", async () => {
    const first = await post(stub, "single-slot-user", {
      action: "join",
      bossId: "mewtwo",
    });
    expect(first.statusCode).toBe(200);
    const persisted = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ uid: string; boss_id: string; status: string }>(
        "SELECT uid,boss_id,status FROM tickets WHERE uid=?",
        "single-slot-user",
      ).toArray(),
    );
    expect(persisted).toEqual([expect.objectContaining({
      uid: "single-slot-user",
      boss_id: "mewtwo",
      status: "WAITING",
    })]);

    const anotherBoss = await post(stub, "single-slot-user", {
      action: "join",
      bossId: "kyogre",
    });
    expect(anotherBoss.statusCode).toBe(409);
    expect(String(anotherBoss.body.error)).toContain("participación activa");

    const hostRole = await post(stub, "single-slot-user", {
      action: "host",
      bossId: "groudon",
      requiredParticipants: 1,
    });
    expect(hostRole.statusCode).toBe(409);

    const duplicate = await post(stub, "single-slot-user", {
      action: "join",
      bossId: "mewtwo",
    });
    expect(duplicate.statusCode).toBe(200);
    expect(duplicate.body.duplicate).toBe(true);
    expect(duplicate.body.ticketId).toBe(first.body.ticketId);
  });

  it("expulsa de la cola al participante que no confirma la solicitud de amistad", async () => {
    await post(stub, "late-trainer", { action: "join", bossId: "giratina" });
    await post(stub, "host-late", {
      action: "host",
      bossId: "giratina",
      requiredParticipants: 1,
    });

    const before = await post(stub, "late-trainer", { action: "myStatus" });
    const tickets = before.body.tickets as Array<Record<string, unknown>>;
    const ticket = tickets.find((item) => item.kind === "TRAINER");
    expect(ticket?.status).toBe("ASSIGNED");

    await runInDurableObject(stub, (_instance, state) => {
      state.storage.sql.exec(
        "UPDATE session_members SET confirm_deadline=? WHERE ticket_id=?",
        Date.now() - 1,
        ticket?.ticketId,
      );
      state.storage.setAlarm(Date.now() - 1);
    });
    expect(await runDurableObjectAlarm(stub)).toBe(true);

    const after = await post(stub, "late-trainer", { action: "myStatus" });
    const afterTickets = after.body.tickets as Array<Record<string, unknown>>;
    expect(afterTickets[0]?.ticketId).toBe(ticket?.ticketId);
    expect(afterTickets[0]?.status).toBe("EXPIRED");
    expect(afterTickets[0]?.sessionId).toBeUndefined();

    const hostAfterExpiry = await post(stub, "host-late", { action: "myStatus" });
    const hostTicketAfterExpiry = (hostAfterExpiry.body.tickets as Array<Record<string, unknown>>)
      .find((item) => item.kind === "HOST");
    expect(hostTicketAfterExpiry?.participants).toEqual([]);

    const retry = await post(stub, "late-trainer", {
      action: "confirmFriendRequest",
      ticketId: ticket?.ticketId,
    });
    expect(retry.statusCode).toBe(409);

    const rejoin = await post(stub, "late-trainer", { action: "join", bossId: "giratina" });
    expect(rejoin.body.ticketId).not.toBe(ticket?.ticketId);
  });

  it("expulsa al participante que no confirma y ofrece su cupo al siguiente entrenador", async () => {
    await post(stub, "persistent-host", {
      action: "host", bossId: "persistent-room", requiredParticipants: 1,
    });
    await post(stub, "expired-room-trainer", {
      action: "join", bossId: "persistent-room",
    });

    const trainerStatus = await post(stub, "expired-room-trainer", { action: "myStatus" });
    const trainerTicket = (trainerStatus.body.tickets as Array<Record<string, unknown>>)[0];

    await runInDurableObject(stub, (_instance, state) => {
      state.storage.sql.exec(
        "UPDATE session_members SET confirm_deadline=? WHERE ticket_id=?",
        Date.now() - 1,
        trainerTicket?.ticketId,
      );
      state.storage.setAlarm(Date.now() - 1);
    });

    expect(await runDurableObjectAlarm(stub)).toBe(true);

    const expiredStatus = await post(stub, "expired-room-trainer", { action: "myStatus" });
    const expiredTicket = (expiredStatus.body.tickets as Array<Record<string, unknown>>)[0];
    expect(expiredTicket?.ticketId).toBe(trainerTicket?.ticketId);
    expect(expiredTicket?.status).toBe("EXPIRED");
    expect(expiredTicket?.sessionId).toBeUndefined();

    const replacement = await post(stub, "replacement-trainer", {
      action: "join", bossId: "persistent-room",
    });
    expect(replacement.body.status).toBe("ASSIGNED");

    const hostAfterReplacement = await post(stub, "persistent-host", { action: "myStatus" });
    const activeRoom = (hostAfterReplacement.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(activeRoom?.sessionStatus).toBe("ACTIVE");
    expect((activeRoom?.participants as Array<{ uid: string }>).map((member) => member.uid))
      .toEqual(["replacement-trainer"]);
  });

  it("mantiene los 45 minutos desde que el anfitrión entró a la cola aunque se asigne después", async () => {
    await post(stub, "queue-age-host", {
      action: "host", bossId: "queue-age-boss", requiredParticipants: 1,
    });
    await runInDurableObject(stub, (_instance, state) => {
      state.storage.sql.exec(
        "UPDATE tickets SET created_at=? WHERE uid=? AND kind='HOST'",
        Date.now() - 44 * 60_000,
        "queue-age-host",
      );
    });

    await post(stub, "queue-age-trainer", {
      action: "join", bossId: "queue-age-boss",
    });
    const hostStatus = await post(stub, "queue-age-host", { action: "myStatus" });
    const hostTicket = (hostStatus.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    const deadline = Number(hostTicket?.hostQueueDeadline);
    expect(deadline).toBeGreaterThan(Date.now() + 55_000);
    expect(deadline).toBeLessThan(Date.now() + 65_000);
  });

  it("cierra una sala a los 45 minutos aunque esté incompleta y conserva la secuencia prioritaria", async () => {
    await post(stub, "forty-five-host", {
      action: "host", bossId: "forty-five-boss", requiredParticipants: 2,
    });
    const joined = await post(stub, "forty-five-trainer", {
      action: "join", bossId: "forty-five-boss",
    });
    const trainerStatus = await post(stub, "forty-five-trainer", { action: "myStatus" });
    const trainerTicket = (trainerStatus.body.tickets as Array<Record<string, unknown>>)[0];
    await post(stub, "forty-five-trainer", {
      action: "confirmFriendRequest", ticketId: trainerTicket?.ticketId,
    });

    const originalSequence = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ seq: number }>(
        "SELECT seq FROM tickets WHERE id=?",
        joined.body.ticketId,
      ).one().seq,
    );
    await runInDurableObject(stub, (_instance, state) => {
      state.storage.sql.exec(
        "UPDATE raid_sessions SET created_at=? WHERE host_uid=?",
        Date.now() - 45 * 60_000 - 1,
        "forty-five-host",
      );
    });

    expect(await runDurableObjectAlarm(stub)).toBe(true);

    const hostAfterExpiry = await post(stub, "forty-five-host", { action: "myStatus" });
    const hostTicket = (hostAfterExpiry.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(hostTicket?.status).toBe("EXPIRED");
    expect(hostTicket?.sessionStatus).toBe("EXPIRED");

    const trainerAfterExpiry = await post(stub, "forty-five-trainer", { action: "myStatus" });
    const returnedTicket = (trainerAfterExpiry.body.tickets as Array<Record<string, unknown>>)[0];
    expect(returnedTicket?.ticketId).toBe(joined.body.ticketId);
    expect(returnedTicket?.status).toBe("PRIORITY");
    expect(returnedTicket?.sessionId).toBeUndefined();

    const preservedSequence = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ seq: number }>(
        "SELECT seq FROM tickets WHERE id=?",
        joined.body.ticketId,
      ).one().seq,
    );
    expect(preservedSequence).toBe(originalSequence);
  });

  it("devuelve prioridad a quien confirmó si el anfitrión vence", async () => {
    await post(stub, "priority-trainer", { action: "join", bossId: "rayquaza" });
    await post(stub, "expired-trainer", { action: "join", bossId: "rayquaza" });
    await post(stub, "host-old", {
      action: "host",
      bossId: "rayquaza",
      requiredParticipants: 2,
    });

    const participantStatus = await post(stub, "priority-trainer", { action: "myStatus" });
    const participantTickets = participantStatus.body.tickets as Array<Record<string, unknown>>;
    const participantTicket = participantTickets.find((ticket) => ticket.kind === "TRAINER");
    expect(participantTicket?.status).toBe("ASSIGNED");

    const beforeConfirmation = await runInDurableObject(stub, (_instance, state) => {
      return state.storage.sql.exec<{
        session_status: string; host_deadline: number; member_status: string; confirm_deadline: number;
      }>(
        "SELECT s.status AS session_status,s.host_deadline,m.status AS member_status,m.confirm_deadline FROM session_members m JOIN raid_sessions s ON s.id=m.session_id WHERE m.ticket_id=?",
        participantTicket?.ticketId,
      ).toArray();
    });
    expect(beforeConfirmation[0]?.session_status).toBe("ACTIVE");
    expect(beforeConfirmation[0]?.host_deadline).toBe(0);
    expect(beforeConfirmation[0]?.member_status).toBe("PENDING");
    expect(beforeConfirmation[0]?.confirm_deadline).toBeGreaterThan(Date.now());
    const confirmation = await post(stub, "priority-trainer", {
      action: "confirmFriendRequest",
      ticketId: participantTicket?.ticketId,
    });
    expect(confirmation).toMatchObject({ statusCode: 200, body: { status: "CONFIRMED" } });
    expect(confirmation.body.status).toBe("CONFIRMED");
    const deadlineAfterFirstConfirmation = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ host_deadline: number }>(
        "SELECT host_deadline FROM raid_sessions WHERE host_uid='host-old'",
      ).one().host_deadline,
    );
    expect(deadlineAfterFirstConfirmation).toBe(0);

    const secondParticipantStatus = await post(stub, "expired-trainer", { action: "myStatus" });
    const secondParticipantTicket = (secondParticipantStatus.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "TRAINER");
    const secondConfirmation = await post(stub, "expired-trainer", {
      action: "confirmFriendRequest",
      ticketId: secondParticipantTicket?.ticketId,
    });
    expect(secondConfirmation.statusCode).toBe(200);
    const deadlineAfterAllConfirmations = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ host_deadline: number }>(
        "SELECT host_deadline FROM raid_sessions WHERE host_uid='host-old'",
      ).one().host_deadline,
    );
    expect(deadlineAfterAllConfirmations).toBeGreaterThan(Date.now() + 179_000);

    await runInDurableObject(stub, (instance, state) => {
      const session = state.storage.sql.exec<{ id: string }>(
        "SELECT id FROM raid_sessions WHERE host_uid='host-old' LIMIT 1",
      ).one();
      state.storage.sql.exec(
        "UPDATE raid_sessions SET host_deadline=? WHERE id=?",
        Date.now() - 1,
        session.id,
      );
    });
    expect(await runDurableObjectAlarm(stub)).toBe(true);

    const priorityState = await runInDurableObject(stub, (_instance, state) => {
      return state.storage.sql.exec<{ uid: string; status: string; seq: number }>(
        "SELECT uid,status,seq FROM tickets WHERE boss_id='rayquaza' ORDER BY seq ASC",
      ).toArray();
    });
    expect(priorityState.find((ticket) => ticket.uid === "priority-trainer")?.status).toBe("PRIORITY");

    const secondParticipantAfterTimeout = await post(stub, "expired-trainer", { action: "myStatus" });
    const secondParticipantAfterTimeoutTicket = (secondParticipantAfterTimeout.body.tickets as Array<Record<string, unknown>>)[0];
    expect(secondParticipantAfterTimeoutTicket?.status).toBe("PRIORITY");

    await post(stub, "new-trainer", { action: "join", bossId: "rayquaza" });
    const newHostRequest = await post(stub, "host-new", {
      action: "host",
      bossId: "rayquaza",
      requiredParticipants: 1,
    });
    expect(newHostRequest).toMatchObject({ statusCode: 200, body: { ticketId: expect.any(String) } });

    const newHostStatus = await post(stub, "host-new", { action: "myStatus" });
    const newHostTickets = newHostStatus.body.tickets as Array<Record<string, unknown>>;
    const newHost = newHostTickets.find((ticket) => ticket.kind === "HOST");
    const participants = newHost?.participants as Array<{ uid: string }>;

    expect(newHost?.status).toBe("ASSIGNED");
    expect(participants[0]?.uid).toBe("priority-trainer");
  });

  it("finaliza automáticamente la incursión cinco minutos después de enviar la invitación", async () => {
    const joined = await post(stub, "auto-participant", { action: "join", bossId: "auto-finish-boss" });
    await post(stub, "auto-host", { action: "host", bossId: "auto-finish-boss", requiredParticipants: 1 });
    await post(stub, "auto-participant", {
      action: "confirmFriendRequest", ticketId: String(joined.body.ticketId),
    });
    const hostStatus = await post(stub, "auto-host", { action: "myStatus" });
    const hostTicket = (hostStatus.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    const sessionId = String(hostTicket?.sessionId);
    const closed = await post(stub, "auto-host", { action: "invitationSent", sessionId });
    expect(closed.body.status).toBe("CLOSED");

    await runInDurableObject(stub, (_instance, state) => {
      state.storage.sql.exec(
        "UPDATE raid_sessions SET closed_at=? WHERE id=?",
        Date.now() - 5 * 60_000 - 1,
        sessionId,
      );
    });
    expect(await runDurableObjectAlarm(stub)).toBe(true);

    const hostAfter = await post(stub, "auto-host", { action: "myStatus" });
    const participantAfter = await post(stub, "auto-participant", { action: "myStatus" });
    expect((hostAfter.body.tickets as Array<Record<string, unknown>>)[0]?.sessionStatus).toBe("COMPLETED");
    expect((participantAfter.body.tickets as Array<Record<string, unknown>>)[0]?.sessionStatus).toBe("COMPLETED");

    const hostBlocked = await post(stub, "auto-host", { action: "join", bossId: "other-auto-boss" });
    const participantBlocked = await post(stub, "auto-participant", {
      action: "host", bossId: "other-auto-boss", requiredParticipants: 1,
    });
    expect(hostBlocked.statusCode).toBe(409);
    expect(participantBlocked.statusCode).toBe(409);
    expect(String(hostBlocked.body.error)).toContain("evaluaciones pendientes");
  });

  it("registra evaluaciones separadas, discrepancias y cuenta una incursión completada", async () => {
    await post(stub, "review-participant", { action: "join", bossId: "mewtwo" });
    await post(stub, "review-host", {
      action: "host",
      bossId: "mewtwo",
      requiredParticipants: 1,
    });

    const hostBefore = await post(stub, "review-host", { action: "myStatus" });
    const hostTicket = (hostBefore.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    const sessionId = String(hostTicket?.sessionId);
    const participantBeforeClose = await post(stub, "review-participant", { action: "myStatus" });
    const participantTicketBeforeClose = (participantBeforeClose.body.tickets as Array<Record<string, unknown>>)[0];
    await post(stub, "review-participant", {
      action: "confirmFriendRequest",
      ticketId: participantTicketBeforeClose?.ticketId,
    });

    const closed = await post(stub, "review-host", {
      action: "invitationSent",
      sessionId,
    });
    expect(closed.body.status).toBe("CLOSED");

    const completed = await post(stub, "review-host", {
      action: "completeRaid",
      sessionId,
    });
    expect(completed).toMatchObject({
      statusCode: 200,
      body: { status: "COMPLETED", participantsToEvaluate: 1 },
    });
    const completedTicketStates = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ uid: string; status: string }>(
        "SELECT uid,status FROM tickets WHERE uid IN (?,?) ORDER BY uid",
        "review-host",
        "review-participant",
      ).toArray(),
    );
    expect(completedTicketStates).toEqual([
      { uid: "review-host", status: "COMPLETED" },
      { uid: "review-participant", status: "COMPLETED" },
    ]);

    const hostBlockedBeforeReview = await post(stub, "review-host", {
      action: "join", bossId: "blocked-before-review",
    });
    const participantBlockedBeforeReview = await post(stub, "review-participant", {
      action: "host", bossId: "blocked-before-review", requiredParticipants: 1,
    });
    expect(hostBlockedBeforeReview.statusCode).toBe(409);
    expect(participantBlockedBeforeReview.statusCode).toBe(409);

    const hostEvaluation = await post(stub, "review-host", {
      action: "evaluateParticipant",
      sessionId,
      participantUid: "review-participant",
      participated: false,
      reason: "No entró a la incursión",
    });
    expect(hostEvaluation).toMatchObject({
      statusCode: 200,
      body: { status: "SAVED", discrepancy: false },
    });

    const hostPendingReviewsAfterEvaluation = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ count: number }>(
        `SELECT COUNT(*) AS count
         FROM session_members m
         JOIN raid_sessions s ON s.id=m.session_id
         WHERE s.host_uid=? AND s.status='COMPLETED'
           AND NOT EXISTS (
             SELECT 1 FROM host_participant_reviews r
             WHERE r.session_id=m.session_id AND r.participant_uid=m.uid
           )`,
        "review-host",
      ).one().count,
    );
    expect(hostPendingReviewsAfterEvaluation).toBe(0);
    const participantStillBlocked = await post(stub, "review-participant", {
      action: "join", bossId: "participant-review-pending",
    });
    expect(participantStillBlocked.statusCode).toBe(409);

    const participantEvaluation = await post(stub, "review-participant", {
      action: "evaluateHost",
      sessionId,
      entered: true,
      reason: null,
      rating: 10,
    });
    expect(participantEvaluation).toMatchObject({
      statusCode: 200,
      body: { status: "SAVED", discrepancy: true },
    });

    const duplicate = await post(stub, "review-participant", {
      action: "evaluateHost",
      sessionId,
      entered: true,
      reason: null,
      rating: 10,
    });
    expect(duplicate.body.duplicate).toBe(true);

    const records = await runInDurableObject(stub, (_instance, state) => ({
      host: state.storage.sql.exec<{ participated: number; reason: string }>(
        "SELECT participated,reason FROM host_participant_reviews WHERE session_id=? AND participant_uid=?",
        sessionId,
        "review-participant",
      ).toArray(),
      participant: state.storage.sql.exec<{ entered: number; rating: number }>(
        "SELECT entered,rating FROM participant_host_reviews WHERE session_id=? AND participant_uid=?",
        sessionId,
        "review-participant",
      ).toArray(),
      discrepancies: state.storage.sql.exec<{ host_participated: number; participant_entered: number }>(
        "SELECT host_participated,participant_entered FROM evaluation_discrepancies WHERE session_id=? AND participant_uid=?",
        sessionId,
        "review-participant",
      ).toArray(),
    }));
    expect(records.host[0]).toMatchObject({ participated: 0, reason: "No entró a la incursión" });
    expect(records.participant[0]).toMatchObject({ entered: 1, rating: 10 });
    expect(records.discrepancies[0]).toMatchObject({
      host_participated: 0,
      participant_entered: 1,
    });

    const participantStatus = await post(stub, "review-participant", { action: "myStatus" });
    const participantTicket = (participantStatus.body.tickets as Array<Record<string, unknown>>)[0];
    expect(participantTicket?.sessionStatus).toBe("COMPLETED");
    expect(participantTicket?.participantReviewSubmitted).toBe(true);

    const hostCanJoinAgain = await post(stub, "review-host", {
      action: "join",
      bossId: "kyogre",
    });
    expect(hostCanJoinAgain.statusCode).toBe(200);
    const participantCanJoinAgain = await post(stub, "review-participant", {
      action: "host",
      bossId: "groudon",
      requiredParticipants: 1,
    });
    expect(participantCanJoinAgain.statusCode).toBe(200);

    const snapshotResponse = await stub.fetch("https://queue.test/api/queue", {
      headers: { "x-authenticated-uid": "review-host" },
    });
    const snapshot = await snapshotResponse.json() as {
      topRaids: Array<{ bossId: string; activeRoomsCount: number }>;
    };
    expect(snapshot.topRaids.some((room) => room.bossId === "mewtwo")).toBe(false);
  });

  it("asigna en cuanto hay un primer entrenador y completa la sala progresivamente", async () => {
    await post(stub, "host-partial", {
      action: "host", bossId: "lugia-partial", requiredParticipants: 3,
      weather: "VIENTO", gymTeam: "VALOR",
    });
    const waiting = await post(stub, "host-partial", { action: "myStatus" });
    const waitingTicket = (waiting.body.tickets as Array<Record<string, unknown>>)[0];
    expect(waitingTicket?.status).toBe("WAITING");
    expect(waitingTicket?.queuePosition).toBe(1);
    const waitingSnapshot = await (await stub.fetch("https://queue.test/api/queue", {
      headers: { "x-authenticated-uid": "host-partial" },
    })).json() as { topRaids: Array<{ bossId: string; activeRoomsCount: number }> };
    expect(waitingSnapshot.topRaids[0]).toMatchObject({ bossId: "lugia-partial", activeRoomsCount: 1 });

    await post(stub, "first-partial-trainer", { action: "join", bossId: "lugia-partial" });
    const hostAfterFirst = await post(stub, "host-partial", { action: "myStatus" });
    const hostTicket = (hostAfterFirst.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(hostTicket?.status).toBe("ASSIGNED");
    expect((hostTicket?.participants as unknown[])).toHaveLength(1);
    expect(hostTicket?.weather).toBe("VIENTO");
    expect(hostTicket?.gymTeam).toBe("VALOR");

    const trainerStatus = await post(stub, "second-partial-trainer", { action: "join", bossId: "lugia-partial" });
    expect(trainerStatus.body.status).toBe("ASSIGNED");
    const updatedHost = await post(stub, "host-partial", { action: "myStatus" });
    const updatedTicket = (updatedHost.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect((updatedTicket?.participants as unknown[])).toHaveLength(2);

    const snapshot = await (await stub.fetch("https://queue.test/api/queue", {
      headers: { "x-authenticated-uid": "host-partial" },
    })).json() as { topRaids: Array<{ bossId: string; activeRoomsCount: number }> };
    expect(snapshot.topRaids[0]).toMatchObject({ bossId: "lugia-partial", activeRoomsCount: 1 });
  });

  it("cuenta solo salas en espera o activas con solicitudes de amistad pendientes", async () => {
    const bossId = "open-room-counter";
    await post(stub, "counter-host", {
      action: "host", bossId, requiredParticipants: 1,
    });

    const waitingSnapshot = await (await stub.fetch("https://queue.test/api/queue", {
      headers: { "x-authenticated-uid": "counter-host" },
    })).json() as {
      bosses: Array<{ bossId: string; openRoomsCount: number }>;
      topRaids: Array<{ bossId: string; activeRoomsCount: number }>;
    };
    expect(waitingSnapshot.bosses.find((item) => item.bossId === bossId)?.openRoomsCount).toBe(1);

    const joined = await post(stub, "counter-trainer", { action: "join", bossId });
    expect(joined.body.status).toBe("ASSIGNED");
    const activeSnapshot = await (await stub.fetch("https://queue.test/api/queue", {
      headers: { "x-authenticated-uid": "counter-host" },
    })).json() as {
      bosses: Array<{ bossId: string; openRoomsCount: number }>;
      topRaids: Array<{ bossId: string; activeRoomsCount: number }>;
    };
    expect(activeSnapshot.bosses.find((item) => item.bossId === bossId)?.openRoomsCount).toBe(1);

    const confirmation = await post(stub, "counter-trainer", {
      action: "confirmFriendRequest", ticketId: joined.body.ticketId,
    });
    expect(confirmation.body.status).toBe("CONFIRMED");
    const confirmedSnapshot = await (await stub.fetch("https://queue.test/api/queue", {
      headers: { "x-authenticated-uid": "counter-host" },
    })).json() as {
      bosses: Array<{ bossId: string; openRoomsCount: number }>;
      topRaids: Array<{ bossId: string; activeRoomsCount: number }>;
    };
    expect(confirmedSnapshot.bosses.find((item) => item.bossId === bossId)?.openRoomsCount ?? 0).toBe(0);
    expect(confirmedSnapshot.topRaids.some((item) => item.bossId === bossId)).toBe(false);

    const closed = await post(stub, "counter-host", {
      action: "invitationSent", sessionId: confirmation.body.sessionId,
    });
    expect(closed.body.status).toBe("CLOSED");
  });

  it("mantiene la sala incompleta en posición 1 aunque los participantes entren y salgan", async () => {
    const bossId = "priority-room-position";
    await post(stub, "priority-host-one", {
      action: "host", bossId, requiredParticipants: 2,
    });

    const initialHost = (await post(stub, "priority-host-one", { action: "myStatus" }))
      .body.tickets as Array<Record<string, unknown>>;
    expect(initialHost.find((ticket) => ticket.kind === "HOST")?.queuePosition).toBe(1);

    await post(stub, "priority-participant-one", { action: "join", bossId });
    const hostAfterJoin = (await post(stub, "priority-host-one", { action: "myStatus" }))
      .body.tickets as Array<Record<string, unknown>>;
    const firstRoom = hostAfterJoin.find((ticket) => ticket.kind === "HOST");
    expect(firstRoom?.status).toBe("ASSIGNED");
    expect(firstRoom?.queuePosition).toBe(1);

    await post(stub, "priority-host-two", {
      action: "host", bossId, requiredParticipants: 1,
    });
    const secondHostBeforeLeave = (await post(stub, "priority-host-two", { action: "myStatus" }))
      .body.tickets as Array<Record<string, unknown>>;
    expect(secondHostBeforeLeave.find((ticket) => ticket.kind === "HOST")?.queuePosition).toBe(2);

    const participantStatus = (await post(stub, "priority-participant-one", { action: "myStatus" }))
      .body.tickets as Array<Record<string, unknown>>;
    const participantTicket = participantStatus.find((ticket) => ticket.kind === "TRAINER");
    await post(stub, "priority-participant-one", {
      action: "leave", ticketId: participantTicket?.ticketId,
    });

    const hostAfterLeave = (await post(stub, "priority-host-one", { action: "myStatus" }))
      .body.tickets as Array<Record<string, unknown>>;
    const roomAfterLeave = hostAfterLeave.find((ticket) => ticket.kind === "HOST");
    expect(roomAfterLeave?.status).toBe("ASSIGNED");
    expect(roomAfterLeave?.queuePosition).toBe(1);
    expect(roomAfterLeave?.participants).toHaveLength(0);

    const secondHostStillWaiting = (await post(stub, "priority-host-two", { action: "myStatus" }))
      .body.tickets as Array<Record<string, unknown>>;
    expect(secondHostStillWaiting.find((ticket) => ticket.kind === "HOST")?.queuePosition).toBe(2);

    const replacementOne = await post(stub, "priority-replacement-one", { action: "join", bossId });
    expect(replacementOne.body.status).toBe("ASSIGNED");
    const replacementTwo = await post(stub, "priority-replacement-two", { action: "join", bossId });
    expect(replacementTwo.body.status).toBe("ASSIGNED");

    const completedFirstRoom = (await post(stub, "priority-host-one", { action: "myStatus" }))
      .body.tickets as Array<Record<string, unknown>>;
    const fullRoom = completedFirstRoom.find((ticket) => ticket.kind === "HOST");
    expect(fullRoom?.participants).toHaveLength(2);
    expect(fullRoom?.queuePosition).toBeNull();

    const secondHostAfterFill = (await post(stub, "priority-host-two", { action: "myStatus" }))
      .body.tickets as Array<Record<string, unknown>>;
    expect(secondHostAfterFill.find((ticket) => ticket.kind === "HOST")?.queuePosition).toBe(1);
    expect(secondHostAfterFill.find((ticket) => ticket.kind === "HOST")?.status).toBe("WAITING");
  });

  it("al cancelar el anfitrión devuelve los participantes a prioridad sin perder su ticket", async () => {
    const joined = await post(stub, "cancel-participant", { action: "join", bossId: "rayquaza-cancel" });
    await post(stub, "cancel-host", {
      action: "host", bossId: "rayquaza-cancel", requiredParticipants: 2,
    });
    const before = await post(stub, "cancel-participant", { action: "myStatus" });
    const participantTicket = (before.body.tickets as Array<Record<string, unknown>>)[0];
    expect(participantTicket?.status).toBe("ASSIGNED");

    const hostStatus = await post(stub, "cancel-host", { action: "myStatus" });
    const hostTicket = (hostStatus.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    const cancelled = await post(stub, "cancel-host", {
      action: "cancelRoom", sessionId: hostTicket?.sessionId,
    });
    expect(cancelled.body.status).toBe("CANCELLED");

    const after = await post(stub, "cancel-participant", { action: "myStatus" });
    const returnedTicket = (after.body.tickets as Array<Record<string, unknown>>)[0];
    expect(returnedTicket?.ticketId).toBe(joined.body.ticketId);
    expect(returnedTicket?.status).toBe("PRIORITY");
    expect(returnedTicket?.sessionId).toBeUndefined();
  });

  it("cierra la sesión cuando el anfitrión confirma que envió la invitación", async () => {
    await post(stub, "trainer-close", { action: "join", bossId: "kyogre" });
    await post(stub, "host-close", {
      action: "host",
      bossId: "kyogre",
      requiredParticipants: 1,
    });

    const before = await post(stub, "host-close", { action: "myStatus" });
    const tickets = before.body.tickets as Array<Record<string, unknown>>;
    const host = tickets.find((ticket) => ticket.kind === "HOST");
    expect(host?.status).toBe("ASSIGNED");
    const participantBeforeClose = await post(stub, "trainer-close", { action: "myStatus" });
    const participantTicket = (participantBeforeClose.body.tickets as Array<Record<string, unknown>>)[0];
    await post(stub, "trainer-close", {
      action: "confirmFriendRequest",
      ticketId: participantTicket?.ticketId,
    });

    const closed = await post(stub, "host-close", {
      action: "invitationSent",
      sessionId: host?.sessionId,
    });
    expect(closed.body.status).toBe("CLOSED");

    const after = await post(stub, "trainer-close", { action: "myStatus" });
    const trainerTickets = after.body.tickets as Array<Record<string, unknown>>;
    expect(trainerTickets[0]?.status).toBe("CLOSED");
  });
  it("inicia los 180 segundos solo cuando todos los participantes asignados confirman", async () => {
    await post(stub, "all-confirm-host", {
      action: "host", bossId: "all-confirm-boss", requiredParticipants: 2,
    });
    await post(stub, "all-confirm-one", { action: "join", bossId: "all-confirm-boss" });
    await post(stub, "all-confirm-two", { action: "join", bossId: "all-confirm-boss" });

    const hostBefore = await post(stub, "all-confirm-host", { action: "myStatus" });
    const hostTicket = (hostBefore.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(hostTicket?.status).toBe("ASSIGNED");
    expect((hostTicket?.participants as unknown[])).toHaveLength(2);
    expect(hostTicket?.hostDeadline).toBe(0);

    const firstStatus = await post(stub, "all-confirm-one", { action: "myStatus" });
    const firstTicket = (firstStatus.body.tickets as Array<Record<string, unknown>>)[0];
    const firstConfirmation = await post(stub, "all-confirm-one", {
      action: "confirmFriendRequest", ticketId: firstTicket?.ticketId,
    });
    expect(firstConfirmation).toMatchObject({
      statusCode: 200,
      body: { status: "CONFIRMED", hostDeadline: 0, waitingForOtherConfirmations: true },
    });

    const hostAfterFirst = await post(stub, "all-confirm-host", { action: "myStatus" });
    const hostAfterFirstTicket = (hostAfterFirst.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(hostAfterFirstTicket?.hostDeadline).toBe(0);

    const secondStatus = await post(stub, "all-confirm-two", { action: "myStatus" });
    const secondTicket = (secondStatus.body.tickets as Array<Record<string, unknown>>)[0];
    const secondConfirmation = await post(stub, "all-confirm-two", {
      action: "confirmFriendRequest", ticketId: secondTicket?.ticketId,
    });
    expect(secondConfirmation.statusCode).toBe(200);
    expect(secondConfirmation.body.waitingForOtherConfirmations).toBe(false);
    expect(secondConfirmation.body.hostDeadline).toBeGreaterThan(Date.now() + 179_000);

    const hostAfterAll = await post(stub, "all-confirm-host", { action: "myStatus" });
    const hostAfterAllTicket = (hostAfterAll.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(hostAfterAllTicket?.hostDeadline).toBeGreaterThan(Date.now() + 179_000);
  });

  it("no inicia el plazo del anfitrión mientras falten plazas aunque los asignados ya confirmaron", async () => {
    await post(stub, "incomplete-host", {
      action: "host", bossId: "incomplete-room", requiredParticipants: 2,
    });
    await post(stub, "incomplete-one", { action: "join", bossId: "incomplete-room" });

    const firstStatus = await post(stub, "incomplete-one", { action: "myStatus" });
    const firstTicket = (firstStatus.body.tickets as Array<Record<string, unknown>>)[0];
    const firstConfirmation = await post(stub, "incomplete-one", {
      action: "confirmFriendRequest", ticketId: firstTicket?.ticketId,
    });
    expect(firstConfirmation.statusCode).toBe(200);
    expect(firstConfirmation.body.hostDeadline).toBe(0);

    const hostAfterFirst = await post(stub, "incomplete-host", { action: "myStatus" });
    const partialRoom = (hostAfterFirst.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(partialRoom?.sessionStatus).toBe("ACTIVE");
    expect(partialRoom?.hostDeadline).toBe(0);
    expect(partialRoom?.participants).toHaveLength(1);

    const prematureClose = await post(stub, "incomplete-host", {
      action: "invitationSent", sessionId: partialRoom?.sessionId,
    });
    expect(prematureClose.statusCode).toBe(409);
    expect(String(prematureClose.body.error)).toContain("todos los participantes deben confirmar");

    await post(stub, "incomplete-two", { action: "join", bossId: "incomplete-room" });
    const secondStatus = await post(stub, "incomplete-two", { action: "myStatus" });
    const secondTicket = (secondStatus.body.tickets as Array<Record<string, unknown>>)[0];
    const secondConfirmation = await post(stub, "incomplete-two", {
      action: "confirmFriendRequest", ticketId: secondTicket?.ticketId,
    });
    expect(secondConfirmation.statusCode).toBe(200);
    expect(secondConfirmation.body.hostDeadline).toBeGreaterThan(Date.now() + 179_000);

    const fullRoomStatus = await post(stub, "incomplete-host", { action: "myStatus" });
    const fullRoom = (fullRoomStatus.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(fullRoom?.sessionStatus).toBe("ACTIVE");
    expect(fullRoom?.participants).toHaveLength(2);
    expect(fullRoom?.hostDeadline).toBeGreaterThan(Date.now() + 179_000);
  });


  it("notifica al anfitrión cuando un participante confirma que envió la solicitud de amistad", async () => {
    await post(stub, "friend-host", {
      action: "host", bossId: "friend-notice-boss", requiredParticipants: 1,
    });
    const joined = await post(stub, "friend-participant", {
      action: "join", bossId: "friend-notice-boss",
    });
    expect(joined.statusCode).toBe(200);

    await runInDurableObject(stub, (_instance, state) => {
      state.storage.sql.exec("DELETE FROM pending_push_notifications");
    });

    const confirmed = await post(stub, "friend-participant", {
      action: "confirmFriendRequest", ticketId: String(joined.body.ticketId),
    });
    expect(confirmed).toMatchObject({
      statusCode: 200,
      body: { status: "CONFIRMED" },
    });

    const pending = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{
        recipient_uid: string; notification_type: string; title: string; body: string;
      }>(
        "SELECT recipient_uid,notification_type,title,body FROM pending_push_notifications",
      ).toArray(),
    );
    expect(pending).toEqual([expect.objectContaining({
      recipient_uid: "friend-host",
      notification_type: "friend_request_sent",
      title: "Solicitud de amistad enviada",
    })]);

    const duplicate = await post(stub, "friend-participant", {
      action: "confirmFriendRequest", ticketId: String(joined.body.ticketId),
    });
    expect(duplicate.body.duplicate).toBe(true);
    const afterDuplicate = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ count: number }>(
        "SELECT COUNT(*) AS count FROM pending_push_notifications",
      ).one(),
    );
    expect(afterDuplicate.count).toBe(1);
  });

  it("notifica a todos los participantes confirmados cuando el anfitrión envía la invitación", async () => {
    await post(stub, "invite-host", {
      action: "host", bossId: "invite-notice-boss", requiredParticipants: 2,
    });
    const first = await post(stub, "invite-participant-one", {
      action: "join", bossId: "invite-notice-boss",
    });
    const second = await post(stub, "invite-participant-two", {
      action: "join", bossId: "invite-notice-boss",
    });
    expect(first.statusCode).toBe(200);
    expect(second.statusCode).toBe(200);

    await post(stub, "invite-participant-one", {
      action: "confirmFriendRequest", ticketId: String(first.body.ticketId),
    });
    await post(stub, "invite-participant-two", {
      action: "confirmFriendRequest", ticketId: String(second.body.ticketId),
    });

    const hostStatus = await post(stub, "invite-host", { action: "myStatus" });
    const hostTicket = (hostStatus.body.tickets as Array<Record<string, unknown>>)
      .find((ticket) => ticket.kind === "HOST");
    expect(hostTicket?.sessionId).toBeTruthy();

    await runInDurableObject(stub, (_instance, state) => {
      state.storage.sql.exec("DELETE FROM pending_push_notifications");
    });

    const sent = await post(stub, "invite-host", {
      action: "invitationSent", sessionId: String(hostTicket?.sessionId),
    });
    expect(sent).toMatchObject({ statusCode: 200, body: { status: "CLOSED" } });

    const pending = await runInDurableObject(stub, (_instance, state) =>
      state.storage.sql.exec<{ recipient_uid: string; notification_type: string }>(
        "SELECT recipient_uid,notification_type FROM pending_push_notifications ORDER BY recipient_uid",
      ).toArray(),
    );
    expect(pending).toEqual([
      { recipient_uid: "invite-participant-one", notification_type: "raid_invitation_sent" },
      { recipient_uid: "invite-participant-two", notification_type: "raid_invitation_sent" },
    ]);
    expect(pending.some((item) => item.recipient_uid === "invite-host")).toBe(false);
  });

});
