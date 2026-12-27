package com.aint.dshremote.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import com.aint.dshremote.Api;
import com.aint.dshremote.Discovery;
import com.aint.dshremote.R;
import com.aint.dshremote.RemoteService;
import com.aint.dshremote.ui.settings.SettingsCatalog;
import com.aint.dshremote.ui.settings.SettingsPanel;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 主页面：按工作区分组的会话列表。 */
public final class SessionsScreen {

    private static final int DOT_IDLE = 0xFFC4C8CE;

    private final ScreenHost host;

    private final List<ListRow> sessionRows = new ArrayList<>();
    private SessionAdapter sessionAdapter;
    private Button refreshButton;
    private TextView sessionStatus;
    private EdgeDrawer drawer;
    private View drawerPanel;
    private ListView sessionList;
    private static final int DRAWER_WIDTH_DP = 300;
    /** Last workspace payload, so pinning can re-sort without a network round trip. */
    private JSONObject lastPayload;
    private long lastSessionRefresh;
    private long refreshStartedAt;
    private int sessionCount;
    private boolean rediscovering;
    private boolean visible = true;

    public SessionsScreen(ScreenHost host) {
        this.host = host;
    }

    public void show() {
        visible = true;
        Activity activity = host.activity();
        // Edge drawer instead of a header button: pull right from the left edge to open.
        drawer = new EdgeDrawer(activity, host.dp(DRAWER_WIDTH_DP));
        drawer.setBackgroundColor(0xFFFFFFFF);
        View content = activity.getLayoutInflater().inflate(R.layout.activity_sessions, drawer, false);
        drawer.setContent(content);

        refreshButton = content.findViewById(R.id.sessions_refresh);
        sessionStatus = content.findViewById(R.id.sessions_status);
        ListView list = content.findViewById(R.id.sessions_list);
        sessionList = list;
        Button unpair = content.findViewById(R.id.sessions_unpair);

        sessionAdapter = new SessionAdapter();
        list.setAdapter(sessionAdapter);
        refreshButton.setOnClickListener(v -> loadSessions(true));
        unpair.setOnClickListener(v -> confirmUnpair());

        buildDrawer();

        host.showView(drawer);
        loadSessions();
    }

    // ---------- 设置抽屉 ----------

    private void buildDrawer() {
        Activity activity = host.activity();
        drawerPanel = activity.getLayoutInflater().inflate(R.layout.view_settings_panel, drawer, false);

        // The switches themselves live in the settings catalogue; this screen only supplies
        // the container and the one thing a change here may need (a list reload).
        SettingsPanel panel = new SettingsPanel(host, drawerPanel);
        panel.bind(SettingsCatalog.forSessionList(host, () -> loadSessions(true)));

        drawerPanel.findViewById(R.id.settings_close).setOnClickListener(v -> drawer.close());
        drawer.setPanel(drawerPanel);
    }

    /** Back button: the drawer swallows it while open, exactly like a real side sheet. */
    public boolean closeDrawerIfOpen() {
        if (drawer == null || !drawer.isOpen()) {
            return false;
        }
        drawer.close();
        return true;
    }

    /** The router is leaving this screen; late responses must not touch shared state anymore. */
    public void detach() {
        visible = false;
    }

    public boolean visible() {
        return visible;
    }

    /** Frame-driven refresh guard: a burst of messages must not reload the list every time. */
    public boolean shouldReloadOnActivity() {
        return System.currentTimeMillis() - lastSessionRefresh > 2000;
    }

    public void loadSessions() {
        loadSessions(false);
    }

