/** Email recipient helpers shared by the schedule form and the contact book. Mirrors the server's RecipientRules. */
export type RecipientSuggestion = { type: "USER" | "CONTACT"; id: string; name: string; email: string; detail?: string | null; organisationId?: string | null };
export type RecipientField = "to" | "cc" | "bcc";
export const FIELD_LABEL: Record<RecipientField, string> = { to: "To", cc: "Cc", bcc: "Bcc" };

const LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
const ADDRESS = new RegExp(`^[^\\s@"<>(),;:\\\\\\[\\]]{1,64}@${LABEL}(?:\\.${LABEL})*\\.(?:[A-Za-z]{2,63}|xn--[A-Za-z0-9-]{1,59})$`);

export function isEmail(value: string) {
  return value.length <= 254 && ADDRESS.test(value);
}
export const emailKey = (value: string) => value.trim().toLowerCase();

/**
 * Splits pasted or typed text into addresses. Accepts comma, semicolon and line separated lists, "Name <address>"
 * entries and mailto: links, as copied from mail clients and spreadsheets.
 */
export function parseAddresses(text: string): { email: string; name?: string }[] {
  const result: { email: string; name?: string }[] = [];
  const pattern = /("[^"]*"|[^,;\n\r])+/g;
  for (const match of text.matchAll(pattern)) {
    const part = match[0].trim();
    if (!part) continue;
    const angle = part.match(/^(.*)<([^<>]+)>\s*$/);
    if (angle) {
      const name = angle[1].trim().replace(/^"|"$/g, "").trim();
      result.push({ email: angle[2].trim().replace(/^mailto:/i, ""), ...(name ? { name } : {}) });
    } else result.push({ email: part.replace(/^mailto:/i, "").replace(/^"|"$/g, "").trim() });
  }
  return result.filter((item) => item.email);
}

export const recipientSummary = (count: number) => `${count} recipient${count === 1 ? "" : "s"}`;
