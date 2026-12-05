package hu.sajat.messenger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.gms.tasks.Task;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.AuthResult;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseAuthMultiFactorException;
import com.google.firebase.auth.MultiFactorInfo;
import com.google.firebase.auth.MultiFactorResolver;
import com.google.firebase.auth.TotpMultiFactorGenerator;
import com.google.firebase.auth.TotpMultiFactorInfo;
import com.google.firebase.auth.TotpSecret;
import com.google.zxing.WriterException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GetTokenResult;
import com.google.firebase.messaging.FirebaseMessaging;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final DateTimeFormatter MESSAGE_DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd. HH:mm", Locale.forLanguageTag("hu-HU"));
    private static final String NOTES = "Saját Jegyzet";
    private static final int PICK_FILE = 20;
    private static final int SAVE_FILE = 21;
    private Button attachFile;
    private TextView attachmentStatus;
    private FirebaseAuth auth;
    private LinearLayout conversationList;
    private long cursor;
    private Uri draftFile;
    private String draftFileName;
    private String draftFileNonce;
    private long fileId;
    private String fileOwner;
    private String filePeer;
    private long generation;
    private TextView heading;
    private LinearLayout layout;
    private LinearLayout messages;
    private String nameOwner;
    private String peer;
    private String pendingNonce;
    private String pendingPeer;
    private String pendingText;
    private Button removeAttachment;
    private ScrollView scroll;
    private Button sendMessage;
    private boolean showLatest;
    private TextView status;
    private boolean visible;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Runnable refresh = () -> refresh();
    private final HashMap<String, String> names = new HashMap<>();
    private long downloadSize = -1;
    private Bundle restoredDraft;

    interface Result {
        void accept(JSONObject jSONObject);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        applyInsets();
        this.pendingPeer = getIntent().getStringExtra("peer");
        if (state != null) {
            this.pendingPeer = state.getString("peer", this.pendingPeer);
            this.filePeer = state.getString("filePeer");
            this.fileOwner = state.getString("fileOwner");
            this.fileId = state.getLong("fileId");
            this.downloadSize = state.getLong("downloadSize", -1L);
        }
        if (FirebaseApp.initializeApp(this) == null || !BuildConfig.BACKEND_URL.matches("https://[^/]+")) {
            screen("Saját Messenger");
            label("A használathoz be kell állítani a Firebase-projektet és a Cloudflare háttérrendszer címét.", 16);
            return;
        }
        this.auth = FirebaseAuth.getInstance();
        restoredDraft = state;
        openAccount();
    }

    private void restoreDraft(FirebaseUser user, String target) {
        Bundle draft = restoredDraft;
        restoredDraft = null;
        if (draft == null || !target.equals(draft.getString("peer"))
                || !user.getUid().equals(draft.getString("draftOwner"))) return;
        String uri = draft.getString("draftFile");
        if (uri == null) return;
        draftFile = Uri.parse(uri);
        draftFileName = draft.getString("draftFileName");
        draftFileNonce = draft.getString("draftFileNonce");
        showAttachment("Csatolva: " + draftFileName);
        removeAttachment.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("peer", this.peer);
        state.putString("filePeer", this.filePeer);
        state.putString("fileOwner", this.fileOwner);
        state.putLong("fileId", this.fileId);
        state.putLong("downloadSize", this.downloadSize);
        if (this.draftFile != null && this.auth != null && this.auth.getCurrentUser() != null) {
            state.putString("draftOwner", this.auth.getCurrentUser().getUid());
            state.putString("draftFile", this.draftFile.toString());
            state.putString("draftFileName", this.draftFileName);
            state.putString("draftFileNonce", this.draftFileNonce);
        }
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        this.pendingPeer = intent.getStringExtra("peer");
        if (this.auth != null) {
            openAccount();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        this.visible = true;
        if (this.peer == null) {
            if (this.conversationList != null) {
                loadConversations();
                return;
            }
            return;
        }
        scheduleRefresh(0L);
    }

    @Override
    protected void onStop() {
        this.visible = false;
        this.handler.removeCallbacks(this.refresh);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        this.handler.removeCallbacks(this.refresh);
        this.generation++;
        this.network.shutdownNow();
        super.onDestroy();
    }

    private void applyInsets() {
        getWindow().setStatusBarColor(Color.rgb(16, 42, 70));
        getWindow().setNavigationBarColor(Color.rgb(16, 42, 70));
    }

    private String conversationCacheKey(String uid) {
        return UUID.nameUUIDFromBytes(("E64FE4B0B5D9C334" + uid).getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "");
    }

    private void screen(String title) {
        screen(title, false);
    }

    private void screen(String title, boolean scrollable) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        this.generation++;
        this.peer = null;
        this.conversationList = null;
        this.handler.removeCallbacks(this.refresh);
        this.layout = new LinearLayout(this);
        this.layout.setOrientation(1);
        this.layout.setPadding(dp(20.0f), dp(12.0f), dp(20.0f), dp(10.0f));
        this.layout.setBackgroundColor(Color.rgb(241, 247, 252));
        this.layout.setOnApplyWindowInsetsListener((view, windowInsets) -> padForSystemBars(view, windowInsets));
        if (scrollable) {
            ScrollView form = new ScrollView(this);
            form.setFillViewport(true);
            form.addView(layout);
            setContentView(form);
        } else {
            setContentView(layout);
        }
        this.heading = label(title, 26);
        this.heading.setTextColor(Color.rgb(16, 42, 70));
        this.status = label("", 14);
        this.status.setAccessibilityLiveRegion(1);
    }

    private WindowInsets padForSystemBars(View view, WindowInsets insets) {
        view.setPadding(dp(20.0f), dp(12.0f) + insets.getSystemWindowInsetTop(), dp(20.0f), dp(10.0f) + insets.getSystemWindowInsetBottom());
        return insets;
    }

    private int dp(float px) {
        return Math.round(getResources().getDisplayMetrics().density * px);
    }

    private TextView label(String text, int size) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(Color.rgb(25, 48, 72));
        label.setPadding(0, dp(6.0f), 0, dp(6.0f));
        this.layout.addView(label);
        return label;
    }

    private EditText field(String placeholder, int type) {
        EditText input = new EditText(this);
        input.setHint(placeholder);
        input.setInputType(type);
        this.layout.addView(input, new LinearLayout.LayoutParams(-1, -2));
        return input;
    }

    private Button button(String title, final Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener((view) -> action.run());
        this.layout.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }

    public void openAccount() {
        final FirebaseUser user = this.auth.getCurrentUser();
        String owner = user == null ? null : user.getUid();
        if (!Objects.equals(this.nameOwner, owner)) {
            this.names.clear();
            this.nameOwner = owner;
        }
        if (user == null) {
            login();
            return;
        }
        if (!user.isEmailVerified()) {
            screen("E-mail megerősítése", true);
            label("Nyisd meg az e-mailben kapott linket, majd térj vissza ide.", 16);
            button("Megerősítettem", () -> reloadEmailVerification(user));
            button("Megerősítő levél küldése", () -> sendVerificationEmail(user));
            button("Kijelentkezés", this::signOut);
            return;
        }
        checkSecondFactor(user);
    }

    private void openVerifiedAccount(FirebaseUser user) {
        registerDevice();
        String requested = this.pendingPeer;
        this.pendingPeer = null;
        if (!validTarget(requested)) {
            restoredDraft = null;
            contacts(user);
        } else {
            conversation(requested);
            restoreDraft(user, requested);
        }
    }

    private void reloadEmailVerification(final FirebaseUser user) {
        user.reload().addOnCompleteListener(this, (task) -> onEmailVerificationReloaded(user, task));
    }

    private void onEmailVerificationReloaded(FirebaseUser user, Task<?> task) {
        if (task.isSuccessful() && user.isEmailVerified()) {
            user.getIdToken(true).addOnSuccessListener(this, (obj) -> onVerifiedTokenRefreshed((GetTokenResult) obj)).addOnFailureListener(this, (exc) -> onVerifiedTokenRefreshFailed(exc));
        } else {
            this.status.setText("Az e-mail-cím megerősítése még nem látszik.");
        }
    }

    private void onVerifiedTokenRefreshed(GetTokenResult ignored) {
        openAccount();
    }

    private void onVerifiedTokenRefreshFailed(Exception error) {
        this.status.setText("Nem sikerült ellenőrizni a fiókot.");
    }

    private void sendVerificationEmail(FirebaseUser user) {
        user.sendEmailVerification().addOnCompleteListener(this, (task) -> showVerificationEmailResult(task));
    }

    private void showVerificationEmailResult(Task<?> task) {
        this.status.setText(task.isSuccessful() ? "A levél elküldve." : "A levélküldés sikertelen.");
    }

    private void checkSecondFactor(FirebaseUser user) {
        screen("Bejelentkezés ellenőrzése");
        long requestScreen = generation;
        user.getIdToken(false).addOnCompleteListener(this, result -> {
            if (requestScreen != generation) return;
            if (!result.isSuccessful() || result.getResult() == null) {
                status.setText("A bejelentkezést nem sikerült ellenőrizni.");
                button("Újra", this::openAccount);
                button("Kijelentkezés", this::signOut);
                return;
            }
            if (AuthenticatorCode.hasTotpClaim(result.getResult().getClaims())) {
                openVerifiedAccount(user);
                return;
            }
            if (user.getMultiFactor().getEnrolledFactors().stream().anyMatch(TotpMultiFactorInfo.class::isInstance)) {
                auth.signOut();
                login();
                status.setText("A folytatáshoz jelentkezz be a hitelesítő kóddal.");
                return;
            }
            offerAuthenticator(user);
        });
    }

    private void offerAuthenticator(FirebaseUser user) {
        screen("Google Hitelesítő beállítása", true);
        label("Ez a tesztkiadás. A beállítást külön tesztfiókkal próbáld ki. A hozzáadott hitelesítő a fiók minden következő belépésére érvényes.", 16);
        button("Hitelesítő összekapcsolása", () -> {
            long requestScreen = generation;
            setActionsEnabled(false);
            user.getMultiFactor().getSession().onSuccessTask(TotpMultiFactorGenerator::generateSecret)
                    .addOnCompleteListener(this, result -> {
                        if (requestScreen != generation) return;
                        setActionsEnabled(true);
                        if (result.isSuccessful()) {
                            showAuthenticatorKey(user, result.getResult());
                        } else {
                            status.setText(authenticatorError(result.getException(), "A hitelesítő beállítása nem indult el."));
                        }
                    });
        });
        button("Kijelentkezés", this::signOut);
    }

    private void showAuthenticatorKey(FirebaseUser user, TotpSecret secret) {
        screen("Hitelesítő összekapcsolása", true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        label("A Google Hitelesítőben olvasd be a QR-kódot, vagy add meg az időalapú kulcsot kézzel.", 16);
        String uri = secret.generateQrCodeUrl(user.getEmail(), "Saját Messenger");
        try {
            ImageView qr = new ImageView(this);
            qr.setImageBitmap(AuthenticatorCode.qrImage(uri));
            qr.setContentDescription("Google Hitelesítő QR-kód");
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(176), dp(176));
            size.gravity = Gravity.CENTER_HORIZONTAL;
            layout.addView(qr, size);
        } catch (WriterException error) {
            status.setText("A QR-kód helyett a beállítókulcs használható.");
        }
        label(secret.getSharedSecretKey(), 18);
        final EditText code = authenticatorCodeField();
        button("Kód ellenőrzése és mentés", () -> {
            String value = code.getText().toString().trim();
            if (!AuthenticatorCode.isValid(value)) {
                status.setText("Hat számjegyet adj meg.");
                return;
            }
            long requestScreen = generation;
            setActionsEnabled(false);
            user.getMultiFactor().enroll(TotpMultiFactorGenerator.getAssertionForEnrollment(secret, value), "Google Hitelesítő")
                    .addOnCompleteListener(this, result -> {
                        if (requestScreen != generation) return;
                        setActionsEnabled(true);
                        if (!result.isSuccessful()) {
                            status.setText(authenticatorError(result.getException(), "A kód hibás vagy lejárt. Próbáld meg a friss kóddal."));
                            return;
                        }
                        auth.signOut();
                        login();
                        status.setText("A hitelesítő elkészült. Jelentkezz be újra, majd add meg az aktuális kódot.");
                    });
        });
        button("Mégse", () -> offerAuthenticator(user));
    }

    private void requestAuthenticatorCode(MultiFactorResolver resolver) {
        TotpMultiFactorInfo factor = null;
        for (MultiFactorInfo hint : resolver.getHints()) {
            if (hint instanceof TotpMultiFactorInfo totp) {
                factor = totp;
                break;
            }
        }
        if (factor == null) {
            status.setText("Ehhez a fiókhoz nincs támogatott hitelesítő alkalmazás beállítva.");
            return;
        }
        String enrollmentId = factor.getUid();
        screen("Google Hitelesítő", true);
        label("Írd be a Saját Messenger mellett látható hatjegyű kódot.", 16);
        EditText code = authenticatorCodeField();
        button("Belépés", () -> {
            String value = code.getText().toString().trim();
            if (!AuthenticatorCode.isValid(value)) {
                status.setText("Hat számjegyet adj meg.");
                return;
            }
            long requestScreen = generation;
            setActionsEnabled(false);
            resolver.resolveSignIn(TotpMultiFactorGenerator.getAssertionForSignIn(enrollmentId, value))
                    .addOnCompleteListener(this, result -> {
                        if (requestScreen != generation) return;
                        setActionsEnabled(true);
                        if (result.isSuccessful()) {
                            openAccount();
                        } else {
                            code.setText("");
                            status.setText(authenticatorError(result.getException(), "A kód hibás vagy lejárt. Próbáld meg a friss kóddal."));
                        }
                    });
        });
        button("Vissza a belépéshez", this::login);
    }

    private EditText authenticatorCodeField() {
        EditText code = field("Hatjegyű kód", android.text.InputType.TYPE_CLASS_NUMBER);
        code.setFilters(new InputFilter[] { new InputFilter.LengthFilter(6) });
        return code;
    }

    private void setActionsEnabled(boolean enabled) {
        for (int i = 0; i < layout.getChildCount(); i++) {
            if (layout.getChildAt(i) instanceof Button action) action.setEnabled(enabled);
        }
    }

    private String authenticatorError(Exception failure, String fallback) {
        if (failure instanceof FirebaseAuthException authFailure) {
            return switch (authFailure.getErrorCode()) {
                case "ERROR_OPERATION_NOT_ALLOWED", "ERROR_UNSUPPORTED_TENANT_OPERATION" ->
                        "A Firebase-projektben a hitelesítő alkalmazás még nincs engedélyezve.";
                case "ERROR_REQUIRES_RECENT_LOGIN", "ERROR_SESSION_EXPIRED" ->
                        "A munkamenet lejárt. Jelentkezz ki, majd lépj be újra.";
                default -> fallback;
            };
        }
        return fallback;
    }

    private void login() {
        screen("Saját Messenger Teszt", true);
        final EditText email = field("E-mail-cím", 33);
        final EditText password = field("Jelszó", 129);
        email.setAutofillHints(View.AUTOFILL_HINT_EMAIL_ADDRESS);
        password.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        button("Belépés", () -> signIn(email, password));
        button("Új fiók", () -> createAccount(email, password));
    }

    private void signIn(EditText email, EditText password) {
        authenticate(email, password, false);
    }

    private void createAccount(EditText email, EditText password) {
        authenticate(email, password, true);
    }

    private void authenticate(EditText email, EditText pass, final boolean create) {
        String address = email.getText().toString().trim();
        String password = pass.getText().toString();
        if (address.isEmpty() || password.length() < 6) {
            this.status.setText("Adj meg e-mail-címet és legalább 6 karakteres jelszót.");
            return;
        }
        final long screen = this.generation;
        setActionsEnabled(false);
        Task<AuthResult> task = create ? this.auth.createUserWithEmailAndPassword(address, password) : this.auth.signInWithEmailAndPassword(address, password);
        task.addOnCompleteListener(this, (task2) -> handleSignInResult(screen, create, task2));
    }

    private void handleSignInResult(long screen, boolean create, Task<AuthResult> result) {
        if (screen != this.generation) {
            return;
        }
        setActionsEnabled(true);
        if (result.getException() instanceof FirebaseAuthMultiFactorException challenge) {
            requestAuthenticatorCode(challenge.getResolver());
            return;
        }
        if (!result.isSuccessful()) {
            this.status.setText("A művelet sikertelen. Ellenőrizd az adatokat.");
            return;
        }
        if (create && this.auth.getCurrentUser() != null) {
            this.auth.getCurrentUser().sendEmailVerification();
        }
        openAccount();
    }

    private void contacts(final FirebaseUser user) {
        screen("Beszélgetések");
        button(NOTES, () -> openNotes(user));
        button("Saját azonosító másolása", () -> copyAccountId(user));
        final EditText id = field("A másik fél Messenger-azonosítója", 1);
        button("Beszélgetés megnyitása", () -> openEnteredContact(id));
        ScrollView saved = new ScrollView(this);
        this.conversationList = new LinearLayout(this);
        this.conversationList.setOrientation(1);
        saved.addView(this.conversationList);
        this.layout.addView(saved, new LinearLayout.LayoutParams(-1, 0, 1.0f));
        loadConversations();
        button("Kijelentkezés", this::signOut);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) {
            button("Értesítések engedélyezése", () -> requestNotificationPermission());
        }
    }

    private void openNotes(FirebaseUser user) {
        conversation(user.getUid());
    }

    private void copyAccountId(FirebaseUser user) {
        ((ClipboardManager) getSystemService(ClipboardManager.class)).setPrimaryClip(ClipData.newPlainText("Messenger-azonosító", user.getUid()));
        this.status.setText("Azonosító a vágólapon.");
    }

    private void openEnteredContact(EditText id) {
        String target = id.getText().toString().trim();
        if (!validPeer(target)) {
            this.status.setText("Adj meg egy másik fiók érvényes azonosítóját.");
        } else {
            conversation(target);
        }
    }

    private void requestNotificationPermission() {
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }

    private HashMap<String, Long> savedConversations() {
        String uid = this.auth.getCurrentUser().getUid();
        SharedPreferences preferences = getPreferences(0);
        final HashMap<String, Long> partners = new HashMap<>();
        try {
            final JSONObject saved = new JSONObject(preferences.getString(conversationCacheKey(uid), "{}"));
            saved.keys().forEachRemaining((obj) -> readCachedConversation(partners, saved, (String) obj));
        } catch (JSONException e) {
        }
        return partners;
    }

    private void readCachedConversation(HashMap<String, Long> partners, JSONObject saved, String id) {
        if (validPeer(id)) {
            partners.put(id, Long.valueOf(saved.optLong(id)));
        }
    }

    private void loadConversations() {
        renderConversations(savedConversations());
        request("GET", "/conversations", null, (jSONObject) -> updateConversationList(jSONObject));
    }

    private void updateConversationList(JSONObject result) {
        JSONArray entries;
        if (result == null || this.conversationList == null || (entries = result.optJSONArray("conversations")) == null) {
            return;
        }
        HashMap<String, Long> partners = savedConversations();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry != null) {
                String id = entry.optString("peer");
                if (validPeer(id)) {
                    partners.merge(id, Long.valueOf(entry.optLong("updated")), (obj, obj2) -> Long.valueOf(Math.max(((Long) obj).longValue(), ((Long) obj2).longValue())));
                    rememberName(id, entry.isNull("name") ? "" : entry.optString("name"));
                }
            }
        }
        saveConversations(partners);
        renderConversations(partners);
    }

    private void saveConversations(HashMap<String, Long> partners) {
        getPreferences(0).edit().putString(conversationCacheKey(this.auth.getCurrentUser().getUid()), new JSONObject(partners).toString()).apply();
    }

    private void renderConversations(final HashMap<String, Long> partners) {
        this.conversationList.removeAllViews();
        ArrayList<String> ordered = new ArrayList<>(partners.keySet());
        ordered.sort((obj, obj2) -> MainActivity.compareConversations(partners, (String) obj, (String) obj2));
        Iterator<String> it = ordered.iterator();
        while (it.hasNext()) {
            final String id = it.next();
            Button open = new Button(this);
            open.setAllCaps(false);
            open.setText(this.names.getOrDefault(id, id));
            open.setOnClickListener((view) -> openListedConversation(id, view));
            this.conversationList.addView(open, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private static int compareConversations(HashMap<String, Long> partners, String a, String b) {
        int byActivity = Long.compare(((Long) partners.get(b)).longValue(), ((Long) partners.get(a)).longValue());
        return byActivity != 0 ? byActivity : a.compareTo(b);
    }

    private void openListedConversation(String id, View view) {
        conversation(id);
    }

    private boolean validTarget(String value) {
        return (this.auth.getCurrentUser() == null || value == null || !value.matches("[A-Za-z0-9_-]{1,128}")) ? false : true;
    }

    private boolean validPeer(String value) {
        return validTarget(value) && !this.auth.getCurrentUser().getUid().equals(value);
    }

    private void conversation(final String target) {
        boolean personalNotes = target.equals(this.auth.getCurrentUser().getUid());
        screen(personalNotes ? NOTES : this.names.getOrDefault(target, target));
        this.peer = target;
        this.cursor = 0L;
        this.showLatest = false;
        this.pendingNonce = null;
        this.pendingText = null;
        this.draftFile = null;
        this.draftFileNonce = null;
        this.draftFileName = null;
        if (!personalNotes) {
            HashMap<String, Long> partners = savedConversations();
            partners.put(target, Long.valueOf(System.currentTimeMillis()));
            saveConversations(partners);
        }
        button("Vissza a beszélgetésekhez", () -> openAccount());
        if (!personalNotes) {
            final Button rename = button("Név szerkesztése", () -> editPartnerName(target));
            rename.setEnabled(false);
            request("GET", "/contacts/name?peer=" + target, null, (jSONObject) -> applyContactName(target, rename, jSONObject));
        }
        this.messages = new LinearLayout(this);
        this.messages.setOrientation(1);
        this.scroll = new ScrollView(this);
        this.scroll.addView(this.messages);
        this.layout.addView(this.scroll, new LinearLayout.LayoutParams(-1, 0, 1.0f));
        final EditText input = field("Írj üzenetet", 147457);
        input.setLines(5);
        input.setGravity(8388659);
        this.sendMessage = button("Küldés", () -> sendCurrentMessage(input));
        this.attachmentStatus = label("", 14);
        this.attachmentStatus.setVisibility(8);
        this.attachmentStatus.setAccessibilityLiveRegion(1);
        this.attachFile = button("Fájl csatolása", () -> pickFile());
        this.removeAttachment = button("Csatolás eltávolítása", () -> removeDraftAttachment());
        this.removeAttachment.setVisibility(8);
        scheduleRefresh(0L);
    }

    private void applyContactName(String target, Button rename, JSONObject result) {
        if (result != null) {
            rememberName(target, result.optString("name"));
            this.heading.setText(this.names.getOrDefault(target, target));
        }
        rename.setEnabled(true);
    }

    private void sendCurrentMessage(EditText input) {
        send(input, this.sendMessage);
    }

    private void removeDraftAttachment() {
        clearAttachment();
        this.attachmentStatus.setVisibility(8);
    }

    private void rememberName(String target, String name) {
        if (!name.isEmpty()) {
            this.names.put(target, name);
        } else {
            this.names.remove(target);
        }
    }

    private void editPartnerName(final String target) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        input.setHint("Üresen hagyva az azonosító látszik");
        input.setText(this.names.getOrDefault(target, ""));
        input.setSelectAllOnFocus(true);
        final EditText pin = new EditText(this);
        pin.setHint("PIN-kód");
        pin.setInputType(18);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(1);
        form.setPadding(dp(24.0f), 0, dp(24.0f), 0);
        form.addView(input, new LinearLayout.LayoutParams(-1, -2));
        form.addView(pin, new LinearLayout.LayoutParams(-1, -2));
        final AlertDialog editor = new AlertDialog.Builder(this).setTitle("Partner neve").setView(form).setNegativeButton("Mégse", (DialogInterface.OnClickListener) null).setPositiveButton("Mentés", (DialogInterface.OnClickListener) null).show();
        final Button save = editor.getButton(-1);
        save.setOnClickListener((view) -> submitContactName(pin, input, save, target, editor, view));
    }

    private void submitContactName(final EditText pin, EditText input, final Button save, final String target, final AlertDialog editor, View view) {
        String digits = pin.getText().toString();
        if (!digits.matches("[0-9]{4}")) {
            pin.setError("Adj meg négy számjegyet.");
            pin.requestFocus();
            return;
        }
        String name = input.getText().toString().trim();
        save.setEnabled(false);
        try {
            JSONObject body = new JSONObject().put("name", name).put("pin", digits);
            request("POST", "/contacts/name?peer=" + target, body, (jSONObject) -> showContactNameResult(save, editor, pin, target, jSONObject));
        } catch (JSONException e) {
            save.setEnabled(true);
        }
    }

    private void showContactNameResult(Button save, AlertDialog editor, EditText pin, String target, JSONObject result) {
        save.setEnabled(true);
        if (result == null) {
            if (editor.isShowing()) {
                pin.setText("");
                pin.setError("Hibás PIN-kód, vagy a mentés nem sikerült.");
                pin.requestFocus();
                return;
            }
            return;
        }
        rememberName(target, result.optString("name"));
        this.heading.setText(this.names.getOrDefault(target, target));
        editor.dismiss();
        Toast.makeText(this, "Név mentve.", 0).show();
    }

    public void pickFile() {
        selectFile(new Intent("android.intent.action.OPEN_DOCUMENT").setType("*/*"), 20, 0L, -1L);
    }

    private void saveFile(long id, String name, long size) {
        selectFile(new Intent("android.intent.action.CREATE_DOCUMENT").setType("application/octet-stream").putExtra("android.intent.extra.TITLE", name), 21, id, size);
    }

    private void selectFile(Intent intent, int code, long id, long size) {
        FirebaseUser user = this.auth.getCurrentUser();
        if (user == null || this.peer == null) {
            return;
        }
        this.filePeer = this.peer;
        this.fileOwner = user.getUid();
        this.fileId = id;
        this.downloadSize = size;
        try {
            startActivityForResult(intent.addCategory("android.intent.category.OPENABLE"), code);
        } catch (ActivityNotFoundException e) {
            this.status.setText("A fájlválasztó nem érhető el.");
            this.fileOwner = null;
            this.filePeer = null;
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        FirebaseUser currentUser;
        super.onActivityResult(code, result, data);
        if (code == 20 || code == 21) {
            final String partner = this.filePeer;
            String owner = this.fileOwner;
            final long id = this.fileId;
            final long expectedSize = this.downloadSize;
            this.fileOwner = null;
            this.filePeer = null;
            this.fileId = 0L;
            this.downloadSize = -1L;
            if (this.auth != null) {
                currentUser = this.auth.getCurrentUser();
            } else {
                currentUser = null;
            }
            FirebaseUser user = currentUser;
            final Uri uri = data != null ? data.getData() : null;
            if (result == -1 && uri != null && user != null && user.getUid().equals(owner) && validTarget(partner)) {
                if (code == 20) {
                    if (partner.equals(this.peer)) {
                        final long origin = this.generation;
                        showAttachment("Fájl előkészítése…");
                        this.attachFile.setEnabled(false);
                        this.sendMessage.setEnabled(false);
                        this.network.execute(() -> readAttachmentName(uri, origin));
                        return;
                    }
                    return;
                }
                final long origin2 = this.generation;
                this.status.setText("Fájl mentése…");
                user.getIdToken(false).addOnCompleteListener(this, (task) -> downloadWithCredentials(origin2, partner, id, uri, expectedSize, task));
            }
        }
    }

    private void readAttachmentName(final Uri uri, final long origin) {
        final String name = fileName(uri);
        runOnUiThread(() -> setSelectedAttachment(origin, uri, name));
    }

    private void setSelectedAttachment(long origin, Uri uri, String name) {
        if (origin != this.generation) {
            return;
        }
        this.draftFile = uri;
        this.draftFileName = name;
        this.draftFileNonce = UUID.randomUUID().toString();
        showAttachment("Csatolva: " + name);
        this.removeAttachment.setVisibility(0);
        this.attachFile.setEnabled(true);
        this.sendMessage.setEnabled(true);
    }

    private void downloadWithCredentials(final long origin, final String partner, final long id, final Uri uri, final long expectedSize, Task<GetTokenResult> credentials) {
        if (credentials.isSuccessful()) {
            final String identity = credentials.getResult().getToken();
            this.network.execute(() -> downloadAttachment(partner, id, identity, uri, expectedSize, origin));
        } else if (origin == this.generation) {
            this.status.setText("A fájl mentése nem sikerült.");
        }
    }

    private void downloadAttachment(String partner, long id, String identity, Uri uri, long expectedSize, final long origin) {
        String feedback;
        try {
            MessengerApi.download("/files/" + partner + "/" + id, identity, getContentResolver(), uri, expectedSize);
            feedback = "Fájl mentve.";
        } catch (Exception e) {
            try {
                DocumentsContract.deleteDocument(getContentResolver(), uri);
            } catch (Exception e2) {
            }
            feedback = "A fájl mentése nem sikerült.";
        }
        final String message = feedback;
        runOnUiThread(() -> showDownloadResult(origin, message));
    }

    private void showDownloadResult(long origin, String message) {
        if (origin != this.generation) {
            if (!isDestroyed()) {
                Toast.makeText(this, message, 0).show();
                return;
            }
            return;
        }
        this.status.setText(message);
    }

    private void showAttachment(String message) {
        this.attachmentStatus.setVisibility(0);
        this.attachmentStatus.setText(message);
    }

    private void clearAttachment() {
        this.draftFile = null;
        this.draftFileNonce = null;
        this.draftFileName = null;
        this.removeAttachment.setVisibility(8);
    }

    private void sendAttachment(final EditText input, final Button send) {
        FirebaseUser user = this.auth.getCurrentUser();
        if (user == null) {
            return;
        }
        final String partner = this.peer;
        final long origin = this.generation;
        final Uri uri = this.draftFile;
        final String name = this.draftFileName;
        final String nonce = this.draftFileNonce;
        showAttachment("Küldés: " + name + "…");
        send.setEnabled(false);
        input.setEnabled(false);
        this.attachFile.setEnabled(false);
        this.removeAttachment.setEnabled(false);
        user.getIdToken(false).addOnCompleteListener(this, (task) -> uploadWithCredentials(origin, input, send, name, partner, nonce, uri, task));
    }

    private void uploadWithCredentials(final long origin, final EditText input, final Button send, final String name, final String partner, final String nonce, final Uri uri, Task<GetTokenResult> credentials) {
        if (origin != this.generation) {
            return;
        }
        if (!credentials.isSuccessful()) {
            finishAttachment(input, send, false, "Sikertelen küldés: " + name);
        } else {
            final String identity = credentials.getResult().getToken();
            this.network.execute(() -> uploadAttachment(partner, identity, name, nonce, uri, origin, input, send));
        }
    }

    private void uploadAttachment(String partner, String identity, String name, String nonce,
            Uri uri, long origin, EditText input, Button send) {
        boolean sent;
        String feedback;
        try {
            MessengerApi.upload("/files/" + partner, identity, name, nonce, getContentResolver(), uri);
            sent = true;
            feedback = "Elküldve: " + name;
        } catch (MessengerApi.FileTooLarge error) {
            sent = false;
            feedback = "Túl nagy (legfeljebb 8 MB): " + name;
        } catch (Exception error) {
            sent = false;
            feedback = "Sikertelen küldés: " + name;
        }
        final boolean uploaded = sent;
        final String message = feedback;
        runOnUiThread(() -> showUploadResult(origin, input, send, uploaded, message));
    }

    private void showUploadResult(long origin, EditText input, Button send, boolean uploaded, String message) {
        if (origin == this.generation) {
            finishAttachment(input, send, uploaded, message);
        }
    }

    private void finishAttachment(EditText input, Button send, boolean sent, String feedback) {
        send.setEnabled(true);
        input.setEnabled(true);
        this.attachFile.setEnabled(true);
        this.removeAttachment.setEnabled(true);
        showAttachment(feedback);
        if (sent) {
            clearAttachment();
            this.showLatest = true;
            scheduleRefresh(0L);
            if (!input.getText().toString().trim().isEmpty()) {
                send(input, send);
            }
        }
    }

    private String fileName(Uri uri) {
        try (Cursor info = getContentResolver().query(uri, new String[]{"_display_name"}, null, null, null)) {
            if (info != null && info.moveToFirst()) {
                String name = info.getString(0);
                if (name != null && !name.trim().isEmpty()) return name.substring(0, Math.min(200, name.length()));
            }
        } catch (RuntimeException error) {
            // Some document providers do not expose display names.
        }
        return "melléklet";
    }

    private void send(final EditText input, final Button send) {
        final String content = input.getText().toString().trim();
        if ((content.isEmpty() && this.draftFile == null) || content.length() > 2000) {
            this.status.setText("Az üzenet hossza 1–2000 karakter lehet.");
            return;
        }
        if (this.draftFile != null) {
            sendAttachment(input, send);
            return;
        }
        if (!content.equals(this.pendingText)) {
            this.pendingText = content;
            this.pendingNonce = UUID.randomUUID().toString();
        }
        send.setEnabled(false);
        try {
            JSONObject body = new JSONObject().put("content", content).put("nonce", this.pendingNonce);
            request("POST", "/messages/" + this.peer, body, (jSONObject) -> showSendResult(send, input, content, jSONObject));
        } catch (JSONException e) {
            send.setEnabled(true);
        }
    }

    private void showSendResult(Button send, EditText input, String content, JSONObject result) {
        send.setEnabled(true);
        if (result == null) {
            this.status.setText("Sikertelen küldés. Próbáld újra.");
            return;
        }
        if (input.getText().toString().trim().equals(content)) {
            input.setText("");
        }
        this.pendingNonce = null;
        this.pendingText = null;
        this.showLatest = true;
        scheduleRefresh(0L);
    }

    private void scheduleRefresh(long delay) {
        this.handler.removeCallbacks(this.refresh);
        if (!this.visible || this.peer == null) {
            return;
        }
        this.handler.postDelayed(this.refresh, delay);
    }

    public void refresh() {
        if (!this.visible || this.peer == null) {
            return;
        }
        request("GET", "/messages/" + this.peer + "?after=" + this.cursor, null, (jSONObject) -> showFetchedMessages(jSONObject));
    }

    private void showFetchedMessages(JSONObject result) {
        boolean scrollToTop;
        JSONArray list = result == null ? null : result.optJSONArray("messages");
        long j = 0;
        if (list == null) {
            this.status.setText("Kapcsolódás…");
        } else {
            this.status.setText("");
            final int previousHeight = this.messages.getHeight();
            final int previousScroll = this.scroll.getScrollY();
            boolean scrollToTop2 = previousScroll == 0 || this.showLatest;
            long previousCursor = this.cursor;
            int i = 0;
            while (i < list.length()) {
                JSONObject item = list.optJSONObject(i);
                if (item != null) {
                    scrollToTop = scrollToTop2;
                    if (item.optLong("id") > this.cursor) {
                        this.cursor = item.optLong("id");
                        addMessage(item);
                    }
                } else {
                    scrollToTop = scrollToTop2;
                }
                i++;
                scrollToTop2 = scrollToTop;
            }
            final boolean scrollToTop3 = scrollToTop2;
            long oldestId = result.optLong("oldest_id", 0L);
            for (int i2 = this.messages.getChildCount() - 1; i2 >= 0 && ((Long) this.messages.getChildAt(i2).getTag()).longValue() < oldestId; i2--) {
                this.messages.removeViewAt(i2);
            }
            if (this.cursor != previousCursor || this.showLatest) {
                this.showLatest = false;
                final ScrollView currentScroll = this.scroll;
                final LinearLayout currentMessages = this.messages;
                currentScroll.post(() -> restoreMessageScroll(currentScroll, scrollToTop3, previousScroll, currentMessages, previousHeight));
            }
        }
        if (list == null) {
            j = 5000;
        } else if (list.length() != 100) {
            j = 2500;
        }
        scheduleRefresh(j);
    }

    private void restoreMessageScroll(ScrollView currentScroll, boolean scrollToTop, int previousScroll, LinearLayout currentMessages, int previousHeight) {
        int height;
        if (this.scroll == currentScroll) {
            if (scrollToTop) {
                height = 0;
            } else {
                height = (currentMessages.getHeight() + previousScroll) - previousHeight;
            }
            currentScroll.scrollTo(0, height);
        }
    }

    private void addMessage(final JSONObject item) {
        boolean mine = this.auth.getCurrentUser().getUid().equals(item.optString("sender"));
        LinearLayout linearLayout = new LinearLayout(this);
        linearLayout.setOrientation(1);
        linearLayout.setTag(Long.valueOf(item.optLong("id")));
        linearLayout.setPadding(dp(12.0f), dp(10.0f), dp(12.0f), dp(10.0f));
        linearLayout.setBackgroundColor(mine ? Color.rgb(194, 225, 250) : -1);
        TextView sender = new TextView(this);
        String senderName = mine ? "Én" : "Partner";
        long sentAt = item.optLong("sent_at", 0L);
        if (sentAt > 0) {
            String time = MESSAGE_DATE.format(Instant.ofEpochMilli(sentAt).atZone(ZoneId.systemDefault()));
            senderName = senderName + " · " + time;
        }
        sender.setText(senderName);
        sender.setTextSize(13.0f);
        sender.setTextColor(Color.rgb(25, 48, 72));
        linearLayout.addView(sender);
        TextView content = new TextView(this);
        content.setText(item.optString("content"));
        content.setTextSize(16.0f);
        content.setTextColor(Color.rgb(25, 48, 72));
        content.setTextIsSelectable(true);
        linearLayout.addView(content);
        final String attachment = item.isNull("file_name") ? "" : item.optString("file_name", "");
        if (!attachment.isEmpty()) {
            Button download = new Button(this);
            download.setAllCaps(false);
            download.setText("Fájl mentése");
            download.setOnClickListener((view) -> saveMessageAttachment(item, attachment, view));
            linearLayout.addView(download);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(mine ? dp(32.0f) : 0, 0, mine ? 0 : dp(32.0f), dp(8.0f));
        this.messages.addView(linearLayout, 0, params);
    }

    private void saveMessageAttachment(JSONObject item, String attachment, View view) {
        saveFile(item.optLong("id"), attachment, item.optLong("file_size", -1L));
    }

    private void request(final String method, final String path, final JSONObject body, final Result callback) {
        FirebaseUser user = this.auth.getCurrentUser();
        if (user == null) {
            return;
        }
        final long origin = this.generation;
        user.getIdToken(false).addOnCompleteListener(this, (task) -> sendAuthenticatedRequest(origin, callback, method, path, body, task));
    }

    private void sendAuthenticatedRequest(final long origin, final Result callback, final String method, final String path, final JSONObject body, Task<GetTokenResult> credentials) {
        if (origin != this.generation) {
            return;
        }
        if (!credentials.isSuccessful()) {
            callback.accept(null);
        } else {
            final String token = credentials.getResult().getToken();
            this.network.execute(() -> executeRequest(method, path, token, body, origin, callback));
        }
    }

    private void executeRequest(String method, String path, String token, JSONObject body, final long origin, final Result callback) {
        JSONObject response = null;
        try {
            response = MessengerApi.request(method, path, token, body);
        } catch (Exception e) {
        }
        final JSONObject result = response;
        runOnUiThread(() -> deliverResponse(origin, callback, result));
    }

    private void deliverResponse(long origin, Result callback, JSONObject result) {
        if (origin == this.generation) {
            callback.accept(result);
        }
    }

    private void registerDevice() {
        final FirebaseUser user = this.auth.getCurrentUser();
        FirebaseMessaging.getInstance().getToken().addOnSuccessListener(this, (obj) -> sendPushRegistration(user, (String) obj));
    }

    private void sendPushRegistration(FirebaseUser user, String device) {
        FirebaseUser current = this.auth.getCurrentUser();
        if (current == null || !current.getUid().equals(user.getUid())) {
            return;
        }
        try {
            request("POST", "/device", new JSONObject().put("token", device), (jSONObject) -> showPushRegistrationResult(jSONObject));
        } catch (JSONException e) {
        }
    }

    private void showPushRegistrationResult(JSONObject result) {
        if (result == null) {
            this.status.setText("Az értesítések regisztrációja sikertelen.");
        }
    }

    public void signOut() {
        this.auth.signOut();
        FirebaseMessaging.getInstance().deleteToken();
        this.pendingPeer = null;
        Toast.makeText(this, "Kijelentkeztél.", 0).show();
        login();
    }
}
