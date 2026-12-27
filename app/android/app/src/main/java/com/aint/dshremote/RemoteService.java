package com.aint.dshremote;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Keeps the link alive while the app is in the background and surfaces alerts. */
public class RemoteService extends Service {

    public static final String CHANNEL_STATUS = "dsh_status";
    public static final String CHANNEL_ALERTS = "dsh_alerts";

    private static final int STATUS_ID = 1;
    private static final int APPROVAL_BASE_ID = 1000;
    private static final int QUESTION_BASE_ID = 2000;
    private static final int MESSAGE_ID = 3;
    /** How often the service tells the plugin the app is still linked (foreground or not). */
    private static final long HEARTBEAT_MS = 30_000;

    private final Handler heartbeat = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    /**
     * The plugin holds approvals/questions while the phone is linked and the takeover switch
     * is on. Backgrounding the app no longer cancels takeover: the service keeps reporting in
     * every 30 s, so the link only expires when the app is really gone.
     */
    private final Runnable beat = new Runnable() {
        @Override
        public void run() {
            heartbeat.postDelayed(this, HEARTBEAT_MS);
            io.execute(() -> {
                try {
                    Prefs prefs = new Prefs(getApplicationContext());
                    if (prefs.token().isEmpty() || prefs.server().isEmpty()) {
                        return;
                    }
                    new Api(prefs.server(), prefs.token()).presence(true);
                } catch (Exception ignored) {
                    // Next beat retries; the plugin's link window covers a missed one.
                }
            });
        }
    };

    private final LiveLink.Listener listener = new LiveLink.Listener() {
        @Override
        public void onFrame(JSONObject frame) {
            String kind = frame.optString("kind");
            String sessionId = frame.optString("sessionId", "");
            if ("approval".equals(kind)) {
                // One notification per request: a shared id let later approvals overwrite
                // earlier ones, which looked like approvals were being dropped.
                notifyAlert(approvalNotificationId(frame.optString("id", "")),
                        "待审批：" + frame.optString("toolName", "工具调用"),
                        frame.optString("reason", "点开处理"), sessionId);
            } else if ("approval-resolved".equals(kind)) {
                NotificationManager manager = getSystemService(NotificationManager.class);
                if (manager != null) {
                    manager.cancel(approvalNotificationId(frame.optString("id", "")));
                }
            } else if ("question".equals(kind)) {
                notifyAlert(questionNotificationId(frame.optString("id", "")),
                        "待回答问题", questionSummary(frame), sessionId);
            } else if ("question-resolved".equals(kind)) {
                NotificationManager manager = getSystemService(NotificationManager.class);
                if (manager != null) {
                    manager.cancel(questionNotificationId(frame.optString("id", "")));
                }
            } else if ("message".equals(kind)
                    && "assistant".equals(frame.optString("role"))
                    && !LiveLink.get().appVisible()) {
                String text = frame.optString("text", "");
                if (!text.isEmpty()) {
                    notifyAlert(MESSAGE_ID, "DSH 有新回复",
                            text.length() > 80 ? text.substring(0, 80) + "…" : text, sessionId);
                }
            }
        }

        @Override
        public void onConnection(boolean connected) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.notify(STATUS_ID, statusNotification(connected ? "已连接，正在接收消息" : "连接中断，正在重连"));
            }
            if (connected) {
                heartbeat.removeCallbacks(beat);
                heartbeat.post(beat);
            }
        }
    };

    private static int approvalNotificationId(String approvalId) {
        return APPROVAL_BASE_ID + Math.abs(approvalId.hashCode() % 1000);
    }

    private static int questionNotificationId(String questionId) {
        return QUESTION_BASE_ID + Math.abs(questionId.hashCode() % 1000);
    }

    private static String questionSummary(JSONObject frame) {
        JSONArray questions = frame.optJSONArray("questions");
        if (questions == null || questions.length() == 0) {
            return "有新的问题需要你回答，点开处理";
        }
        JSONObject first = questions.optJSONObject(0);
        String text = first == null ? "" : first.optString("question", "");
        if (text.isEmpty()) {
            text = "有新的问题需要你回答";
        }
        return text.length() > 80 ? text.substring(0, 80) + "…" : text;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
        LiveLink.get().addListener(listener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(STATUS_ID, statusNotification("正在连接…"));
        LiveLink.get().start(this);
        heartbeat.removeCallbacks(beat);
        heartbeat.post(beat);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        heartbeat.removeCallbacks(beat);
        io.shutdownNow();
        LiveLink.get().removeListener(listener);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannels() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }

        NotificationChannel status = new NotificationChannel(
                CHANNEL_STATUS, "后台连接", NotificationManager.IMPORTANCE_LOW);
        status.setDescription("保持与 DSH 插件的连接");
        manager.createNotificationChannel(status);

        NotificationChannel alerts = new NotificationChannel(
                CHANNEL_ALERTS, "审批与回复", NotificationManager.IMPORTANCE_HIGH);
        alerts.setDescription("待审批请求、待回答的问题与新的助手回复");
        alerts.enableVibration(true);
        manager.createNotificationChannel(alerts);
    }

    private Notification statusNotification(String text) {
        PendingIntent open = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_STATUS)
                .setContentTitle("DSH 远程")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    private void notifyAlert(int id, String title, String text, String sessionId) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (sessionId != null && !sessionId.isEmpty()) {
            open.putExtra(MainActivity.EXTRA_OPEN_SESSION, sessionId);
        }
        PendingIntent pendingOpen = PendingIntent.getActivity(
                this, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(this, CHANNEL_ALERTS)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentIntent(pendingOpen)
                .setAutoCancel(true)
                .build();
        manager.notify(id, notification);
    }
}
