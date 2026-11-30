"use client";

import { useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { clearSessionProfile } from "@/lib/sessionProfile";
import Image from "next/image";
import {
  LuMail,
  LuLockKeyhole,
  LuEye,
  LuEyeOff,
  LuCircleAlert,
  LuLoaderCircle,
  LuMapPinned,
  LuFuel,
  LuVideo,
  LuPlay,
  LuShieldCheck,
} from "react-icons/lu";
import BrandMark from "@/components/BrandMark";
import styles from "./login.module.css";

export default function LoginClient({ nextPath }: { nextPath: string }) {
  const [email, setEmail] = useState(""),
    [password, setPassword] = useState(""),
    [showPassword, setShowPassword] = useState(false),
    [submitting, setSubmitting] = useState(false),
    [error, setError] = useState(""),
    [forgot, setForgot] = useState(false),
    [demo, setDemo] = useState<{ email: string; password: string } | null>(null);
  useEffect(() => {
    // The demo button appears only while the server confirms a verified view-only demo user.
    const controller = new AbortController();
    fetch("/api/auth/demo-account", { cache: "no-store", signal: controller.signal })
      .then((response) => (response.ok ? response.json() : null))
      .then((body) => {
        if (body?.available && typeof body.email === "string" && typeof body.password === "string")
          setDemo({ email: body.email, password: body.password });
      })
      .catch(() => undefined);
    return () => controller.abort();
  }, []);
  function signIn(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void performLogin(email.trim(), password);
  }
  function tryDemo() {
    if (!demo) return;
    setEmail(demo.email);
    setPassword("");
    void performLogin(demo.email, demo.password);
  }
  async function performLogin(loginEmail: string, loginPassword: string) {
    if (submitting) return;
    setError("");
    setSubmitting(true);
    try {
      const response = await fetch("/api/auth/login", {
        method: "POST",
        credentials: "same-origin",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ email: loginEmail, password: loginPassword }),
      });
      if (!response.ok) {
        const body = await response.json().catch(() => null);
        setError(
          body?.message ?? "Sign-in failed. Check your email and password.",
        );
        return;
      }
      const session = await fetch("/api/auth/me", {
        cache: "no-store",
        credentials: "same-origin",
      });
      if (!session.ok) {
        setError(
          session.status === 401
            ? "Your sign-in could not be completed. Please try again."
            : "The server is temporarily unavailable. Please try again.",
        );
        return;
      }
      const safePath =
        nextPath.startsWith("/") &&
        !nextPath.startsWith("//") &&
        !/[\\\r\n]/.test(nextPath)
          ? nextPath
          : "/app/map";
      // A new sign-in must never render from the previous user's cached profile.
      clearSessionProfile();
      // Signing in lands on the live map unless the visitor was sent here from a specific page.
      window.location.replace(safePath || "/app/map");
    } catch {
      setError("Unable to connect. Check your connection and try again.");
    } finally {
      setSubmitting(false);
    }
  }
  return (
    <main className={styles.page}>
      <section
        className={styles.marketing}
        aria-labelledby="login-marketing-title"
      >
        <Image
          src="/login-wallpaper.webp"
          alt=""
          fill
          sizes="(max-width:860px) 0px,54vw"
          preload
          className={styles.wallpaper}
        />
        <Link
          href="/"
          className={styles.brand}
          aria-label="Smart Tracker Telematics home"
        >
          <BrandMark size={56} />
        </Link>
        <div className={styles.marketingCopy}>
          <h2 id="login-marketing-title">Your fleet.<br/>A clearer <em>perspective.</em></h2>
          <p>
            Track vehicles, monitor fuel and review safety events in one
            workspace.
          </p>
          <ul className={styles.features}>
            <li>
              <LuMapPinned />
              <span><strong>Live tracking</strong><small>Vehicle locations and operating status</small></span>
            </li>
            <li>
              <LuFuel />
              <span><strong>Fuel monitoring</strong><small>Consumption, refuels and unusual drops</small></span>
            </li>
            <li>
              <LuVideo />
              <span><strong>Video &amp; safety</strong><small>Camera events and driver performance</small></span>
            </li>
          </ul>
        </div>
        <p className={styles.marketingFooter}>Connected vehicles. Informed decisions.</p>
      </section>
      <section className={styles.formSide} aria-labelledby="login-page-title">
        <Link href="/" className={styles.backLink}>Back to website</Link>
        <div className={styles.card}>
          <div className={styles.cardBrand} aria-hidden="true">
            <BrandMark size={44} />
          </div>
          <header className={styles.cardHeader}>
            <h1 id="login-page-title">Welcome back</h1>
            <p className={styles.intro}>Sign in to your fleet.</p>
          </header>
          {error && (
            <p className={styles.error} role="alert" id="login-error">
              <LuCircleAlert aria-hidden="true" />
              {error}
            </p>
          )}
          <form
            onSubmit={signIn}
            className={styles.form}
            aria-busy={submitting}
          >
            <div className={styles.field}>
              <label htmlFor="login-email">Email address</label>
              <div className={styles.inputWrap}>
                <LuMail aria-hidden="true" />
                <input
                  id="login-email"
                  name="email"
                  type="email"
                  autoComplete="username"
                  required
                  autoCapitalize="none"
                  spellCheck={false}
                  value={email}
                  disabled={submitting}
                  onChange={(event) => {
                    setEmail(event.target.value);
                    setError("");
                  }}
                  placeholder="name@company.com"
                  aria-invalid={Boolean(error)}
                  aria-describedby={error ? "login-error" : undefined}
                />
              </div>
            </div>
            <div className={styles.field}>
              <div className={styles.labelRow}>
                <label htmlFor="login-password">Password</label>
                <button type="button" className={styles.forgot} aria-expanded={forgot} aria-controls="login-forgot" onClick={() => setForgot((value) => !value)}>
                  Forgot password?
                </button>
              </div>
              <div className={styles.inputWrap}>
                <LuLockKeyhole aria-hidden="true" />
                <input
                  id="login-password"
                  name="password"
                  type={showPassword ? "text" : "password"}
                  autoComplete="current-password"
                  required
                  value={password}
                  disabled={submitting}
                  onChange={(event) => {
                    setPassword(event.target.value);
                    setError("");
                  }}
                  placeholder="Enter your password"
                  aria-invalid={Boolean(error)}
                  aria-describedby={error ? "login-error" : undefined}
                />
                <button
                  type="button"
                  className={styles.passwordToggle}
                  onClick={() => setShowPassword((value) => !value)}
                  aria-label={showPassword ? "Hide password" : "Show password"}
                  aria-pressed={showPassword}
                >
                  {showPassword ? <LuEyeOff /> : <LuEye />}
                </button>
              </div>
            </div>
            {forgot && (
              <p className={styles.forgotNote} id="login-forgot" role="status">
                Your account administrator can set a new password for you. No administrator? Email{" "}
                <a href="mailto:support@smarttracker.cloud?subject=Password%20reset">support@smarttracker.cloud</a>.
              </p>
            )}
            <button
              className={styles.submit}
              type="submit"
              disabled={submitting}
            >
              {submitting ? (
                <>
                  <LuLoaderCircle
                    className={styles.spinner}
                    aria-hidden="true"
                  />
                  Signing in…
                </>
              ) : (
                <>
                  Sign in
                </>
              )}
            </button>
          </form>
          {demo && (
            <>
              <p className={styles.divider}><span>or</span></p>
              <button
                type="button"
                className={styles.demoButton}
                onClick={tryDemo}
                disabled={submitting}
              >
                <LuPlay aria-hidden="true" />
                Try demo account
              </button>
            </>
          )}
          <p className={styles.secure}>
            <LuShieldCheck aria-hidden="true" />
            Protected by an encrypted connection
          </p>
          <p className={styles.cardCopyright}>
            © {new Date().getFullYear()} Smart Tracker Telematics. All rights reserved.
            <span className={styles.legalLinks}>
              <Link href="/privacy-policy">Privacy</Link>
              <span aria-hidden="true">·</span>
              <Link href="/terms-of-service">Terms</Link>
            </span>
          </p>
        </div>
      </section>
    </main>
  );
}
