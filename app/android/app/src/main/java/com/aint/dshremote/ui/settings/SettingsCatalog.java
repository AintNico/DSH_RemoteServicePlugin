package com.aint.dshremote.ui.settings;

import com.aint.dshremote.ui.ScreenHost;

import java.util.ArrayList;
import java.util.List;

/**
 * The single place where settings are declared. Adding a switch is one entry here — the XML
 * and the screen that hosts the drawer do not change.
 */
public final class SettingsCatalog {

    private SettingsCatalog() {
    }

    /**
     * @param onArchivedChanged run after the archive switch is saved, so the list can reload
     */
    public static List<SettingItem> forSessionList(ScreenHost host, Runnable onArchivedChanged) {
        List<SettingItem> items = new ArrayList<>();

        items.add(SettingItem.toggle(
                "archived",
                "显示已归档会话",
                "关闭时，在 DSH 里归档的会话不会出现在列表中。",
                new PrefsSource(host.prefs()::showArchived, host.prefs()::setShowArchived),
                onArchivedChanged));

        items.add(SettingItem.toggle(
                "takeover",
                "接管审批与提问",
                "开启且 App 在前台时，审批和问题先推给手机；关闭后它们只在电脑上出现。",
                new PluginSource(host.api(), PluginSource.TAKEOVER),
                null));

        items.add(SettingItem.toggle(
                "injected",
                "显示 DSH 自动上下文",
                "DSH 每轮自动注入的环境说明与时间戳。关闭时这些内容不显示在会话里。",
                new PrefsSource(host.prefs()::showInjected, host.prefs()::setShowInjected),
                null));

        return items;
    }
}
