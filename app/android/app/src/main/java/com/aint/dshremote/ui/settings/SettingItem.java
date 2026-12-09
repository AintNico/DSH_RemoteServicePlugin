package com.aint.dshremote.ui.settings;

/** One switch in the settings drawer. */
public final class SettingItem {

    public final String id;
    public final String title;
    public final String description;
    public final SettingSource source;
    /** Optional follow-up on the UI thread after a successful save (e.g. reload a list). */
    public final Runnable onChanged;

    private SettingItem(String id, String title, String description, SettingSource source, Runnable onChanged) {
        this.id = id;
        this.title = title;
        this.description = description;
        this.source = source;
        this.onChanged = onChanged;
    }

    public static SettingItem toggle(String id, String title, String description,
                                     SettingSource source, Runnable onChanged) {
        return new SettingItem(id, title, description, source, onChanged);
    }
}
