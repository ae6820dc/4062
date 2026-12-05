# Saját Messenger webapp

A Cloudflare Workerben kiszolgált webes kliens szerkeszthető forrása. A `public` mappa tartalmazza a HTML-t, a stílust, a webapp-manifesztet és az értesítésekhez használt service workert. Az `npm ci` és `npm run build` előállítja a `dist/app.js` csomagot.

A kétlépcsős belépés a beszélgetéslista **Kétlépcsős belépés** gombjával állítható be. A böngésző helyben rajzolja a QR-kódot. A beállítás után a következő bejelentkezésnél a webapp bekéri az alkalmazásban látható kódot. A szolgáltatáshoz a meglévő Firebase-projektben engedélyezett Identity Platform TOTP szükséges. A beállítást először külön tesztfiókkal ellenőrizd a böngészőben.

Böngészős próba: `npx playwright install chromium`, majd `npm test`. A próba szimulált Firebase-válaszokkal ellenőrzi a regisztrálás, megszakítás, hibás és helyes kód útvonalát. A `CHROMIUM_PATH` változóval meglévő Chromium is használható.
