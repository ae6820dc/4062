self.addEventListener("push", (event) => {
  event.waitUntil(self.registration.showNotification("Saját Messenger", {
    body: "Új üzenet érkezett.", icon: "/icon-192.png", tag: "new-message",
  }));
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  event.waitUntil((async () => {
    const clients = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    const app = clients.find((client) => new URL(client.url).origin === self.location.origin);
    if (app) await app.focus();
    else await self.clients.openWindow("/");
  })());
});
