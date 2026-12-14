# MIT News Android wrapper
Unofficial Android WebView app displaying the original https://news.mit.edu/ website without modifying its content.

Build via GitHub Actions workflow **Build MIT News APK**. Internet required.

On MIT News article pages, tap ▶ to start or resume, ⏸ to pause and ⚙ to
change speed (60–1200 words per minute). Switching tabs or leaving the app
pauses reading. Progress is kept per article path in WebView local storage
and resets on completion. Clearing site data removes these settings.

Run `python tests/reader.py` with Python Playwright and /usr/bin/chromium.
The existing Actions workflow uses debug signing. Verify the certificate
against the installed APK before distributing an update.
