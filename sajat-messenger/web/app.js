import { initializeApp } from "firebase/app";
import {
  createUserWithEmailAndPassword,
  getAuth,
  getIdToken,
  onAuthStateChanged,
  reload,
  sendEmailVerification,
  signInWithEmailAndPassword,
  signOut,
} from "firebase/auth";
import { authError, createMfaControls } from "./mfa.js";
const element = (n) => document.getElementById(n);
const showStatus = (n = "") => {
  element("status").textContent = n;
};
const validAccountId = (n) => /^[A-Za-z0-9_-]{1,128}$/.test(n);
const maxAttachmentSize = 8 * 1024 * 1024;
const timeFormat = new Intl.DateTimeFormat("hu-HU", {
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
});
let auth;
let renderedAccount;
let currentUser;
let selectedPeer;
const contactNames = new Map();
let visibleMessageIds = "";
let draftAttachment;
let pendingMessage;
let sending = !1;
let pollTimer;
let serviceWorkerRegistration;
const supportsPush =
  "Notification" in window &&
  "PushManager" in window &&
  "serviceWorker" in navigator;
const isAppleMobile =
  /iPhone|iPad|iPod/.test(navigator.userAgent) ||
  (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
const installed =
  navigator.standalone || matchMedia("(display-mode: standalone)").matches;
async function request(
  n,
  { method: e = "GET", data: t, body: i, headers: r, binary: s = !1 } = {},
) {
  let a = auth.currentUser;
  if (!a) throw new Error("Jelentkezz be.");
  let o = await getIdToken(a),
    c = await fetch(n, {
      method: e,
      cache: "no-store",
      redirect: "error",
      headers: {
        Authorization: "Bearer " + o,
        ...(t
          ? {
              "content-type": "application/json",
            }
          : {}),
        ...r,
      },
      body: t ? JSON.stringify(t) : i,
    });
  if (!c.ok) {
    if (c.status === 413)
      throw new Error("Legfeljebb 8 MB-os f\xE1jl k\xFCldhet\u0151.");
    let u = new Error("A m\u0171velet nem siker\xFClt (" + c.status + ").");
    throw ((u.status = c.status), u);
  }
  return s ? c.blob() : c.json();
}
function setSending(n) {
  sending = n;
  for (let e of ["message", "file", "remove", "send"]) element(e).disabled = n;
}
function clearAttachment() {
  ((draftAttachment = void 0),
    (element("file").value = ""),
    (element("attachment").hidden = !0),
    (element("attachment").textContent = ""),
    (element("remove").hidden = !0));
}
const CONVERSATION_CACHE = "FD7489E2CB6C1D90";
function readCachedAccounts() {
  try {
    return JSON.parse(localStorage.getItem(CONVERSATION_CACHE)) || {};
  } catch {
    return {};
  }
}
function readConversations() {
  const current = readCachedAccounts()[currentUser.uid];
  if (current && typeof current === "object") return current;
  try {
    return (
      JSON.parse(localStorage.getItem("conversations:" + currentUser.uid)) || {}
    );
  } catch {
    return {};
  }
}
function saveCachedConversations(uid, conversations) {
  const accounts = readCachedAccounts();
  accounts[uid] = conversations;
  localStorage.setItem(CONVERSATION_CACHE, JSON.stringify(accounts));
  localStorage.removeItem("conversations:" + uid);
}
function renderConversations(n) {
  let e = element("conversations"),
    t = Object.keys(n)
      .filter((i) => validAccountId(i) && i !== currentUser.uid)
      .sort((i, r) => n[r] - n[i])
      .map((i) => {
        let r = document.createElement("button");
        return (
          (r.className = "quiet"),
          (r.textContent = contactNames.get(i) || i),
          contactNames.has(i) && (r.title = i),
          r.addEventListener("click", () => openConversation(i)),
          r
        );
      });
  e.replaceChildren(...t);
}
async function loadConversations() {
  if (!currentUser?.emailVerified) return;
  let n = currentUser.uid;
  renderConversations(readConversations());
  try {
    let e = await request("/conversations");
    if (currentUser?.uid !== n) return;
    let t = readConversations();
    for (let i of e.conversations)
      validAccountId(i.peer) &&
        ((t[i.peer] = Math.max(t[i.peer] || 0, i.updated)),
        i.name
          ? contactNames.set(i.peer, i.name)
          : contactNames.delete(i.peer));
    (saveCachedConversations(n, t), renderConversations(t));
  } catch (e) {
    showStatus(e.message);
  }
}
function openConversation(n) {
  if (!validAccountId(n) || !currentUser?.emailVerified) return;
  ((selectedPeer = n),
    (visibleMessageIds = ""),
    (pendingMessage = void 0),
    setSending(!1),
    clearAttachment(),
    (element("message").value = ""),
    element("messages").replaceChildren());
  let e = n === currentUser.uid;
  ((element("partner").textContent = e
    ? "Saj\xE1t Jegyzet"
    : contactNames.get(n) || n),
    (element("rename").hidden = e),
    (element("rename").disabled = !e));
  let t = currentUser.uid;
  if (
    (e ||
      request("/contacts/name?peer=" + n)
        .then((i) => {
          currentUser?.uid !== t ||
            selectedPeer !== n ||
            (i.name ? contactNames.set(n, i.name) : contactNames.delete(n),
            (element("partner").textContent = i.name || n));
        })
        .catch(() => {})
        .finally(() => {
          currentUser?.uid === t &&
            selectedPeer === n &&
            (element("rename").disabled = !1);
        }),
    (element("chat").hidden = !1),
    element("messenger").classList.add("chat-open"),
    showStatus(),
    n !== currentUser.uid)
  ) {
    let i = readConversations();
    ((i[n] = Date.now()),
      saveCachedConversations(currentUser.uid, i),
      renderConversations(i));
  }
  (window.scrollTo(0, 0), schedulePoll(0));
}
function closeConversation() {
  ((selectedPeer = void 0),
    element("rename-dialog").close(),
    (visibleMessageIds = ""),
    clearTimeout(pollTimer),
    (element("chat").hidden = !0),
    element("messenger").classList.remove("chat-open"));
}
function schedulePoll(n = 2500) {
  (clearTimeout(pollTimer),
    currentUser?.emailVerified &&
      !document.hidden &&
      (pollTimer = setTimeout(poll, n)));
}
async function poll() {
  let n = selectedPeer,
    e = currentUser?.uid;
  if (!(!e || document.hidden)) {
    if (!n) {
      (await loadConversations(),
        !selectedPeer && currentUser?.uid === e && schedulePoll(5e3));
      return;
    }
    try {
      let t = await request("/messages/" + n);
      if (e !== currentUser?.uid || n !== selectedPeer) return;
      let i = t.messages.map((r) => r.id).join(",");
      i !== visibleMessageIds &&
        (element("messages").replaceChildren(
          ...t.messages.slice().reverse().map(renderMessage),
        ),
        (visibleMessageIds = i));
    } catch (t) {
      e === currentUser?.uid && n === selectedPeer && showStatus(t.message);
    } finally {
      e === currentUser?.uid && n === selectedPeer && schedulePoll();
    }
  }
}
function renderMessage(n) {
  let e = document.createElement("li"),
    t = n.sender === currentUser.uid;
  e.className = t ? "bubble mine" : "bubble";
  let i = document.createElement("span");
  ((i.className = "meta"),
    (i.textContent =
      (t ? "\xC9n" : "Partner") +
      (n.sent_at ? " \xB7 " + timeFormat.format(n.sent_at) : "")));
  let r = document.createElement("p");
  if (((r.textContent = n.content), e.append(i, r), n.file_name)) {
    let s = selectedPeer,
      a = document.createElement("button");
    ((a.className = "quiet"),
      (a.textContent = "F\xE1jl ment\xE9se"),
      a.addEventListener("click", async () => {
        a.disabled = !0;
        try {
          let o = await request("/files/" + s + "/" + n.id, {
            binary: !0,
          });
          if (Number.isInteger(n.file_size) && o.size !== n.file_size)
            throw new Error("A f\xE1jl let\xF6lt\xE9se megszakadt.");
          let c = document.createElement("a");
          ((c.href = URL.createObjectURL(o)),
            (c.download = n.file_name),
            document.body.append(c),
            c.click(),
            c.remove());
          let u = c.href;
          setTimeout(() => URL.revokeObjectURL(u), 3e4);
        } catch (o) {
          showStatus(o.message);
        } finally {
          a.disabled = !1;
        }
      }),
      e.append(a));
  }
  return e;
}
element("rename").addEventListener("click", () => {
  ((element("contact-name").value = contactNames.get(selectedPeer) || ""),
    (element("contact-pin").value = ""),
    (element("rename-error").hidden = !0),
    element("rename-dialog").showModal());
});
element("cancel-name").addEventListener("click", () =>
  element("rename-dialog").close(),
);
element("rename-dialog").addEventListener("close", () => {
  element("contact-pin").value = "";
});
element("rename-form").addEventListener("submit", async (n) => {
  n.preventDefault();
  let e = selectedPeer,
    t = currentUser?.uid,
    i = n.submitter || element("rename-form").querySelector("[type=submit]");
  i.disabled = !0;
  try {
    let r = await request("/contacts/name?peer=" + e, {
      method: "POST",
      data: {
        name: element("contact-name").value.trim(),
        pin: element("contact-pin").value,
      },
    });
    if (currentUser?.uid !== t || selectedPeer !== e) return;
    (r.name ? contactNames.set(e, r.name) : contactNames.delete(e),
      (element("partner").textContent = r.name || e),
      element("rename-dialog").close(),
      renderConversations(readConversations()),
      showStatus("N\xE9v mentve."));
  } catch (r) {
    if (
      currentUser?.uid !== t ||
      selectedPeer !== e ||
      !element("rename-dialog").open
    )
      return;
    ((element("contact-pin").value = ""),
      element("contact-pin").focus(),
      (element("rename-error").textContent =
        r.status === 403 ? "Hib\xE1s PIN-k\xF3d." : r.message),
      (element("rename-error").hidden = !1));
  } finally {
    i.disabled = !1;
  }
});
element("contact").addEventListener("submit", (n) => {
  n.preventDefault();
  let e = element("peer").value.trim();
  if (!validAccountId(e))
    return showStatus("Adj meg \xE9rv\xE9nyes Messenger-azonos\xEDt\xF3t.");
  openConversation(e);
});
element("notes").addEventListener("click", () =>
  openConversation(currentUser.uid),
);
element("back").addEventListener("click", () => {
  (closeConversation(), schedulePoll(0));
});
element("copy-id").addEventListener("click", async () => {
  try {
    (await navigator.clipboard.writeText(currentUser.uid),
      showStatus("Az azonos\xEDt\xF3 a v\xE1g\xF3lapon van."));
  } catch {
    ((element("peer").value = currentUser.uid),
      element("peer").select(),
      showStatus("Jel\xF6ld ki \xE9s m\xE1sold az azonos\xEDt\xF3t."));
  }
});
element("file").addEventListener("change", () => {
  let n = element("file").files[0];
  if (n) {
    if (n.size > maxAttachmentSize)
      return (
        clearAttachment(),
        showStatus("Legfeljebb 8 MB-os f\xE1jl k\xFCldhet\u0151.")
      );
    ((draftAttachment = {
      file: n,
      nonce: crypto.randomUUID(),
    }),
      (element("attachment").textContent = "Csatolva: " + n.name),
      (element("attachment").hidden = !1),
      (element("remove").hidden = !1),
      showStatus());
  }
});
element("remove").addEventListener("click", clearAttachment);
element("compose").addEventListener("submit", async (n) => {
  if ((n.preventDefault(), sending || !selectedPeer)) return;
  let e = element("message").value.trim();
  if (!(e || draftAttachment)) return;
  let t = selectedPeer,
    i = currentUser.uid,
    r = () => t === selectedPeer && i === currentUser?.uid;
  (setSending(!0), showStatus("K\xFCld\xE9s\u2026"));
  try {
    (draftAttachment &&
      (await request("/files/" + t, {
        method: "POST",
        body: draftAttachment.file,
        headers: {
          "content-type": "application/octet-stream",
          "X-File-Name": encodeURIComponent(
            Array.from(draftAttachment.file.name).slice(0, 180).join(""),
          ),
          "X-Message-Nonce": draftAttachment.nonce,
        },
      }),
      r() && clearAttachment()),
      e &&
        r() &&
        (pendingMessage?.content !== e &&
          (pendingMessage = {
            content: e,
            nonce: crypto.randomUUID(),
          }),
        await request("/messages/" + t, {
          method: "POST",
          data: pendingMessage,
        }),
        r() && ((element("message").value = ""), (pendingMessage = void 0))),
      r() && showStatus());
  } catch (s) {
    r() && showStatus(s.message);
  } finally {
    r() && (setSending(!1), schedulePoll(0));
  }
});
async function registerServiceWorker() {
  return (
    (serviceWorkerRegistration ||=
      await navigator.serviceWorker.register("/sw.js")),
    navigator.serviceWorker.ready
  );
}
element("notify").addEventListener("click", async () => {
  if (!supportsPush)
    return showStatus(
      "iPhone-on add hozz\xE1 a webappot a f\u0151k\xE9perny\u0151h\xF6z, \xE9s onnan nyisd meg.",
    );
  try {
    if ((await Notification.requestPermission()) !== "granted")
      return showStatus("Az \xE9rtes\xEDt\xE9si enged\xE9ly nincs megadva.");
    let n = await registerServiceWorker(),
      { key: e } = await request("/web-push/key"),
      t = Uint8Array.from(atob(e.replace(/-/g, "+").replace(/_/g, "/")), (r) =>
        r.charCodeAt(0),
      ),
      i = await n.pushManager.getSubscription();
    ((i ||= await n.pushManager.subscribe({
      userVisibleOnly: !0,
      applicationServerKey: t,
    })),
      await request("/web-push/subscription", {
        method: "POST",
        data: {
          endpoint: i.endpoint,
        },
      }),
      (element("notify").textContent = "\xC9rtes\xEDt\xE9sek bekapcsolva"),
      showStatus(
        "Az \xE9rtes\xEDt\xE9sek be vannak kapcsolva ezen az eszk\xF6z\xF6n.",
      ));
  } catch (n) {
    showStatus(
      n.message ||
        "Az \xE9rtes\xEDt\xE9sek be\xE1ll\xEDt\xE1sa nem siker\xFClt.",
    );
  }
});
function renderAccount(n) {
  let e = n ? n.uid + ":" + n.emailVerified : "signed-out";
  (currentUser?.uid !== n?.uid && contactNames.clear(),
    (currentUser = n),
    e !== renderedAccount &&
      ((renderedAccount = e),
      (element("starting").hidden = !0),
      closeConversation(),
      clearAttachment(),
      (element("logout").hidden = !n),
      (element("gate").hidden = !!n?.emailVerified),
      (element("login").hidden = !!n),
      (element("verify").hidden = !n || n.emailVerified),
      (element("messenger").hidden = !n?.emailVerified),
      (element("install").hidden = !isAppleMobile || installed),
      (element("notify").textContent = "\xC9rtes\xEDt\xE9sek bekapcsol\xE1sa"),
      n?.emailVerified &&
        (schedulePoll(0),
        supportsPush &&
          Notification.permission === "granted" &&
          registerServiceWorker()
            .then((t) => t.pushManager.getSubscription())
            .then(async (t) => {
              !t ||
                currentUser?.uid !== n.uid ||
                (await request("/web-push/subscription", {
                  method: "POST",
                  data: {
                    endpoint: t.endpoint,
                  },
                }),
                (element("notify").textContent =
                  "\xC9rtes\xEDt\xE9sek bekapcsolva"));
            })
            .catch(() => {}))));
}
element("login").addEventListener("submit", async (n) => {
  n.preventDefault();
  let e = n.submitter?.value === "signup",
    t = [...element("login").querySelectorAll("button")];
  t.forEach((i) => {
    i.disabled = !0;
  });
  try {
    showStatus();
    let i = await (
      e ? createUserWithEmailAndPassword : signInWithEmailAndPassword
    )(auth, element("email").value.trim(), element("password").value);
    ((element("password").value = ""),
      e &&
        (await sendEmailVerification(i.user),
        showStatus("Elk\xFCldt\xFCk a meger\u0151s\xEDt\u0151 levelet.")));
  } catch (error) {
    if (!mfa?.challenge(error)) showStatus(authError(error));
  } finally {
    t.forEach((i) => {
      i.disabled = !1;
    });
  }
});
element("verified").addEventListener("click", async () => {
  try {
    if ((await reload(auth.currentUser), !auth.currentUser.emailVerified))
      return showStatus(
        "Az e-mail-c\xEDm meger\u0151s\xEDt\xE9se m\xE9g nem l\xE1tszik.",
      );
    (await getIdToken(auth.currentUser, !0),
      showStatus(),
      renderAccount(auth.currentUser));
  } catch {
    showStatus("A fi\xF3k ellen\u0151rz\xE9se nem siker\xFClt.");
  }
});
element("resend").addEventListener("click", async () => {
  try {
    (await sendEmailVerification(auth.currentUser),
      showStatus("A levelet \xFAjra elk\xFCldt\xFCk."));
  } catch {
    showStatus(
      "A meger\u0151s\xEDt\u0151 levelet most nem siker\xFClt elk\xFCldeni.",
    );
  }
});
element("logout").addEventListener("click", async () => {
  if (supportsPush)
    try {
      let e = await (
        await navigator.serviceWorker.getRegistration()
      )?.pushManager.getSubscription();
      if (e)
        try {
          await request("/web-push/subscription", {
            method: "DELETE",
            data: {
              endpoint: e.endpoint,
            },
          });
        } finally {
          await e.unsubscribe();
        }
    } catch {}
  (await signOut(auth), showStatus());
});
document.addEventListener("visibilitychange", () => {
  document.hidden ? clearTimeout(pollTimer) : schedulePoll(0);
});
let mfa;
try {
  let n = await fetch("/web-config");
  if (!n.ok) throw new Error("Missing configuration");
  auth = getAuth(initializeApp(await n.json()));
  mfa = createMfaControls(auth, showStatus);
  onAuthStateChanged(auth, (user) => {
    mfa.accountChanged(user);
    renderAccount(user);
  });
} catch {
  ((element("starting").hidden = !0),
    showStatus("A Messenger be\xE1ll\xEDt\xE1sai nem t\xF6lthet\u0151k be."));
}
