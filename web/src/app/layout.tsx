import type { Metadata, Viewport } from "next";
import localFont from "next/font/local";
import { headers } from "next/headers";
import BrowserSessionCleanup from '@/components/BrowserSessionCleanup';
import FloatingChatSupport from "./FloatingChatSupport";
import "./globals.css";

const inter = localFont({
  src: "../../public/fonts/InterVariable.woff2",
  variable: "--font-inter",
  weight: "100 900",
  display: "swap",
});

export const metadata: Metadata = {
  title: "Smart Tracker",
  description:
    "Smart Tracker Telematics — the all-in-one platform to track, monitor, and manage your vehicles, assets, fuel, and drivers.",
  icons: {
    icon: "/favicon.png",
    shortcut: "/favicon.png",
    apple: "/logo-192.png",
  },
  appleWebApp: { capable: true, title: "Smart Tracker", statusBarStyle: "default" },
};

export const viewport: Viewport = {
  width: "device-width",
  initialScale: 1,
  // The workspace pads its own bars, so it may use the whole screen of an installed phone app.
  viewportFit: "cover",
  themeColor: [
    { media: "(prefers-color-scheme: light)", color: "#f4f8fa" },
    { media: "(prefers-color-scheme: dark)", color: "#060c1d" },
  ],
};

export default async function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  // A per-request CSP nonce requires dynamic rendering; never cache one user's nonce.
  await headers();
  return (
    <html
      lang="en"
      className={`${inter.variable} h-full antialiased`}
      data-scroll-behavior="smooth"
    >
      <body className="h-full flex flex-col">
        <BrowserSessionCleanup />
        {children}
        <FloatingChatSupport />
      </body>
    </html>
  );
}