    /**
     * Loads the workspace-grouped session list. The manual flag drives the refresh button so a
     * tap always has visible feedback, even when the payload is unchanged.
     */
    public void loadSessions(boolean manual) {
        if (host.api() == null) {
            return;
        }
        lastSessionRefresh = System.currentTimeMillis();
        if (manual) {
            startRefresh();
        }
        host.io().execute(() -> {
            try {
                JSONObject payload = host.api().workspaces(host.prefs().showArchived());
                // Kept so pinning a workspace can re-sort without another round trip.
                lastPayload = payload;
                List<ListRow> rows = buildSessionRows(payload);
                int sections = 0;
                for (ListRow row : rows) {
                    if (row.section) {
                        sections++;
                    }
                }
                int count = rows.size() - sections;
                final int groups = sections;
                host.main().post(() -> {
                    finishRefresh();
                    if (!visible) {
                        return;
                    }
                    sessionRows.clear();
                    sessionRows.addAll(rows);
                    sessionCount = count;
                    sessionAdapter.notifyDataSetChanged();
                    sessionStatus.setText(describeList(count, groups));
                });
            } catch (Exception exception) {
                host.main().post(() -> {
                    finishRefresh();
                    if (sessionStatus != null) {
                        sessionStatus.setText(host.friendly(exception));
                    }
                    // A moved host (new DHCP lease) is the common failure: look for it again
                    // instead of making the user retype an IP.
                    if (isNetworkFailure(exception)) {
                        maybeRediscover();
                    } else if (isUnauthorized(exception)) {
                        // The token expired (24h of inactivity) or was revoked on the desktop.
                        host.prefs().clear();
                        host.link().stop();
                        Toast.makeText(host.activity(), "授权已过期，请重新配对", Toast.LENGTH_LONG).show();
                        host.showPairing();
                    }
                });
            }
        });
    }

