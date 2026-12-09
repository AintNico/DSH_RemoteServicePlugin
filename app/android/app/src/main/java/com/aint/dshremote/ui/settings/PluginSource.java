package com.aint.dshremote.ui.settings;

import com.aint.dshremote.Api;

/**
 * A setting that belongs to the plugin (the computer), not to this phone. The value is read
 * and written over the authenticated API, so both surfaces see the same state.
 */
public final class PluginSource implements SettingSource {

    /** DSH's own switch: while on, approvals and questions are offered to the phone first. */
    public static final String TAKEOVER = "approvalTakeover";

    private final Api api;
    private final String key;

    public PluginSource(Api api, String key) {
        this.api = api;
        this.key = key;
    }

    @Override
    public boolean load() throws Exception {
        return api.settings().optBoolean(key, true);
    }

    @Override
    public void save(boolean value) throws Exception {
        if (TAKEOVER.equals(key)) {
            api.setApprovalTakeover(value);
            return;
        }
        throw new IllegalArgumentException("unknown plugin setting: " + key);
    }
}
