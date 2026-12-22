import { useEffect, useState, type MouseEvent } from "react";
import { Link } from "react-router-dom";
import { ArrowUp, ArrowUpRight, Check, FileCheck2, Mic2 } from "lucide-react";
import darkWordmark from "../../shared/assets/schriftzug-dunkel.svg";
import instagram from "../../shared/assets/werkmundo-instagram.svg";
import linkedin from "../../shared/assets/werkmundo-linkedin.svg";
import tiktok from "../../shared/assets/werkmundo-tiktok.svg";
import microphone from "../../shared/assets/werkmundo-microphone.svg";
import ribbon from "../../shared/assets/werkmundo-ribbon.svg";
import keycloak, { initKeycloak, isKeycloakConfigured } from "../../infrastructure/auth/keycloakClient";
import "./landing-page.css";

const steps = [
  {
    number: "01",
    title: "Auftrag einsprechen",
    description: "Beschreibe Leistung, Material und Umfang einfach so, wie du es gewohnt bist.",
    icon: Mic2,
  },
  {
    number: "02",
    title: "Entwurf prüfen",
    description: "Werkmundo strukturiert deine Angaben und erstellt einen klaren Angebotsentwurf.",
    icon: FileCheck2,
  },
  {
    number: "03",
    title: "Angebot versenden",
    description: "Preise anpassen, Logo ergänzen und das fertige Angebot direkt an den Kunden senden.",
    icon: ArrowUpRight,
  },
];

const plans = [
  { count: "20", name: "01 / KOMPAKT", price: "39,99", detail: "2,00 € pro Angebot", description: "Für den Einstieg und gelegentliche Angebote." },
  { count: "40", name: "02 / ALLTAG", price: "54,99", detail: "1,37 € pro Angebot", description: "Für Betriebe mit regelmäßigem Angebotsbedarf.", featured: true },
  { count: "60", name: "03 / Vielnutzer", price: "67,99", detail: "1,13 € pro Angebot", description: "Für ein höheres Arbeitsaufkommen." },
];

const waveform = [18, 30, 13, 47, 22, 70, 32, 90, 43, 62, 28, 100, 54, 76, 35, 57, 24, 42, 16, 29, 12];

let scrollAnimation = 0;

function scrollToSection(event: MouseEvent<HTMLAnchorElement | HTMLButtonElement>, sectionId: string) {
  event.preventDefault();
  const section = document.getElementById(sectionId);
  if (!section) return;

  const headerHeight = sectionId === "start"
    ? 0
    : document.querySelector<HTMLElement>(".wml-header")?.offsetHeight ?? 0;
  const top = Math.max(0, window.scrollY + section.getBoundingClientRect().top - headerHeight);
  if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
    window.scrollTo(0, top);
    return;
  }

  window.cancelAnimationFrame(scrollAnimation);
  const start = window.scrollY;
  const distance = top - start;
  const duration = 2200;
  let startTime = 0;
  const animate = (time: number) => {
    if (!startTime) startTime = time;
    const progress = Math.min((time - startTime) / duration, 1);
    const eased = progress < 0.5
      ? 4 * progress * progress * progress
      : 1 - Math.pow(-2 * progress + 2, 3) / 2;
    window.scrollTo(0, start + distance * eased);
    if (progress < 1) scrollAnimation = window.requestAnimationFrame(animate);
  };
  scrollAnimation = window.requestAnimationFrame(animate);
}

