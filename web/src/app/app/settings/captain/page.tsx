import { redirect } from "next/navigation";

// Not offered yet: the configuration screen had no saved settings behind it.
export default function CaptainConfigurationsPage() {
  redirect("/app/settings");
}
