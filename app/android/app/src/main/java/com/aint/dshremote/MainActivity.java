package com.aint.dshremote;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.aint.dshremote.ui.ChatScreen;
import com.aint.dshremote.ui.PairLink;
import com.aint.dshremote.ui.PairingScreen;
import com.aint.dshremote.ui.PendingStore;
import com.aint.dshremote.ui.ScreenHost;
import com.aint.dshremote.ui.SessionsScreen;
import com.aint.dshremote.ui.UiKit;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * Router for the three screens. It owns the process-wide pieces (Prefs, Api, the io thread, the
 * LiveLink listener, the foreground service and the inset-aware container) and hands the shared
 * state to {@link PairingScreen}, {@link SessionsScreen} and {@link ChatScreen}.
 */
public class MainActivity extends Activity implements ScreenHost, LiveLink.Listener {

    private static final int REQ_PICK_FILE = 1001;
    private static final int REQ_NOTIFICATIONS = 1002;
    private static final int REQ_SCAN = 1003;
    /** Notification tap: open this session's chat instead of the list. */
    public static final String EXTRA_OPEN_SESSION = "open_session";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private Prefs prefs;
    private Api api;
    private String sessionId;
    private Uri sharedUri;

    private SessionsScreen sessions;
    private ChatScreen chat;
    private PairingScreen pairing;
    /** A QR link that arrived before the pairing screen existed. */
    private PairLink pendingPairLink;
    private String lastPairLink;
    private long lastPairLinkAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        // Pending cards are no longer dropped on recreation: they are re-read from the plugin
        // on every connect, so a rotation or a cold start recovers anything still waiting.
        LiveLink.get().addListener(this);
        requestNotificationPermission();

        if (prefs.token().isEmpty() || prefs.server().isEmpty()) {
            showPairing();
        } else {
            connect();
        }

