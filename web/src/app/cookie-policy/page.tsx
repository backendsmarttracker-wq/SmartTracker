import type { Metadata } from "next";
import { LegalPage } from "../legalPage";

export const metadata: Metadata = {
  title: "Cookie Policy | Smart Tracker Telematics",
  description: "The cookies and browser storage the Smart Tracker website and platform use, and why.",
};

export default function CookiePolicyPage() {
  return (
    <LegalPage
      title="Cookie Policy"
      subtitle="The cookies and browser storage Smart Tracker uses, and why. We use only what the service needs to work and stay secure."
      sections={[
        {
          title: "What cookies are",
          body: [
            "Cookies are small files a website stores in your browser. Browsers can also keep information in local storage. Both let a site remember you between pages and visits.",
          ],
        },
        {
          title: "Essential cookies",
          body: [
            "When you sign in, we set secure session cookies that keep you signed in and protect your account. They are marked secure and HTTP-only, so page scripts cannot read them, and they are removed when you sign out or the session expires. The platform cannot work without them.",
          ],
        },
        {
          title: "Preferences stored on your device",
          body: [
            "The platform remembers interface choices such as light or dark theme, sidebar colour, map style and table settings in your browser's local storage. This stays on your device and is not used to track you.",
          ],
        },
        {
          title: "No advertising or analytics cookies",
          body: [
            "We do not use advertising cookies, and we do not use third-party analytics cookies to follow you across websites.",
          ],
        },
        {
          title: "Maps and other services",
          body: [
            "Map tiles are loaded from map providers, which receive your IP address and the map area being viewed, as any website you load content from would. They may apply their own policies.",
          ],
        },
        {
          title: "Managing cookies",
          body: [
            "You can delete or block cookies in your browser settings. If you block essential cookies you will not be able to sign in. Clearing your browser's site data also resets saved preferences.",
          ],
        },
        {
          title: "Changes to this policy",
          body: [
            "If we start using other cookies, we will update this policy first and ask for consent where the law requires it.",
          ],
        },
      ]}
    />
  );
}
