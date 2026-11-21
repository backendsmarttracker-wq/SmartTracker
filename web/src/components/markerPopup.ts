import type { MarkerData } from "./MapboxMap";

/** Resolves a marker's card markup; lazy builders run only when that vehicle's card is shown. */
export function popupHtmlOf(marker: Pick<MarkerData, "popupHtml">) {
  return typeof marker.popupHtml === "function" ? marker.popupHtml() : marker.popupHtml;
}
