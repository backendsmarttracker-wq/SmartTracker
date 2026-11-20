import Link from "next/link";
import BrandMark from "@/components/BrandMark";

type LegalSection = {
  title: string;
  body: string[];
  /** Optional list shown after the paragraphs. */
  points?: string[];
};

const DOCUMENTS = [
  { href: "/privacy-policy", label: "Privacy Policy" },
  { href: "/terms-of-service", label: "Terms of Service" },
  { href: "/cookie-policy", label: "Cookie Policy" },
];

const UPDATED = "20 November 2026";

function anchor(title: string) {
  return title
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/(^-|-$)/g, "");
}

export function LegalPage({
  title,
  subtitle,
  sections,
}: {
  title: string;
  subtitle: string;
  sections: LegalSection[];
}) {
  const current = DOCUMENTS.find((document) => document.label === title)?.href;
  return (
    <main className="min-h-screen bg-[#f8fafc] text-slate-900">
      <header className="sticky top-0 z-20 border-b border-white/10 bg-[#0b1c44]/95 backdrop-blur">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between gap-4 px-4 sm:px-6">
          <Link href="/" aria-label="Smart Tracker Telematics home" className="text-white">
            <BrandMark size={36} />
          </Link>
          <Link
            href="/login"
            className="rounded-lg bg-white px-4 py-2 text-sm font-semibold text-[#0b1c44] transition hover:bg-blue-50 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white"
          >
            Sign in
          </Link>
        </div>
      </header>

      <section className="bg-gradient-to-b from-[#0b1c44] to-[#12306e] px-4 pb-14 pt-12 text-white sm:px-6">
        <div className="mx-auto max-w-6xl">
          <p className="text-xs font-semibold uppercase tracking-[0.18em] text-blue-200">Legal</p>
          <h1 className="mt-3 text-3xl font-bold tracking-tight sm:text-4xl">{title}</h1>
          <p className="mt-4 max-w-2xl text-base leading-7 text-blue-100/90">{subtitle}</p>
          <p className="mt-5 text-sm text-blue-200">Last updated {UPDATED}</p>
          <nav aria-label="Legal documents" className="mt-8 flex flex-wrap gap-2">
            {DOCUMENTS.map((document) => (
              <Link
                key={document.href}
                href={document.href}
                aria-current={document.href === current ? "page" : undefined}
                className={
                  document.href === current
                    ? "rounded-full bg-white px-4 py-1.5 text-sm font-semibold text-[#0b1c44]"
                    : "rounded-full border border-white/25 px-4 py-1.5 text-sm font-medium text-white/90 transition hover:bg-white/10"
                }
              >
                {document.label}
              </Link>
            ))}
          </nav>
        </div>
      </section>

      <div className="mx-auto grid max-w-6xl gap-10 px-4 py-12 sm:px-6 lg:grid-cols-[220px_minmax(0,1fr)]">
        <aside className="hidden lg:block">
          <nav aria-label="On this page" className="sticky top-24">
            <p className="text-xs font-semibold uppercase tracking-wider text-slate-500">On this page</p>
            <ol className="mt-3 space-y-2 border-l border-slate-200">
              {sections.map((section, index) => (
                <li key={section.title}>
                  <a
                    href={`#${anchor(section.title)}`}
                    className="-ml-px block border-l border-transparent py-0.5 pl-3 text-sm text-slate-600 transition hover:border-blue-600 hover:text-blue-700"
                  >
                    {index + 1}. {section.title}
                  </a>
                </li>
              ))}
            </ol>
          </nav>
        </aside>

        <article className="min-w-0 rounded-2xl border border-slate-200 bg-white px-5 py-8 shadow-sm sm:px-10">
          {sections.map((section, index) => (
            <section
              key={section.title}
              id={anchor(section.title)}
              className="scroll-mt-24 border-b border-slate-100 py-7 first:pt-0 last:border-b-0 last:pb-0"
            >
              <h2 className="text-lg font-semibold text-slate-900">
                <span className="mr-2 text-blue-700">{index + 1}.</span>
                {section.title}
              </h2>
              <div className="mt-3 space-y-3 text-[15px] leading-7 text-slate-700">
                {section.body.map((paragraph) => (
                  <p key={paragraph}>{paragraph}</p>
                ))}
                {section.points && (
                  <ul className="list-disc space-y-1.5 pl-5 marker:text-blue-600">
                    {section.points.map((point) => (
                      <li key={point}>{point}</li>
                    ))}
                  </ul>
                )}
              </div>
            </section>
          ))}

          <div className="mt-8 rounded-xl bg-[#f1f5ff] p-5">
            <h2 className="text-base font-semibold text-slate-900">Questions about this document?</h2>
            <p className="mt-1.5 text-sm leading-6 text-slate-700">
              Contact Smart Tracker Telematics at{" "}
              <a href="mailto:support@smarttracker.cloud" className="font-semibold text-blue-700 hover:underline">
                support@smarttracker.cloud
              </a>
              .
            </p>
          </div>
        </article>
      </div>

      <footer className="border-t border-slate-200 bg-white px-4 py-6 text-center text-xs text-slate-500 sm:px-6">
        © {new Date().getFullYear()} Smart Tracker Telematics. All rights reserved.
      </footer>
    </main>
  );
}
