// Semantic accent hues for summary tiles. Values map to `[data-accent]` rules in
// signature.css: theme-aware accents on content and deep fills with white copy on primary metrics.
export type Accent = "blue" | "green" | "amber" | "red" | "teal" | "violet" | "slate";

export const accentIcon: Record<Accent, string> = {
  blue: "truck",
  green: "activity",
  amber: "history",
  red: "alert",
  teal: "fuel",
  violet: "tool",
  slate: "chart",
};

const rules: [RegExp, Accent][] = [
  [/\b(alerts?|overdue|offline|fail(ed|ures?)?|critical|violations?|harsh|speeding|faults?|expired|low|errors?)\b/i, "red"],
  [/\b(idle|idling|due|pending|open|warnings?|soon|drafts?|scheduled)\b/i, "amber"],
  [/\b(fuel|litres?|liters?|consumption|refuels?|drains?|energy|charg(e|ing))\b/i, "teal"],
  [/\b(moving|online|active|completed?|done|resolved|trips?|distance|mileage|km|healthy)\b/i, "green"],
  [/\b(maintenance|service|work orders?|repairs?|parts?|drivers?|scores?)\b/i, "violet"],
  [/\b(vehicles?|devices?|fleet|cameras?|streams?|total|assets?)\b/i, "blue"],
];
const fallback: Accent[] = ["blue", "teal", "violet", "green"];

export function accentFor(label: string, index = 0): Accent {
  return rules.find(([pattern]) => pattern.test(label))?.[1] ?? fallback[index % fallback.length];
}
