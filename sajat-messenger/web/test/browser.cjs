const assert = require("node:assert/strict");
const fs = require("node:fs");
const http = require("node:http");
const path = require("node:path");
const { chromium } = require("playwright");
const project = path.resolve(__dirname, "..");
const fixture = {
  apiKey: "fixture-key",
  projectId: "fixture-project",
  authDomain: "fixture-project.firebaseapp.com",
};
const email = "fixture@example.invalid";
const uid = "fixture-account";
const tokens = (withTotp) => {
  const now = Math.floor(Date.now() / 1000);
  const encode = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
  const claims = {
    sub: uid,
    iat: now,
    exp: now + 3600,
    email,
    email_verified: true,
    firebase: {
      sign_in_provider: "password",
      ...(withTotp ? { sign_in_second_factor: "totp" } : {}),
    },
  };
  return {
    idToken: `${encode({ alg: "RS256" })}.${encode(claims)}.fake`,
    refreshToken: "fixture-refresh",
    expiresIn: "3600",
    localId: uid,
    email,
  };
};
const factor = {
  mfaEnrollmentId: "fixture-totp-id",
  displayName: "Google Hitelesítő",
  enrolledAt: "2026-01-01T00:00:00Z",
  totpInfo: {},
};

async function run() {
  const server = http.createServer((request, response) => {
    const pathname = new URL(request.url, "http://localhost").pathname;
    switch (pathname) {
      case "/web-config":
        return response
          .writeHead(200, { "content-type": "application/json" })
          .end(JSON.stringify(fixture));
      case "/conversations":
        return response
          .writeHead(200, { "content-type": "application/json" })
          .end('{"conversations":[]}');
      case "/messages/fixture-account":
        return response
          .writeHead(200, { "content-type": "application/json" })
          .end('{"messages":[]}');
      case "/":
        return response
          .writeHead(200, { "content-type": "text/html" })
          .end(fs.readFileSync(path.join(project, "public/index.html")));
      case "/app.css":
        return response
          .writeHead(200, { "content-type": "text/css" })
          .end(fs.readFileSync(path.join(project, "public/app.css")));
      case "/app.js":
        return response
          .writeHead(200, { "content-type": "text/javascript" })
          .end(fs.readFileSync(path.join(project, "dist/app.js")));
      default:
        return response.writeHead(404).end();
    }
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const executablePath = process.env.CHROMIUM_PATH;
  const browser = await chromium.launch(
    executablePath ? { executablePath } : {},
  );
  try {
    const context = await browser.newContext({
      viewport: { width: 390, height: 850 },
    });
    const page = await context.newPage();
    page.setDefaultTimeout(10000);
    const failures = [];
    page.on("pageerror", (failure) => failures.push(failure.message));
    let enrolled = false;
    let trial = 0;
    await page.route(
      /https:\/\/identitytoolkit\.googleapis\.com\//,
      async (route) => {
        const endpoint = new URL(route.request().url()).pathname;
        const body = route.request().postDataJSON();
        const ok = (data) =>
          route.fulfill({
            json: data,
            headers: { "access-control-allow-origin": "*" },
          });
        const fail = (message) =>
          route.fulfill({
            status: 400,
            json: { error: { code: 400, message } },
            headers: { "access-control-allow-origin": "*" },
          });
        if (endpoint.endsWith("getRecaptchaConfig"))
          return ok({
            recaptchaKey: "projects/fixture/keys/fixture",
            recaptchaEnforcementState: [
              { provider: "EMAIL_PASSWORD_PROVIDER", enforcementState: "OFF" },
            ],
          });
        if (endpoint.endsWith("signInWithPassword")) {
          return enrolled && body.password !== "bad-password"
            ? ok({ mfaPendingCredential: "fixture-pending", mfaInfo: [factor] })
            : body.password === "bad-password"
              ? fail("INVALID_LOGIN_CREDENTIALS")
              : ok(tokens(false));
        }
        if (endpoint.endsWith("accounts:lookup"))
          return ok({
            users: [
              {
                localId: uid,
                email,
                emailVerified: true,
                providerUserInfo: [{ providerId: "password", email }],
                mfaInfo: enrolled ? [factor] : [],
              },
            ],
          });
        if (endpoint.endsWith("mfaEnrollment:start"))
          return ok({
            totpSessionInfo: {
              sharedSecretKey: "JBSWY3DPEHPK3PXP",
              hashingAlgorithm: "SHA1",
              verificationCodeLength: 6,
              periodSec: 30,
              finalizeEnrollmentTime: "2099-01-01T00:00:00Z",
              sessionInfo: "fixture-session",
            },
          });
        if (endpoint.endsWith("mfaEnrollment:finalize")) {
          assert.equal(body.totpVerificationInfo.verificationCode, "012345");
          enrolled = true;
          return ok(tokens(true));
        }
        if (endpoint.endsWith("mfaSignIn:finalize")) {
          assert.equal(body.mfaEnrollmentId, factor.mfaEnrollmentId);
          trial++;
          return body.totpVerificationInfo.verificationCode === "654321"
            ? ok(tokens(true))
            : fail("INVALID_VERIFICATION_CODE");
        }
        throw new Error("Unexpected mocked endpoint: " + endpoint);
      },
    );
    const url = `http://127.0.0.1:${server.address().port}/`;
    await page.goto(url);
    await page.locator("#login").waitFor({ state: "visible" });
    async function signIn(password = "fixture-password") {
      await page.locator("#email").fill(email);
      await page.locator("#password").fill(password);
      await page.getByRole("button", { name: "Belépés", exact: true }).click();
    }
    await signIn("bad-password");
    await page
      .getByText(
        "A belépés nem sikerült. Ellenőrizd az e-mail-címet és a jelszót.",
      )
      .waitFor();
    await signIn();
    await page.locator("#messenger").waitFor({ state: "visible" });
    await page.locator("#notes").click();
    await page.locator("#chat").waitFor({ state: "visible" });
    await page.locator("#back").click();
    await page.locator("#mfa-settings").click();
    await page.locator("#mfa-start").click();
    await page.locator("#mfa-secret").waitFor({ state: "visible" });
    assert.equal(
      await page.locator("#mfa-manual-key").inputValue(),
      "JBSWY3DPEHPK3PXP",
    );
    assert.equal(
      await page.locator("#mfa-qr").evaluate((canvas) => canvas.width),
      240,
    );
    await page.locator("#mfa-setup-code").fill("012345");
    await page.locator("#mfa-save").click();
    await page.locator("#login").waitFor({ state: "visible" });
    assert.equal(await page.locator("#mfa-manual-key").inputValue(), "");
    await signIn();
    await page.locator("#mfa-login").waitFor({ state: "visible" });
    await page.locator("#mfa-login-cancel").click();
    await page.locator("#login").waitFor({ state: "visible" });
    await signIn();
    await page.locator("#mfa-login").waitFor({ state: "visible" });
    assert.equal(await page.locator("#messenger").isVisible(), false);
    await page.locator("#mfa-login-code").fill("111111");
    await page.getByRole("button", { name: "Ellenőrzés és belépés" }).click();
    await page.getByText("A kód hibás vagy lejárt.").waitFor();
    await page.locator("#mfa-login-code").fill("654321");
    await page.getByRole("button", { name: "Ellenőrzés és belépés" }).click();
    await page.locator("#messenger").waitFor({ state: "visible" });
    assert.equal(trial, 2);
    assert.deepEqual(failures, []);
    console.log(
      "Browser passed: ordinary login; conversations; QR enrollment; cancel; invalid code; valid code; secret cleanup.",
    );
  } finally {
    await browser.close();
    await new Promise((resolve) => server.close(resolve));
  }
}
run().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
