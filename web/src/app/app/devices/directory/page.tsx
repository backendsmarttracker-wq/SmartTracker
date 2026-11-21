import { redirect } from "next/navigation";

// The vehicle register (server-paged, editable) replaced the old local-only directory.
export default function VehicleDirectoryPage() {
  redirect("/app/control/vehicles");
}
