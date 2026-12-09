package com.aint.dshremote.ui.settings;

/**
 * Where one setting lives. The panel calls these on a worker thread, so implementations may
 * do network I/O (the plugin settings do) without special casing.
 */
public interface SettingSource {

    boolean load() throws Exception;

    void save(boolean value) throws Exception;
}
