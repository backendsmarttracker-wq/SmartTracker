export type RealtimeTopics = { telemetry: string[]; alerts: string[]; locations: string[] };
export type RealtimeSession = { ticket: string; topics: RealtimeTopics };

function topicList(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === "string" && item.startsWith("/topic/")) : [];
}

/** Short-lived socket ticket plus the destinations this viewer may subscribe to (fleet-wide topics are root-only). */
export async function realtimeSession(admin = false): Promise<RealtimeSession> {
  const response = await fetch(`/api/realtime-ticket${admin ? "?admin=true" : ""}`, { method: "POST", cache: "no-store" });
  if (!response.ok) throw Error("Realtime connection is unavailable");
  const body = await response.json();
  if (typeof body.ticket !== "string") throw Error("Realtime authentication is unavailable");
  const topics = body.topics ?? {};
  return { ticket: body.ticket, topics: { telemetry: topicList(topics.telemetry), alerts: topicList(topics.alerts), locations: topicList(topics.locations) } };
}

export async function realtimeTicket(admin = false): Promise<string> {
  return (await realtimeSession(admin)).ticket;
}

/** STOMP SUBSCRIBE frames for a list of destinations, with stable ids derived from a prefix. */
export function subscribeFrames(prefix: string, topics: string[]): string[] {
  return topics.map((topic, index) => `SUBSCRIBE\nid:${prefix}-${index}\ndestination:${topic}\n\n\0`);
}
