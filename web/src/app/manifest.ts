import type { MetadataRoute } from "next";

/** Lets phones install Smart Tracker to the home screen, where it opens full screen like an app. */
export default function manifest(): MetadataRoute.Manifest {
  return {
    id: "/app",
    name: "Smart Tracker",
    short_name: "Smart Tracker",
    description: "Track, monitor and manage your vehicles, assets, fuel and drivers.",
    start_url: "/app/map",
    scope: "/",
    display: "standalone",
    background_color: "#f4f8fa",
    theme_color: "#f4f8fa",
    icons: [
      { src: "/logo-192.png", sizes: "192x192", type: "image/png" },
      { src: "/logo-512.png", sizes: "512x512", type: "image/png" },
      { src: "/logo-maskable-512.png", sizes: "512x512", type: "image/png", purpose: "maskable" },
    ],
  };
}
