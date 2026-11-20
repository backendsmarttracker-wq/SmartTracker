import type { Metadata } from "next";
import { LegalPage } from "../legalPage";

export const metadata: Metadata = {
  title: "Terms of Service | Smart Tracker Telematics",
  description:
    "The terms that apply to using the Smart Tracker fleet tracking platform, devices, licences and remote commands.",
};

export default function TermsOfServicePage() {
  return (
    <LegalPage
      title="Terms of Service"
      subtitle="The rules for using the Smart Tracker platform, its tracking devices, licences and remote commands."
      sections={[
        {
          title: "Agreement",
          body: [
            "These terms apply to anyone who uses the Smart Tracker platform at smarttracker.cloud, its mobile and web interfaces, and its connected tracking devices. By signing in you agree to them. If you use Smart Tracker for an organisation, you confirm you may accept these terms for it. A signed agreement with your organisation takes priority where it differs.",
          ],
        },
        {
          title: "Accounts and users",
          body: [
            "Your organisation's administrator creates users and decides what each can see and do. Keep your sign-in details private, use a strong password and do not share accounts. You are responsible for activity under your account and must tell us promptly about any unauthorised use.",
          ],
        },
        {
          title: "Licences and subscriptions",
          body: [
            "Each tracked vehicle needs an active licence. The licence plan decides which features are available for that vehicle, such as live tracking, history, reports, fuel monitoring, video and the AI assistant. Features stop for a vehicle when its licence ends, until it is renewed.",
            "Prices, licence terms and payment terms are set out in your quotation, invoice or agreement.",
          ],
        },
        {
          title: "Devices, SIMs and installation",
          body: [
            "Tracking depends on correctly installed and configured hardware, a working SIM with an active data plan, mobile network coverage and GPS signal. Unless agreed otherwise, the customer is responsible for SIM plans and airtime, vehicle access for installation and maintenance, and keeping devices powered and connected.",
            "Positions can be delayed, missing or inaccurate because of network coverage, signal obstruction, tampering, power loss or device faults. Devices that lose coverage normally upload stored positions once they reconnect.",
          ],
        },
        {
          title: "Remote commands and engine cut-off",
          body: [
            "Some devices can stop or restore a vehicle's engine, or perform other actions remotely. These commands affect real vehicles and people, so:",
          ],
          points: [
            "Only authorised users may send them, and the platform asks for password confirmation for high-risk commands.",
            "Use engine cut-off only when it is safe and lawful to do so. Do not use it to stop a moving vehicle.",
            "A command is delivered only when the device is online, and a confirmation shown in the platform reflects what the device reported.",
            "You are responsible for the commands sent from your account and their consequences.",
          ],
        },
        {
          title: "Acceptable use",
          body: ["You must not:"],
          points: [
            "Track vehicles or people without a lawful basis, or without the notices and consents the law requires.",
            "Use the service to stalk, harass or unlawfully monitor anyone.",
            "Try to access other customers' data, probe or disrupt the platform, or get around licences or permissions.",
            "Reverse engineer, resell or copy the platform except as your agreement allows.",
          ],
        },
        {
          title: "Your data",
          body: [
            "Your fleet data belongs to your organisation. You give us permission to process it only to provide, secure and support the service, as described in our Privacy Policy. You can ask for an export of your data, and we delete it after your service ends, except where we must keep it by law.",
          ],
        },
        {
          title: "Demo account",
          body: [
            "The public demo shows simulated vehicles and sample data and is read-only. It is provided as-is for evaluation, may be reset or changed at any time, and must not be used for real operations.",
          ],
        },
        {
          title: "AI assistant",
          body: [
            "The AI assistant answers questions using the fleet data you are allowed to see. Its answers can be incomplete or wrong, so check important information in the reports before acting on it. Daily usage limits may apply.",
          ],
        },
        {
          title: "Availability and support",
          body: [
            "We work to keep the platform available and secure, but it may be interrupted by maintenance, upgrades, network problems or events outside our control. We try to schedule maintenance at quiet times and to keep data that devices store while the platform is unavailable. Contact support@smarttracker.cloud for help.",
          ],
        },
        {
          title: "Limitation of liability",
          body: [
            "Smart Tracker is a fleet management aid. It does not replace safe driving, physical security, insurance or emergency services. To the extent the law allows, we are not liable for indirect or consequential losses, lost profits, or losses caused by inaccurate or delayed tracking data, network or device failures, or commands sent from your account. Our total liability is limited to the fees you paid for the service in the twelve months before the claim, unless your agreement says otherwise. Nothing in these terms limits liability that cannot be limited by law.",
          ],
        },
        {
          title: "Suspension and ending the service",
          body: [
            "We may suspend access to protect the platform or other customers, if these terms are seriously breached, or if fees are overdue, and we will tell you where we can. You may stop using the service under the terms of your agreement.",
          ],
        },
        {
          title: "Changes to these terms",
          body: [
            "We may update these terms as the service develops. The date at the top shows the current version. If a change is significant we will tell customers before it takes effect, and continuing to use the service means you accept it.",
          ],
        },
      ]}
    />
  );
}
