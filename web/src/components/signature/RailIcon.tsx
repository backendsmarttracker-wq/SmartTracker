import type { IconType } from "react-icons";
import {
  PiBroadcastDuotone,
  PiChartBarDuotone,
  PiClockCounterClockwiseDuotone,
  PiGasPumpDuotone,
  PiGearSixDuotone,
  PiHeadsetDuotone,
  PiMapTrifoldDuotone,
  PiShieldCheckDuotone,
  PiSquaresFourDuotone,
  PiVideoCameraDuotone,
  PiWrenchDuotone,
} from "react-icons/pi";
import Icon from "./Icon";

const icons: Record<string, IconType> = {
  dashboard: PiSquaresFourDuotone,
  map: PiMapTrifoldDuotone,
  radar: PiBroadcastDuotone,
  history: PiClockCounterClockwiseDuotone,
  fuel: PiGasPumpDuotone,
  video: PiVideoCameraDuotone,
  tool: PiWrenchDuotone,
  chart: PiChartBarDuotone,
  report: PiChartBarDuotone,
  settings: PiGearSixDuotone,
  help: PiHeadsetDuotone,
  shield: PiShieldCheckDuotone,
};

/** Two-tone sidebar icon: the outline takes the text colour, the fill a soft tint of it. */
export default function RailIcon({ name }: { name: string }) {
  const Component = icons[name];
  return Component ? <Component size={24} aria-hidden="true" /> : <Icon name={name} size={22} />;
}
