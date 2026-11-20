import type { Metadata } from "next";
import { LegalPage } from "../legalPage";

export const metadata: Metadata = {
  title: "Privacy Policy | Smart Tracker Telematics",
  description:
    "How Smart Tracker Telematics collects, uses, protects and shares account, vehicle, location, driver and camera data.",
};

export default function PrivacyPolicyPage() {
  return (
    <LegalPage
      title="Privacy Policy"
      subtitle="How we handle the account, vehicle, location, driver and camera information that flows through the Smart Tracker platform."
      sections={[
        {
          title: "Who we are and what this covers",
          body: [
            "Smart Tracker Telematics provides a fleet tracking platform: GPS trackers and dashcams installed in vehicles send data to our servers, and customers view it at smarttracker.cloud.",
            "This policy covers the platform, our website and our support channels. Our business customers (fleet owners and operators) decide which vehicles, drivers and users are tracked. For that fleet data, the customer is the controller and Smart Tracker processes it on the customer's behalf and instructions.",
          ],
        },
        {
          title: "Information we collect",
          body: ["Depending on the devices and features a customer uses, we process:"],
          points: [
            "Account details: names, email addresses, phone numbers, organisation, role and sign-in activity of platform users.",
            "Vehicle and device data: vehicle names and plates, tracker and SIM identifiers (IMEI, SIM number), device model and status.",
            "Location and telemetry: GPS position, speed, heading, ignition, battery and supply voltage, signal strength, odometer, fuel readings, trips, stops, geofence events and alerts.",
            "Driver information: where a customer assigns drivers, driver names, contact and licence details, and driving behaviour such as speeding and harsh events.",
            "Camera data: where dashcams are installed, video, images, audio (on devices that record it) and the safety events that trigger them.",
            "Commands and messages: remote commands sent to devices (such as engine cut-off), SMS used to configure devices, and email alert deliveries.",
            "Technical data: IP address, browser type and security logs from your use of the website and platform.",
          ],
        },
        {
          title: "How we use information",
          body: ["We use this information only to provide and protect the service:"],
          points: [
            "Showing live locations, history, trips, reports, dashboards and alerts to authorised users.",
            "Sending notifications and executing remote commands that authorised users request.",
            "Answering questions through the AI assistant, using only the data the requesting user is allowed to see.",
            "Supporting customers, investigating faults, keeping the platform secure and preventing misuse.",
            "Managing accounts, licences and billing, and meeting legal obligations.",
          ],
        },
        {
          title: "Location and driver monitoring",
          body: [
            "Vehicle tracking can reveal where people are and how they drive. Customers are responsible for having a lawful basis to track their vehicles and drivers, for informing drivers and passengers that vehicles are tracked and, where cameras are fitted, recorded, and for obtaining consent where the law requires it.",
            "Customers should not use Smart Tracker to monitor people covertly or outside working purposes where that is not lawful.",
          ],
        },
        {
          title: "Who can see your data",
          body: [
            "Fleet data is separated by account. Users only see the vehicles and accounts their administrator grants them, according to their role. When a device moves to another account, the new account cannot see the previous owner's history.",
            "We do not sell personal information. We share it only with service providers that help us run the platform, under appropriate obligations:",
          ],
          points: [
            "Server hosting for the platform and its database.",
            "Map tile providers, which receive the map area being viewed so that maps can be drawn.",
            "Email and SMS providers, to deliver alerts, account messages and device configuration messages.",
            "An AI model provider, when the AI assistant is enabled, to process the questions users ask and the data needed to answer them.",
          ],
        },
        {
          title: "Other disclosures",
          body: [
            "We may disclose information where the law requires it, to respond to valid requests from authorities, to protect people's safety, to investigate fraud or misuse, or as part of a business transfer, in which case this policy continues to apply.",
          ],
        },
        {
          title: "Security",
          body: [
            "Connections to the platform are encrypted, passwords are stored as one-way hashes, sensitive device credentials are encrypted, and access is limited by account and role. Engine cut-off and other high-risk commands require password confirmation. The servers are protected by firewalls and access is restricted to authorised staff.",
            "No system is completely secure. Use a strong, unique password, do not share accounts, and tell us promptly about any suspected unauthorised access.",
          ],
        },
        {
          title: "How long we keep data",
          body: [
            "We keep account data while the account is active. Location, telemetry, camera and alert history are kept for as long as the customer's service and settings require, and are then deleted or anonymised. Records we must keep for legal, security or dispute purposes are kept only for as long as needed.",
            "When a customer leaves, we can provide an export of their fleet data on request before deletion.",
          ],
        },
        {
          title: "Your rights",
          body: [
            "Depending on the law that applies to you, you may have the right to access, correct or delete your personal data, to object to or restrict its use, and to receive a copy of it. Drivers and other people tracked through a customer's fleet should usually contact that customer first, as the customer controls the data; we will help the customer respond.",
            "You can also contact us directly at support@smarttracker.cloud, and you may complain to your data protection authority.",
          ],
        },
        {
          title: "Cookies",
          body: [
            "The platform uses essential cookies to keep you signed in and protect your session. See our Cookie Policy for details.",
          ],
        },
        {
          title: "Changes to this policy",
          body: [
            "We may update this policy as the service changes. The date at the top shows the latest version, and we will tell customers about significant changes.",
          ],
        },
      ]}
    />
  );
}
