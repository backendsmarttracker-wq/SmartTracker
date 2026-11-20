/** SIM numbers imported from older systems can carry invisible direction marks and stray spaces. */
export function cleanSim(value?: string | null) {
  return String(value ?? "")
    .replace(/[​-‏‪-‮⁦-⁩﻿]/g, "")
    .replace(/\s+/g, " ")
    .trim();
}

/** Only show a carrier that looks like a network name (some imported rows hold an email address instead). */
export function cleanCarrier(value?: string | null) {
  const text = cleanSim(value);
  return text && !text.includes("@") ? text : "";
}
