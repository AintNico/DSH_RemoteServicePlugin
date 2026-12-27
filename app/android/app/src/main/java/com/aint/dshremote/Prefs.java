package com.aint.dshremote;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.UUID;

/** Small persistent store for the paired server and token. */
public final class Prefs {

    private final SharedPreferences prefs;

    public Prefs(Context context) {
        prefs = context.getSharedPreferences("dsh-remote", Context.MODE_PRIVATE);
    }

    public String server() {
        return prefs.getString("server", "");
    }

    public String token() {
        return prefs.getString("token", "");
    }

    /**
     * Stable identity for this install. The server refreshes one row for it instead of adding
     * another copy of the same phone to the device list on every pairing.
     */
    public String deviceId() {
        String id = prefs.getString("deviceId", "");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString("deviceId", id).apply();
        }
        return id;
    }

    /** Keeps the token; only the host moved (new DHCP lease, router restart). */
    public void setServer(String server) {
        prefs.edit().putString("server", server).apply();
    }

    /** Settings: whether the session list also shows sessions archived in DSH. */
    public boolean showArchived() {
        return prefs.getBoolean("showArchived", false);
    }

    public void setShowArchived(boolean show) {
        prefs.edit().putBoolean("showArchived", show).apply();
    }

    /** Settings: whether DSH's per-turn injected context is shown in the chat. */
    public boolean showInjected() {
        return prefs.getBoolean("showInjected", false);
    }

    public void setShowInjected(boolean show) {
        prefs.edit().putBoolean("showInjected", show).apply();
    }

    /** Unsent input per session, so leaving the chat does not throw the draft away. */
    public String draft(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) {
            return "";
        }
        return prefs.getString("draft:" + sessionId, "");
    }

    public void setDraft(String sessionId, String text) {
        if (sessionId == null || sessionId.isEmpty()) {
            return;
        }
        if (text == null || text.isEmpty()) {
            prefs.edit().remove("draft:" + sessionId).apply();
        } else {
            prefs.edit().putString("draft:" + sessionId, text).apply();
        }
    }

    /** Workspaces the user pinned on this phone, independent of the computer's own order. */
    public boolean isWorkspacePinned(String workspaceId) {
        return pinnedWorkspaces().contains(workspaceId);
    }

    public void setWorkspacePinned(String workspaceId, boolean pinned) {
        java.util.Set<String> current = pinnedWorkspaces();
        if (pinned) {
            current.add(workspaceId);
        } else {
            current.remove(workspaceId);
        }
        prefs.edit().putStringSet("pinnedWorkspaces", current).apply();
    }

    private java.util.Set<String> pinnedWorkspaces() {
        java.util.Set<String> stored = prefs.getStringSet("pinnedWorkspaces", null);
        // The returned set must not be mutated, so always hand out a copy.
        return stored == null ? new java.util.LinkedHashSet<>() : new java.util.LinkedHashSet<>(stored);
    }

    public void save(String server, String token) {
        prefs.edit().putString("server", server).putString("token", token).apply();
    }

    public void clear() {
        prefs.edit().remove("token").apply();
    }
}