export function LandingPage() {
  const [activeSection, setActiveSection] = useState("");
  const [showBackToTop, setShowBackToTop] = useState(false);
  const [isLoggingIn, setIsLoggingIn] = useState(false);
  const [loginError, setLoginError] = useState("");

  const startLogin = async () => {
    if (!isKeycloakConfigured()) {
      setLoginError("SSO ist derzeit nicht konfiguriert. Bitte wende dich an den Support.");
      return;
    }

    setLoginError("");
    setIsLoggingIn(true);
    try {
      await initKeycloak();
      await keycloak.login({
        redirectUri: `${window.location.origin}/dashboard`,
      });
    } catch (authError) {
      console.error("Keycloak-Anmeldung konnte nicht gestartet werden:", authError);
      const message = authError instanceof Error ? authError.message : "Ein unbekannter Fehler ist aufgetreten.";
      setLoginError(`Anmeldung fehlgeschlagen: ${message}`);
      setIsLoggingIn(false);
    }
  };

  useEffect(() => {
    document.title = "Werkmundo | Dein Handwerk. Deine Stimme. Dein Angebot.";
  }, []);

  useEffect(() => {
    const sectionIds = ["so-gehts", "vorteile", "preise"];
    let ticking = false;
    const updateActiveSection = () => {
      const marker = window.scrollY + window.innerHeight * 0.32;
      let active = "start";
      for (const id of sectionIds) {
        const section = document.getElementById(id);
        if (section && section.offsetTop <= marker) active = id;
      }
      setActiveSection(active);
      setShowBackToTop(window.scrollY > 400);
      ticking = false;
    };
    const onScroll = () => {
      if (ticking) return;
      ticking = true;
      window.requestAnimationFrame(updateActiveSection);
    };
    window.addEventListener("scroll", onScroll, { passive: true });
    updateActiveSection();
    return () => window.removeEventListener("scroll", onScroll);
  }, []);

  return (
    <div id="start" className="werkmundo wm-landing">
      <div className="wml-announcement">HANDWERK. EINFACHER GEMACHT.</div>
      <header className="wml-header">
        <a className="wml-brand" href="#start" onClick={(event) => scrollToSection(event, "start")} aria-label="Werkmundo Startseite">
          <img src={darkWordmark} alt="Werkmundo" />
        </a>
        <nav className="wml-nav" aria-label="Hauptnavigation">
          <a className={activeSection === "so-gehts" ? "is-active" : ""} aria-current={activeSection === "so-gehts" ? "location" : undefined} href="#so-gehts" onClick={(event) => scrollToSection(event, "so-gehts")}>Wie funktioniert&apos;s?</a>
          <a className={activeSection === "vorteile" ? "is-active" : ""} aria-current={activeSection === "vorteile" ? "location" : undefined} href="#vorteile" onClick={(event) => scrollToSection(event, "vorteile")}>Warum unser Tool?</a>
          <a className={activeSection === "preise" ? "is-active" : ""} aria-current={activeSection === "preise" ? "location" : undefined} href="#preise" onClick={(event) => scrollToSection(event, "preise")}>Unsere Abo-Modelle</a>
        </nav>
        <div className="wml-header-actions">
          <button
            className="wml-login"
            type="button"
            disabled={isLoggingIn}
            onClick={() => void startLogin()}
          >
            Anmelden
          </button>
          <Link className="wml-button wml-button-header" to="/registrieren">Registrieren <ArrowUpRight size={15} /></Link>
        </div>
        {loginError && <p className="wm-error" role="alert">{loginError}</p>}
      </header>

      <main>
        <section className="wml-hero">
          <div className="wml-hero-copy">
            <p className="wml-eyebrow"><span /> DIGITALE ANGEBOTE FÜR DEIN HANDWERK</p>
            <h1>Dein Handwerk.<br />Deine Stimme.<br /><em>Dein Angebot.</em></h1>
            <p className="wml-hero-description">
              Du kennst den Auftrag. Du sprichst ihn ein. Werkmundo macht daraus einen strukturierten Angebotsentwurf
              – bereit zum Prüfen, Anpassen und Versenden.
            </p>
            <div className="wml-hero-actions">
              <Link className="wml-button wml-button-primary" to="/registrieren">Kostenlos starten</Link>
            </div>
            <p className="wml-hero-note"><Check size={14} /> Weniger Schreibarbeit. Mehr Raum für deinen eigentlichen Job.</p>
          </div>

          <div className="wml-hero-art" aria-label="Gute Arbeit. Gutes Angebot.">
            <div className="wml-art-top"><span>WERKMUNDO</span><span>DESIGNED FOR CRAFT</span></div>
            <span className="wml-hero-side-label">VON DER STIMME ZUM ANGEBOT</span>
            <div className="wml-hero-message">Gute Arbeit.<br /><strong>Gutes Angebot.</strong></div>
            <p className="wml-art-bottom"><span /> DAS HANDWERK HAT EINE STIMME.</p>
          </div>
        </section>

        <section className="wml-process" id="so-gehts">
          <div className="wml-section-inner">
            <p className="wml-eyebrow wml-eyebrow-light"><span /> SO EINFACH GEHT&apos;S</p>
            <h2>Vom Gespräch zum Angebot.<br /><em>In drei Schritten.</em></h2>
            <div className="wml-steps">
              {steps.map(({ number, title, description, icon: Icon }) => (
                <article className="wml-step" key={number}>
                  <div className="wml-step-head"><span className="wml-step-number">{number}</span><span className="wml-step-icon"><Icon size={24} /></span></div>
                  <h3>{title}</h3>
                  <p>{description}</p>
                </article>
              ))}
            </div>
          </div>
        </section>

        <section className="wml-benefits" id="vorteile">
          <div className="wml-benefits-copy">
            <p className="wml-eyebrow"><span /> Warum Werkmundo?</p>
            <h2>Weniger Büro.<br /><em>Mehr Handwerk.</em></h2>
            <p className="wml-body-copy">Ein guter Auftrag verdient ein gutes, durchdachtes Angebot. Werkmundo hilft dir, deine Arbeit in Worte zu fassen – ohne jedes Detail mühsam aufzuschreiben und dann abzutippen.</p>
            <ul className="wml-check-list">
              <li><Check size={15} /> Automatische Angebotserstellung</li>
              <li><Check size={15} /> Volle Kostenkontrolle</li>
              <li><Check size={15} /> Schneller Versand</li>
            </ul>
            <Link className="wml-button wml-button-primary" to="/registrieren">Jetzt ausprobieren</Link>
          </div>
          <div className="wml-voice-card" aria-label="Abstrakte Sprachwellen in Werkmundo-Farben">
            <div className="wml-art-top"><span>WERKMUNDO</span><span>DESIGNED FOR CRAFT</span></div>
            <div className="wml-waveform" aria-hidden="true">
              {waveform.map((height, index) => <span key={index} style={{ height: `${height}%` }} />)}
            </div>
            <p className="wml-art-bottom"><span /> DEINE STIMME. DEIN HANDWERK.</p>
            <div className="wml-voice-mark" aria-hidden="true"><img src={ribbon} alt="" /><img src={microphone} alt="" /></div>
          </div>
        </section>

        <section className="wml-pricing" id="preise">
          <div className="wml-pricing-heading">
            <div><p className="wml-eyebrow"><span /> Unsere Abo-Modelle</p><h2>Wähle was,<br /><em>zu dir passt.</em></h2></div>
            <p>Nicht jeder Betrieb erstellt gleich viele Angebote, das ist uns bewusst.<br />Deshalb bieten wir deinem Unternehmen drei klare Paketgrößen.<br />Du entscheidest wie viel du brauchst.</p>
          </div>
          <div className="wml-plan-grid">
            {plans.map((plan) => (
              <article className={`wml-plan${plan.featured ? " is-featured" : ""}`} key={plan.count}>
                <p className="wml-plan-label">{plan.name}</p>
                {plan.featured && <span className="wml-plan-badge">AM BELIEBTESTEN</span>}
                <p className="wml-plan-count"><strong>{plan.count}</strong> Angebote / Monat</p>
                <p className="wml-plan-description">{plan.description}</p>
                <div className="wml-plan-rule" />
                <p className="wml-plan-price"><strong>{plan.price} €</strong></p>
                <p className="wml-plan-detail">{plan.detail}</p>
                <Link className={`wml-button ${plan.featured ? "wml-button-green" : "wml-button-outline"}`} to="/registrieren">Tarif wählen</Link>
              </article>
            ))}
          </div>
        </section>

        <section className="wml-final-cta">
          <p className="wml-eyebrow"><span /> BEREIT, WENN DU ES BIST</p>
          <h2>Dein nächstes Angebot<br /><strong>spricht für sich.</strong></h2>
          <Link className="wml-button wml-button-dark" to="/registrieren">Werkmundo testen</Link>
          <p>14 Tage kostenlos – keine Kreditkarte nötig</p>
        </section>
      </main>

      <footer className="wml-footer">
        <nav aria-label="Rechtliche Informationen"><Link to="/kontakt">Kontakt</Link><Link to="/impressum">Impressum</Link><Link to="/datenschutz">Datenschutz</Link></nav>
        <p>© {new Date().getFullYear()} Werkmundo · KI-gestützte Angebote</p>
        <div className="wml-socials" aria-label="Social Media">
          <span aria-label="Instagram"><img src={instagram} alt="" /></span>
          <span aria-label="LinkedIn"><img src={linkedin} alt="" /></span>
          <span aria-label="TikTok"><img src={tiktok} alt="" /></span>
        </div>
      </footer>
      {showBackToTop && (
        <button
          className="wml-back-to-top"
          type="button"
          aria-label="Zurück nach oben"
          onClick={(event) => scrollToSection(event, "start")}
        >
          <ArrowUp size={17} aria-hidden="true" />
        </button>
      )}
    </div>
  );
}
