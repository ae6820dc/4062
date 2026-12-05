# Saját Messenger 0.5.0 tesztkiadás

Az Android-kliens a 0.4.5-ös kiadásból visszaállított forrásra épül. A tesztkiadás csomagneve `hu.sajat.messenger.preview`, ezért a régi Saját Messenger mellett telepíthető. A visszaállított részek közé tartoznak a beszélgetések, a Saját Jegyzet, a fájlcsatolás, a partnernevek és az értesítések.

## Build

A fordításhoz JDK 17, Gradle 8.11.1, Android SDK 35 és Android Build Tools 36.0.0 szükséges. A `gradle :app:assembleDebug` parancs készíti az APK-t. Az éles 0.4.5-ös kiadás aláírókulcsa nem része a projektnek.

## Bejelentkezési teszt

A kliens a meglévő Firebase-projektet és a Saját Messenger Cloudflare API-ját használja. A megadott Firebase-értékek nyilvános kliensbeállítások. Az éles Firebase- és Cloudflare-konfigurációt ez a tesztkiadás nem módosítja.

A hitelesítő használatához a Firebase-projekten Identity Platform és engedélyezett TOTP-hitelesítés szükséges. Külön tesztfiókkal lépj be, erősítsd meg az e-mail-címet, állítsd be a Google Hitelesítőt a QR-kóddal vagy az időalapú kulccsal, majd lépj be újra. Ellenőrizd a hibás kód elutasítását és az érvényes kóddal történő bejelentkezést. A beszélgetésekhez a tesztkliens TOTP-val hitelesített munkamenetet kér.

A hitelesítő a Firebase-fiókhoz kötődik, ezért egy meglévő fiók hozzáadása után a 0.4.5-ös kliens belépése is kódot igényelhet, amelyet az még nem tud bekérni. Az éles fiókra váltás előtt ellenőrizd a bejelentkezést, egy tesztüzenet elküldését és az értesítést. Az éles szerver a jelenlegi kiadásban továbbra is a korábbi szabályai szerint enged hozzáférést.
