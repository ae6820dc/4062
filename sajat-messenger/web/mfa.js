import {
  getMultiFactorResolver,
  multiFactor,
  signOut,
  TotpMultiFactorGenerator,
} from "firebase/auth";
import QRCode from "qrcode";

const factorId = TotpMultiFactorGenerator.FACTOR_ID;
const issuer = "Saját Messenger";
const field = (id) => document.getElementById(id);

export function authError(error) {
  switch (error?.code) {
    case "auth/invalid-email":
      return "Ellenőrizd az e-mail-cím formátumát.";
    case "auth/network-request-failed":
      return "A kapcsolódás megszakadt. Ellenőrizd az internetkapcsolatot, majd próbáld újra.";
    case "auth/too-many-requests":
      return "Túl sok próbálkozás történt. Próbáld újra később.";
    case "auth/operation-not-allowed":
      return "Ez a bejelentkezési mód még nincs engedélyezve a szerveren.";
    case "auth/requires-recent-login":
      return "Jelentkezz ki és vissza, majd mentsd el a hitelesítő beállítását.";
    case "auth/invalid-verification-code":
      return "A kód hibás vagy lejárt. Írd be a Hitelesítőben látható aktuális kódot.";
    case "auth/invalid-multi-factor-session":
    case "auth/missing-multi-factor-session":
    case "auth/session-expired":
    case "auth/code-expired":
      return "Ez a belépési kísérlet lejárt. Indítsd újra a belépést.";
    case "auth/multi-factor-info-not-found":
      return "A kiválasztott hitelesítő már nem érhető el. Indítsd újra a belépést.";
    case "auth/unverified-email":
      return "A hitelesítő beállításához erősítsd meg az e-mail-címedet.";
    case "auth/email-already-in-use":
      return "A fiók létrehozása nem sikerült. Ha már regisztráltál, válaszd a Belépést.";
    case "auth/weak-password":
      return "Válassz erősebb jelszót.";
    default:
      return "A belépés nem sikerült. Ellenőrizd az e-mail-címet és a jelszót.";
  }
}

const restartErrors = new Set([
  "auth/invalid-multi-factor-session",
  "auth/missing-multi-factor-session",
  "auth/session-expired",
  "auth/code-expired",
  "auth/multi-factor-info-not-found",
]);