    /** Unpairing drops the token, so it asks first instead of taking one stray tap. */
    /**
     * Long-press menu in the style of a native context menu: rounded card, one icon + label
     * row per action. Pinning is per-phone state, so it never touches the computer's order.
     */
    private void showPinMenu(View anchor, String workspaceId, String title, boolean pinned) {
        View content = host.activity().getLayoutInflater()
                .inflate(R.layout.view_context_menu, null, false);
        LinearLayout items = content.findViewById(R.id.menu_items);

        PopupWindow popup = new PopupWindow(content,
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        // A real background (not null) lets the elevation shadow follow the menu's outline.
        popup.setBackgroundDrawable(host.activity().getDrawable(R.drawable.bg_menu));
        popup.setOutsideTouchable(true);
        popup.setElevation(host.dp(10));

        addMenuRow(items, R.drawable.ic_pin, pinned ? "取消置顶" : "置顶此工作区", popup, () -> {
            host.prefs().setWorkspacePinned(workspaceId, !pinned);
            rebuildRows();
        });
        addMenuRow(items, R.drawable.ic_add, "新建会话", popup, () -> createSessionIn(workspaceId));

        // Anchor just below the touched row so the menu never covers the title it acts on.
        popup.showAsDropDown(anchor, host.dp(8), 0);
    }

    /** Creates one session inside this workspace (DSH's own session.create) and opens it. */
    private void createSessionIn(String workspaceId) {
        if (host.api() == null) {
            return;
        }
        host.io().execute(() -> {
            try {
                String created = host.api().createSession(workspaceId);
                if (created == null || created.isEmpty()) {
                    throw new Exception("没有拿到新会话 id");
                }
                host.main().post(() -> host.showChat(created, "新会话"));
            } catch (Exception exception) {
                host.main().post(() -> Toast.makeText(host.activity(),
                        "新建会话失败：" + host.friendly(exception), Toast.LENGTH_LONG).show());
            }
        });
    }

    /** Long-press on a session: archive it (or bring it back out of the archive). */
    private void showSessionMenu(View anchor, JSONObject session) {
        final String id = session.optString("id");
        if (id.isEmpty()) {
            return;
        }
        boolean archived = session.optBoolean("archived");

        View content = host.activity().getLayoutInflater()
                .inflate(R.layout.view_context_menu, null, false);
        LinearLayout items = content.findViewById(R.id.menu_items);
        PopupWindow popup = new PopupWindow(content,
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        // A real background (not null) lets the elevation shadow follow the menu's outline.
        popup.setBackgroundDrawable(host.activity().getDrawable(R.drawable.bg_menu));
        popup.setOutsideTouchable(true);
        popup.setElevation(host.dp(10));

        addMenuRow(items, archived ? R.drawable.ic_unarchive : R.drawable.ic_archive,
                archived ? "取消归档" : "归档会话", popup, () -> setArchived(session, !archived, false));
        popup.showAsDropDown(anchor, host.dp(8), 0);
    }

    /** Calls the DSH archive API; a running session asks for confirmation before stopping it. */
    private void setArchived(JSONObject session, boolean archived, boolean stopActivity) {
        if (host.api() == null) {
            return;
        }
        final String id = session.optString("id");
        host.io().execute(() -> {
            try {
                host.api().setArchived(id, archived, stopActivity);
                host.main().post(() -> {
                    Toast.makeText(host.activity(), archived ? "已归档" : "已取消归档",
                            Toast.LENGTH_SHORT).show();
                    loadSessions(true);
                });
            } catch (Exception exception) {
                String code = exception instanceof Api.ApiException
                        ? ((Api.ApiException) exception).code() : "";
                if ("session-active".equals(code) && archived && !stopActivity) {
                    host.main().post(() -> confirmArchiveRunning(session));
                } else {
                    host.main().post(() -> Toast.makeText(host.activity(),
                            "归档失败：" + host.friendly(exception), Toast.LENGTH_LONG).show());
                }
            }
        });
    }

    private void confirmArchiveRunning(JSONObject session) {
        new AlertDialog.Builder(host.activity())
                .setTitle("会话正在运行")
                .setMessage("归档会先停止当前的工作，是否继续？")
                .setPositiveButton("归档并停止", (dialog, which) -> setArchived(session, true, true))
                .setNegativeButton("取消", null)
                .show();
    }

    private void addMenuRow(LinearLayout container, int iconRes, String label,
                            PopupWindow popup, Runnable action) {
        View row = host.activity().getLayoutInflater()
                .inflate(R.layout.item_menu_row, container, false);
        ((android.widget.ImageView) row.findViewById(R.id.menu_icon)).setImageResource(iconRes);
        ((TextView) row.findViewById(R.id.menu_label)).setText(label);
        row.setOnClickListener(v -> {
            popup.dismiss();
            action.run();
        });
        container.addView(row);
    }

    /** Re-sorts the cached payload; no network call, so the pin takes effect immediately. */
    private void rebuildRows() {
        if (lastPayload == null) {
            loadSessions(true);
            return;
        }
        List<ListRow> rows = buildSessionRows(lastPayload);
        int sections = 0;
        for (ListRow row : rows) {
            if (row.section) {
                sections++;
            }
        }
        int count = rows.size() - sections;
        sessionRows.clear();
        sessionRows.addAll(rows);
        sessionCount = count;
        if (sessionAdapter != null) {
            sessionAdapter.notifyDataSetChanged();
        }
        sessionStatus.setText(describeList(count, sections));
        // The pinned group moved to the top; scroll there so the change is visible instead
        // of the list silently reshuffling under the user's finger.
        if (sessionList != null) {
            sessionList.smoothScrollToPosition(0);
        }
    }

    private void confirmUnpair() {        Activity activity = host.activity();
        new AlertDialog.Builder(activity)
                .setTitle("解除配对？")
                .setMessage("解除后这台手机会删除本地令牌，必须重新输入配对码才能连回来。\n\n"
                        + "只是想切换电脑的话，可以先用「自动发现电脑」。")
                .setPositiveButton("解除配对", (dialog, which) -> {
                    host.prefs().clear();
                    host.link().stop();
                    activity.stopService(new Intent(activity, RemoteService.class));
                    host.setApi(null);
                    sessionRows.clear();
                    if (sessionAdapter != null) {
                        sessionAdapter.notifyDataSetChanged();
                    }
                    host.showPairing();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static boolean isNetworkFailure(Throwable error) {
        Throwable cause = error;
        while (cause != null) {
            if (cause instanceof java.io.IOException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static boolean isUnauthorized(Throwable error) {
        return error instanceof Api.ApiException
                && ((Api.ApiException) error).code().equals("unauthorized");
    }

    /**
     * The saved host stopped answering, usually because the router handed the PC a new
     * address. The device token outlives the address, so finding the new host is enough.
     */
    private void maybeRediscover() {
        if (rediscovering || host.prefs().token().isEmpty()) {
            return;
        }
        rediscovering = true;
        final String previous = host.prefs().server();
        if (sessionStatus != null) {
            sessionStatus.setText("连接不上，正在同一网络里搜索电脑…");
        }
        host.io().execute(() -> {
            List<String> found = Discovery.scan(7317, 3);
            host.main().post(() -> {
                rediscovering = false;
                if (found.isEmpty()) {
                    if (sessionStatus != null) {
                        sessionStatus.setText("没找到运行插件的电脑：确认手机和电脑连的是同一个 Wi-Fi");
                    }
                    return;
                }
                String best = found.get(0);
                if (best.equals(previous)) {
                    if (sessionStatus != null) {
                        sessionStatus.setText("找到了 " + best + "，但仍然连不上");
                    }
                    return;
                }
                host.prefs().setServer(best);
                host.setApi(new Api(best, host.prefs().token()));
                host.link().restart(host.activity());
                if (sessionStatus != null) {
                    sessionStatus.setText("已自动切换到 " + best);
                }
                loadSessions();
            });
        });
    }

    private String describeList(int count, int groups) {
        if (count == 0 && groups == 0) {
            return "还没有会话";
        }
        return groups + " 个工作区 · " + count + " 个会话";
    }

    private void startRefresh() {
        if (refreshButton == null) {
            return;
        }
        refreshStartedAt = System.currentTimeMillis();
        refreshButton.setEnabled(false);
        refreshButton.setAlpha(0.5f);
        refreshButton.setText("刷新中");
        if (sessionStatus != null) {
            sessionStatus.setText("正在刷新…");
        }
    }

    private void finishRefresh() {
        if (refreshButton == null) {
            return;
        }
        // A local request can finish in tens of milliseconds; keep the state visible briefly so
        // the tap always looks acknowledged.
        long elapsed = System.currentTimeMillis() - refreshStartedAt;
        long remaining = Math.max(0, 450 - elapsed);
        host.main().postDelayed(() -> {
            if (refreshButton == null) {
                return;
            }
            refreshButton.setEnabled(true);
            refreshButton.setAlpha(1f);
            refreshButton.setText("刷新");
        }, remaining);
    }

    /**
     * Builds the grouped list with running work first: a workspace that currently has a
     * running session floats above the idle ones, and the rest keep their original order.
     */
    private List<ListRow> buildSessionRows(JSONObject payload) {
        List<ListRow> rows = new ArrayList<>();

        // Collect groups first so they can be ordered: pinned, then active, then empty.
        List<Group> ordered = new ArrayList<>();
        JSONArray groups = payload.optJSONArray("workspaces");
        int groupCount = groups == null ? 0 : groups.length();
        for (int i = 0; i < groupCount; i++) {
            JSONObject group = groups.optJSONObject(i);
            if (group == null) {
                continue;
            }
            JSONArray items = group.optJSONArray("sessions");
            Group entry = new Group();
            entry.id = group.optString("id", "");
            entry.title = group.optString("title", "工作区");
            entry.detail = (items == null ? 0 : items.length()) + " 个会话 · "
                    + UiKit.shortenPath(group.optString("path", ""));
            for (int j = 0; j < (items == null ? 0 : items.length()); j++) {
                JSONObject session = items.optJSONObject(j);
                if (session != null) {
                    entry.sessions.add(session);
                    if (session.optBoolean("running")) {
                        entry.running = true;
                    }
                }
            }
            ordered.add(entry);
        }

        JSONArray ungrouped = payload.optJSONArray("ungrouped");
        if (ungrouped != null && ungrouped.length() > 0) {
            Group loose = new Group();
            loose.id = UNGROUPED_ID;
            loose.title = "未分组";
            loose.detail = ungrouped.length() + " 个会话";
            for (int j = 0; j < ungrouped.length(); j++) {
                JSONObject session = ungrouped.optJSONObject(j);
                if (session != null) {
                    loose.sessions.add(session);
                    if (session.optBoolean("running")) {
                        loose.running = true;
                    }
                }
            }
            ordered.add(loose);
        }

        // Bucket 0 = pinned, 1 = active, 2 = idle, 3 = empty. The sort is stable, so groups
        // keep their registry order inside each bucket.
        List<Group> sorted = new ArrayList<>(ordered);
        sorted.sort((a, b) -> Integer.compare(bucketOf(a), bucketOf(b)));

        for (Group entry : sorted) {
            boolean pinned = !entry.id.isEmpty() && host.prefs().isWorkspacePinned(entry.id);
            rows.add(ListRow.section(entry.id, entry.title, entry.detail,
                    pinned, entry.running, entry.sessions.isEmpty()));
            for (JSONObject session : entry.sessions) {
                rows.add(ListRow.session(session));
            }
        }
        return rows;
    }

    private static final String UNGROUPED_ID = "__ungrouped__";

    private int bucketOf(Group group) {
        if (!group.id.isEmpty() && host.prefs().isWorkspacePinned(group.id)) {
            return 0;
        }
        if (group.sessions.isEmpty()) {
            return 3;
        }
        return group.running ? 1 : 2;
    }

    /** Short label for a session id, using the cached workspace listing. */
    public String titleForSession(String id) {
        for (ListRow row : sessionRows) {
            if (!row.section && row.session != null && id.equals(row.session.optString("id"))) {
                return UiKit.titleOf(row.session);
            }
        }
        return null;
    }

    public void onConnection(boolean connected) {
        if (sessionStatus == null) {
            return;
        }
        sessionStatus.setText(connected ? (sessionCount == 0 ? "还没有会话" : sessionCount + " 个会话")
                : "连接中断，正在重连…");
        if (connected) {
            loadSessions();
        }
    }

    /** One workspace (or the ungrouped bucket) while the list is being assembled. */
    private static final class Group {
        String id;
        String title;
        String detail;
        boolean running;
        final List<JSONObject> sessions = new ArrayList<>();
    }

    /** One entry in the session list: either a workspace header or a session. */
    private static final class ListRow {
        final boolean section;
        final String workspaceId;
        final String title;
        final String subtitle;
        final boolean pinned;
        final boolean running;
        final boolean empty;
        final JSONObject session;

        private ListRow(boolean section, String workspaceId, String title, String subtitle,
                        boolean pinned, boolean running, boolean empty, JSONObject session) {
            this.section = section;
            this.workspaceId = workspaceId;
            this.title = title;
            this.subtitle = subtitle;
            this.pinned = pinned;
            this.running = running;
            this.empty = empty;
            this.session = session;
        }

        static ListRow section(String workspaceId, String title, String subtitle,
                               boolean pinned, boolean running, boolean empty) {
            return new ListRow(true, workspaceId, title, subtitle, pinned, running, empty, null);
        }

        static ListRow session(JSONObject session) {
            return new ListRow(false, null, null, null, false, false, false, session);
        }
    }

    private final class SessionAdapter extends BaseAdapter {
        private static final int TYPE_SECTION = 0;
        private static final int TYPE_SESSION = 1;

        @Override
        public int getCount() {
            return sessionRows.size();
        }

        @Override
        public Object getItem(int position) {
            return sessionRows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return sessionRows.get(position).section ? TYPE_SECTION : TYPE_SESSION;
        }

        @Override
        public boolean isEnabled(int position) {
            // Section rows stay enabled so they can receive a long press (pin/unpin).
            return true;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ListRow item = sessionRows.get(position);
            if (item.section) {
                return sectionView(item, convertView, parent);
            }
            return sessionView(item.session, convertView, parent);
        }

        private View sectionView(ListRow item, View convertView, ViewGroup parent) {
            View view = convertView != null
                    ? convertView
                    : host.activity().getLayoutInflater().inflate(R.layout.item_session_section, parent, false);
            View block = view.findViewById(R.id.section_row);
            TextView title = view.findViewById(R.id.session_section_title);
            TextView detail = view.findViewById(R.id.session_section_detail);
            TextView pinTag = view.findViewById(R.id.session_section_pin);
            View dot = view.findViewById(R.id.session_section_dot);

            title.setText(item.title);
            detail.setText(item.subtitle);
            pinTag.setVisibility(item.pinned ? View.VISIBLE : View.GONE);

            GradientDrawable dotShape = new GradientDrawable();
            dotShape.setShape(GradientDrawable.OVAL);
            dotShape.setColor(item.pinned
                    ? UiKit.color(host.activity(), R.color.accent)
                    : item.running ? UiKit.GREEN : DOT_IDLE);
            dot.setBackground(dotShape);

            // Same note-card press effect as a session row. Empty workspaces keep a shaded
            // card so "no sessions" still reads at a glance.
            block.setBackgroundResource(item.empty
                    ? R.drawable.bg_section_band
                    : R.drawable.bg_section_ripple);

            // Empty workspaces stay visible but recede: they are parked at the bottom.
            view.setAlpha(item.empty && !item.pinned ? 0.55f : 1f);
            title.setTextColor(item.pinned
                    ? UiKit.color(host.activity(), R.color.accent)
                    : UiKit.color(host.activity(), R.color.text));

            // A tap does nothing here, so it must not light up; only the long press acts.
            block.setOnClickListener(null);
            block.setOnLongClickListener(v -> {
                if (item.workspaceId != null) {
                    showPinMenu(block, item.workspaceId, item.title, item.pinned);
                }
                return true;
            });
            return view;
        }

        private View sessionView(JSONObject session, View convertView, ViewGroup parent) {
            View view = convertView != null
                    ? convertView
                    : host.activity().getLayoutInflater().inflate(R.layout.item_session, parent, false);

            TextView title = view.findViewById(R.id.session_title);
            TextView subtitle = view.findViewById(R.id.session_subtitle);
            View dot = view.findViewById(R.id.session_dot);
            View row = view.findViewById(R.id.session_row);

            boolean running = session.optBoolean("running");
            boolean archived = session.optBoolean("archived");
            title.setText(UiKit.titleOf(session));
            // Only shown when the 显示已归档会话 switch is on, so the two kinds stay apart.
            String state = running ? "运行中" : "空闲";
            subtitle.setText((archived ? state + " · 已归档" : state) + " · " + session.optString("cwd", ""));

            // Archived sessions are shown only when the switch is on; keep them visibly greyed.
            title.setTextColor(UiKit.color(host.activity(), archived ? R.color.muted : R.color.text));
            view.setAlpha(archived ? 0.55f : 1f);

            GradientDrawable dotShape = new GradientDrawable();
            dotShape.setShape(GradientDrawable.OVAL);
            dotShape.setColor(archived ? DOT_IDLE : running ? UiKit.GREEN : DOT_IDLE);
            dot.setBackground(dotShape);

            final String id = session.optString("id");
            final String titleText = UiKit.titleOf(session);
            row.setOnClickListener(v -> host.showChat(id, titleText));
            row.setOnLongClickListener(v -> {
                showSessionMenu(row, session);
                return true;
            });
            return view;
        }
    }
}
