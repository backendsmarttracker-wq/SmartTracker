import { redirect } from "next/navigation";

// Not offered yet: custom fields had no storage behind them.
export default function CustomFieldsPage() {
  redirect("/app/settings");
}