export function createMfaControls(auth, report) {
  const login = field("mfa-login");
  const loginCode = field("mfa-login-code");
  const factorSelect = field("mfa-factor");
  const setup = field("mfa-dialog");
  const setupReport = field("mfa-settings-status");
  const start = field("mfa-start");
  const save = field("mfa-save");
  const close = field("mfa-close");
  const setupCode = field("mfa-setup-code");
  const key = field("mfa-manual-key");
  let resolver;
  let setupOwner;
  let secret;
  let setupAttempt = 0;
  let saving = false;

  function clearChallenge() {
    resolver = undefined;
    login.hidden = true;
    loginCode.value = "";
    factorSelect.replaceChildren();
  }

  function clearSetup() {
    setupAttempt++;
    setupOwner = undefined;
    secret = undefined;
    key.value = "";
    setupCode.value = "";
    field("mfa-secret").hidden = true;
    const canvas = field("mfa-qr");
    canvas.width = canvas.height = 0;
  }

  function showSignIn() {
    clearChallenge();
    field("gate").hidden = false;
    field("password").focus();
  }

  function challenge(error) {
    if (error?.code !== "auth/multi-factor-auth-required") return false;
    try {
      const pending = getMultiFactorResolver(auth, error);
      const factors = pending.hints.filter(
        (hint) => hint.factorId === factorId,
      );
      if (!factors.length) {
        report("Ehhez a fiókhoz nincs hitelesítő alkalmazás beállítva.");
        return true;
      }
      resolver = pending;
      factorSelect.replaceChildren(
        ...factors.map((factor, index) => {
          const option = document.createElement("option");
          option.value = factor.uid;
          option.textContent = factor.displayName || `Hitelesítő ${index + 1}`;
          return option;
        }),
      );
      field("mfa-factor-label").hidden = factors.length < 2;
      field("password").value = "";
      field("gate").hidden = true;
      login.hidden = false;
      loginCode.focus();
      report();
    } catch (failure) {
      report(authError(failure));
    }
    return true;
  }

  login.addEventListener("submit", async (event) => {
    event.preventDefault();
    const pending = resolver;
    if (!pending || !login.reportValidity()) return;
    const controls = [
      ...login.querySelectorAll("button"),
      loginCode,
      factorSelect,
    ];
    controls.forEach((control) => {
      control.disabled = true;
    });
    try {
      await pending.resolveSignIn(
        TotpMultiFactorGenerator.assertionForSignIn(
          factorSelect.value,
          loginCode.value,
        ),
      );
      clearChallenge();
      report();
    } catch (error) {
      if (resolver !== pending) return;
      loginCode.value = "";
      if (restartErrors.has(error?.code)) showSignIn();
      report(authError(error));
    } finally {
      controls.forEach((control) => {
        control.disabled = false;
      });
      if (!login.hidden) loginCode.focus();
    }
  });
  field("mfa-login-cancel").addEventListener("click", () => {
    showSignIn();
    report();
  });

  field("mfa-settings").addEventListener("click", () => {
    const user = auth.currentUser;
    if (!user?.emailVerified) return;
    clearSetup();
    setupOwner = user.uid;
    const enrolled = multiFactor(user).enrolledFactors.some(
      (factor) => factor.factorId === factorId,
    );
    start.hidden = enrolled;
    start.disabled = false;
    save.hidden = true;
    setupReport.textContent = enrolled
      ? "A kétlépcsős belépés be van kapcsolva ennél a fióknál."
      : "A beállítás után minden új belépésnél szükség lesz a hitelesítő alkalmazás kódjára.";
    setup.showModal();
  });

  start.addEventListener("click", async () => {
    const user = auth.currentUser;
    if (!user?.emailVerified || user.uid !== setupOwner) return;
    const attempt = ++setupAttempt;
    start.disabled = true;
    setupReport.textContent = "Beállítókulcs lekérése…";
    try {
      const session = await multiFactor(user).getSession();
      const pending = await TotpMultiFactorGenerator.generateSecret(session);
      if (attempt !== setupAttempt || user.uid !== auth.currentUser?.uid)
        return;
      const qr = pending.generateQrCodeUrl(
        encodeURIComponent(user.email),
        encodeURIComponent(issuer),
      );
      const canvas = field("mfa-qr");
      canvas.hidden = false;
      try {
        await QRCode.toCanvas(canvas, qr, { width: 240, margin: 4 });
      } catch {
        canvas.hidden = true;
      }
      if (attempt !== setupAttempt || user.uid !== auth.currentUser?.uid)
        return;
      secret = pending;
      key.value = pending.secretKey;
      field("mfa-secret").hidden = false;
      setupCode.required = true;
      start.hidden = true;
      save.hidden = false;
      setupReport.textContent =
        "Add hozzá a Saját Messengert a hitelesítő alkalmazáshoz.";
    } catch (error) {
      if (attempt !== setupAttempt) return;
      setupReport.textContent =
        error?.code === "auth/operation-not-allowed"
          ? "A Firebase-projektben a hitelesítő alkalmazás engedélyezése még szükséges."
          : authError(error);
    } finally {
      if (attempt === setupAttempt) start.disabled = false;
    }
  });

  field("mfa-setup").addEventListener("submit", async (event) => {
    event.preventDefault();
    const user = auth.currentUser;
    if (!secret || !user?.emailVerified || user.uid !== setupOwner || saving)
      return;
    if (!setupCode.reportValidity()) return;
    saving = true;
    close.disabled = save.disabled = true;
    try {
      await multiFactor(user).enroll(
        TotpMultiFactorGenerator.assertionForEnrollment(
          secret,
          setupCode.value,
        ),
        "Google Hitelesítő",
      );
      if (auth.currentUser?.uid === user.uid) await signOut(auth);
      setup.close();
      report(
        "A Google Hitelesítő beállítva. Jelentkezz be újra az aktuális kóddal.",
      );
    } catch (error) {
      if (setup.open && setupOwner === user.uid)
        setupReport.textContent = authError(error);
    } finally {
      saving = false;
      close.disabled = save.disabled = false;
    }
  });

  close.addEventListener("click", () => setup.close());
  setup.addEventListener("cancel", (event) => {
    if (saving) event.preventDefault();
  });
  setup.addEventListener("close", () => {
    clearSetup();
    setupCode.required = false;
  });

  function accountChanged(user) {
    if (user && resolver) clearChallenge();
    if (setup.open && user?.uid !== setupOwner) setup.close();
  }

  return { challenge, accountChanged };
}
