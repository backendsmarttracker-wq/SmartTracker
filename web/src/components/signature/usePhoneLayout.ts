"use client";
import { useSyncExternalStore } from "react";

/** The width below which the workspace becomes an app: tab bar, full-page map, separate fleet page. Matches the CSS. */
const PHONE = "(max-width: 860px)";

function subscribe(listener: () => void) {
  const query = window.matchMedia(PHONE);
  query.addEventListener("change", listener);
  return () => query.removeEventListener("change", listener);
}

export function usePhoneLayout() {
  return useSyncExternalStore(subscribe, () => window.matchMedia(PHONE).matches, () => false);
}