        handleShareIntent(getIntent());
        openSessionFromIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
        openSessionFromIntent(intent);
    }

    /** A pending-card notification opens the session it belongs to. */
    private void openSessionFromIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String sid = intent.getStringExtra(EXTRA_OPEN_SESSION);
        if (sid == null || sid.isEmpty()) {
            return;
        }
        intent.removeExtra(EXTRA_OPEN_SESSION);
        if (api == null) {
            return;
        }
        String title = sessions != null ? sessions.titleForSession(sid) : null;
        showChat(sid, title == null || title.isEmpty() ? "会话" : title);
    }

    /**
     * Receives a file shared from another app (QQ, WeChat, any file manager). Those apps keep
     * their chat files in private storage that no third-party app can read on Android 11+, so
     * sharing is the supported way in. The file is staged, never sent immediately.
     */
    private void handleShareIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();

        // The desktop QR encodes dshremote://pair?...; the camera app opens exactly that.
        if (Intent.ACTION_VIEW.equals(action) && PairLink.isPairLink(intent.getData())) {
            acceptPairLink(intent.getDataString());
            return;
        }

        // SEND/SEND_MULTIPLE is the system share sheet; VIEW is what QQ's "用其他应用打开" uses.
        if (!Intent.ACTION_SEND.equals(action)
                && !Intent.ACTION_SEND_MULTIPLE.equals(action)
                && !Intent.ACTION_VIEW.equals(action)) {
            return;
        }

        Uri uri = null;
        if (Intent.ACTION_VIEW.equals(action)) {
            uri = intent.getData();
        }
        if (uri == null) {
            Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) {
                uri = (Uri) stream;
            }
        }

        // A multi-file share arrives as ClipData; stage every item.
        List<Uri> shared = new ArrayList<>();
        if (intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
            ClipData clip = intent.getClipData();
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri item = clip.getItemAt(i).getUri();
                if (item != null) {
                    shared.add(item);
                }
            }
        }
        if (shared.isEmpty() && uri != null) {
            shared.add(uri);
        }
        if (shared.isEmpty()) {
            return;
        }

        if (sessionId != null && chat != null) {
            for (Uri item : shared) {
                chat.stageAttachment(item);
            }
            Toast.makeText(this, shared.size() == 1 ? "已添加待发送附件" : "已添加 " + shared.size() + " 个待发送文件",
                    Toast.LENGTH_SHORT).show();
        } else {
            sharedUri = shared.get(0);
            Toast.makeText(this, "请先打开一个会话，附件的说明文字写完再发送", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        LiveLink.get().setAppVisible(true);
        // The foreground service keeps reporting the link while the app is alive (foreground
        // or background), so takeover no longer depends on being in front.
        sendPresence(true);
        if (sessionsVisible() && api != null) sessions.loadSessions();
    }

    @Override
    protected void onPause() {
        LiveLink.get().setAppVisible(false);
        // Deliberately no presence(false): backgrounding must not cancel takeover.
        super.onPause();
    }

    private void sendPresence(boolean visible) {
        final Api current = api;
        if (current == null || prefs.token().isEmpty()) {
            return;
        }
        io.execute(() -> {
            try {
                current.presence(visible);
            } catch (Exception ignored) {
                // Best effort: the service heartbeat retries while the app is linked.
            }
        });
    }

    @Override
    protected void onDestroy() {
        LiveLink.get().removeListener(this);
        super.onDestroy();
        io.shutdownNow();
    }

    /** Gesture or key back: drawer first, then the conversation, then the app. */
    @Override
    public void onBackPressed() {
        if (sessions != null && sessions.visible() && sessions.closeDrawerIfOpen()) {
            return;
        }
        if (sessionId == null) {
            super.onBackPressed();
            return;
        }
        sessionId = null;
        showSessions();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFICATIONS);
    }

    private void connect() {
        api = new Api(prefs.server(), prefs.token());
        startRemoteService();
        showSessions();
        // Pick up anything that is already waiting before the first frame arrives.
        syncPending();
    }

    private void startRemoteService() {
        Intent intent = new Intent(this, RemoteService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
    }

    // ---------- screen switching ----------

    @Override
    public void showPairing() {
        sessionId = null;
        detachScreens();
        pairing = new PairingScreen(this, this::connect);
        pairing.show();
        // A link that arrived while another screen was installed is applied once the
        // pairing screen exists, so scanning from cold start also works.
        if (pendingPairLink != null) {
            PairLink link = pendingPairLink;
            pendingPairLink = null;
            pairing.applyLink(link);
        }
    }

    /** Parses a scanned/opened link; connects directly when this host is already paired. */
    private void acceptPairLink(String raw) {
        // The camera app can deliver the same intent twice within a second (cold start +
        // resume). Only that immediate duplicate is dropped: a deliberate second scan must
        // always do something visible.
        long now = System.currentTimeMillis();
        if (raw == null || (raw.equals(lastPairLink) && now - lastPairLinkAt < 2_000)) {
            return;
        }
        lastPairLink = raw;
        lastPairLinkAt = now;

        PairLink link = PairLink.parse(raw);
        if (link == null) {
            Toast.makeText(this, "链接不完整：缺少地址或配对码", Toast.LENGTH_LONG).show();
            return;
        }

        // A token for this very host may still be good — but verify it instead of silently
        // "connecting" to a token the plugin no longer knows (that looked like a dead scan).
        if (!prefs.token().isEmpty() && sameHost(prefs.server(), link.url)) {
            verifyOrPair(link);
            return;
        }

        if (pairing != null && !sessionsVisible()) {
            pairing.applyLink(link);
            return;
        }
        pendingPairLink = link;
        showPairing();
    }

    /**
     * The scanned host is the one we already paired with. Check the token still works before
     * pretending to connect: after a plugin restart the old token is gone and a silent
     * "connect" would look like the scan did nothing.
     */
    private void verifyOrPair(PairLink link) {
        Toast.makeText(this, "正在确认连接…", Toast.LENGTH_SHORT).show();
        final Api probe = new Api(link.url, prefs.token());
        io.execute(() -> {
            boolean usable;
            try {
                probe.workspaces();
                usable = true;
            } catch (Api.ApiException error) {
                usable = !"unauthorized".equals(error.code());
            } catch (Exception error) {
                // Network trouble: keep the token, the reconnect loop will handle it.
                usable = true;
            }
            final boolean ok = usable;
            main.post(() -> {
                if (ok) {
                    prefs.setServer(link.url);
                    Toast.makeText(this, "已连接到 " + authorityOf(link.url) + "，无需重新配对",
                            Toast.LENGTH_SHORT).show();
                    connect();
                } else {
                    // The token is stale: fall back to a real pairing with the scanned code.
                    pendingPairLink = link;
                    showPairing();
                }
            });
        });
    }

    private static boolean sameHost(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return authorityOf(a).equalsIgnoreCase(authorityOf(b));
    }

    private static String authorityOf(String url) {
        try {
            android.net.Uri uri = android.net.Uri.parse(url);
            String host = uri.getHost();
            if (host == null) {
                return url;
            }
            return uri.getPort() > 0 ? host + ":" + uri.getPort() : host;
        } catch (Exception error) {
            return url;
        }
    }

    @Override
    public void showSessions() {
        sessionId = null;
        detachScreens();
        pairing = null;
        // The instance is kept for the activity's lifetime: the list cache (rows, count,
        // refresh timestamp) must survive a detour through a chat, exactly as before.
        if (sessions == null) {
            sessions = new SessionsScreen(this);
        }
        sessions.show();
    }

    @Override
    public void showChat(String sessionId, String title) {
        Uri initialShare = sharedUri;
        sharedUri = null;
        detachScreens();
        pairing = null;
        Function<String, String> sessionNames =
                sessions != null ? sessions::titleForSession : id -> null;
        this.sessionId = sessionId;
        chat = new ChatScreen(this, sessionId, title, sessionNames, initialShare, this::onBackPressed);
        chat.show();
        // The tray renders what is in the store; a sync covers anything that arrived while
        // no chat was open (or while the stream was down).
        syncPending();
    }

    /** Lets the screen that is being replaced stop touching shared state on late responses. */
    private void detachScreens() {
        if (sessions != null) {
            sessions.detach();
        }
        chat = null;
    }

    /** The session list is only live while it is the installed screen. */
    private boolean sessionsVisible() {
        return sessions != null && sessions.visible();
    }

    /**
     * Hosts one screen in an inset-aware container. targetSdk 35 enforces edge-to-edge,
     * so the IME inset must be applied here or the composer hides under the keyboard.
     */
    @Override
    public void showView(View content) {
        FrameLayout container = new FrameLayout(this);
        container.setBackgroundColor(Color.WHITE);
        container.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            container.setOnApplyWindowInsetsListener((view, windowInsets) -> {
                Insets bars = windowInsets.getInsets(WindowInsets.Type.systemBars());
                Insets ime = windowInsets.getInsets(WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
                if (ime.bottom > 0 && chat != null) chat.scrollToBottom();
                return windowInsets;
            });
            container.requestApplyInsets();
        }

        setContentView(container);
    }

    // ---------- 实时流 ----------

    @Override
    public void onFrame(JSONObject frame) {
        String kind = frame.optString("kind");
        if ("stream-start".equals(kind) || "stream".equals(kind) || "stream-end".equals(kind)) {
            if (sessionId != null && sessionId.equals(frame.optString("sessionId")) && chat != null) {
                chat.onFrame(frame);
            }
            return;
        }

        if ("message".equals(kind)) {
            if (sessionId != null && sessionId.equals(frame.optString("sessionId"))) {
                if (chat != null) chat.onFrame(frame);
            } else if (sessionsVisible() && sessions.shouldReloadOnActivity()) {
                sessions.loadSessions();
            }
        } else if ("approval".equals(kind)) {
            String approvalId = frame.optString("id");
            if (!approvalId.isEmpty()) PendingStore.get().approvals().put(approvalId, frame);
            if (chat != null) chat.addApproval(frame);
            else toastPending(frame);
        } else if ("approval-resolved".equals(kind)) {
            String resolvedId = frame.optString("id");
            PendingStore.get().approvals().remove(resolvedId);
            if (chat != null) chat.removeApproval(resolvedId);
        } else if ("question".equals(kind)) {
            String questionId = frame.optString("id");
            if (!questionId.isEmpty()) PendingStore.get().questions().put(questionId, frame);
            if (chat != null) chat.addQuestion(frame);
            else toastPending(frame);
        } else if ("question-resolved".equals(kind)) {
            String questionId = frame.optString("id");
            PendingStore.get().questions().remove(questionId);
            if (chat != null) chat.removeQuestion(questionId);
        } else if ("sessions-changed".equals(kind)) {
            // The agent created, removed or started/stopped a session; re-read the list.
            if (sessionsVisible()) sessions.loadSessions();
        }
    }

    /**
     * The stream only carries events that happen while it is connected, so every (re)connect
     * and every chat entry re-reads what is still waiting. Without this, a card raised while
     * the phone was asleep or the app was closed simply never appeared.
     */
    private void syncPending() {
        final Api current = api;
        if (current == null || prefs.token().isEmpty()) {
            return;
        }
        io.execute(() -> {
            JSONArray approvals = null;
            JSONArray questions = null;
            try {
                approvals = current.pendingApprovals();
            } catch (Exception ignored) {
                // Offline: the next connect retries.
            }
            try {
                questions = current.pendingQuestions();
            } catch (Exception ignored) {
                // Offline: the next connect retries.
            }
            final JSONArray fetchedApprovals = approvals;
            final JSONArray fetchedQuestions = questions;
            main.post(() -> {
                if (fetchedApprovals != null) {
                    for (int i = 0; i < fetchedApprovals.length(); i++) {
                        JSONObject frame = fetchedApprovals.optJSONObject(i);
                        if (frame == null || frame.optString("id").isEmpty()) continue;
                        PendingStore.get().approvals().put(frame.optString("id"), frame);
                        if (chat != null) chat.addApproval(frame);
                    }
                }
                if (fetchedQuestions != null) {
                    for (int i = 0; i < fetchedQuestions.length(); i++) {
                        JSONObject frame = fetchedQuestions.optJSONObject(i);
                        if (frame == null || frame.optString("id").isEmpty()) continue;
                        PendingStore.get().questions().put(frame.optString("id"), frame);
                        if (chat != null) chat.addQuestion(frame);
                    }
                }
            });
        });
    }

    /** Nothing to render outside a chat, so at least say something is waiting. */
    private void toastPending(JSONObject frame) {
        String tool = frame.optString("toolName", "");
        String text = tool.isEmpty() ? "有新的待处理请求，打开会话查看" : "待审批：" + tool;
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onConnection(boolean connected) {
        if (chat != null) chat.onConnection(connected);
        else if (sessionsVisible()) sessions.onConnection(connected);
        if (connected) {
            syncPending();
        }
    }

    // ---------- ScreenHost ----------

    @Override public Activity activity() { return this; }
    @Override public ExecutorService io() { return io; }
    @Override public Handler main() { return main; }
    @Override public Prefs prefs() { return prefs; }
    @Override public Api api() { return api; }
    @Override public void setApi(Api api) { this.api = api; }
    @Override public LiveLink link() { return LiveLink.get(); }
    @Override public int dp(int value) { return UiKit.dp(this, value); }
    @Override public void toast(String message) { UiKit.toast(this, message); }
    @Override public String friendly(Exception error) { return UiKit.friendly(error); }

    @Override
    public void startFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK_FILE);
    }

    @Override
    public void scanPairingCode() {
        startActivityForResult(new Intent(this, ScanActivity.class), REQ_SCAN);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_SCAN) {
            if (resultCode == RESULT_OK && data != null) {
                acceptPairLink(data.getStringExtra(ScanActivity.EXTRA_RESULT));
            }
            return;
        }

        if (requestCode != REQ_PICK_FILE || resultCode != RESULT_OK || data == null) {
            return;
        }
        if (chat != null) {
            chat.stagePickedFiles(data);
        }
    }
}
