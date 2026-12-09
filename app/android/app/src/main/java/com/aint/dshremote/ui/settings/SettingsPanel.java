package com.aint.dshremote.ui.settings;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.aint.dshremote.R;
import com.aint.dshremote.ui.ScreenHost;

import java.util.List;

/**
 * Renders a list of {@link SettingItem} into a container.
 *
 * Every switch is loaded and saved on the worker thread, and each row ignores its own change
 * callback while it is being set programmatically — that re-entrancy guard used to be
 * duplicated in the hosting screen for every toggle.
 */
public final class SettingsPanel {

    private final ScreenHost host;
    private final LinearLayout container;

    public SettingsPanel(ScreenHost host, View panelRoot) {
        this.host = host;
        this.container = panelRoot.findViewById(R.id.settings_items);
    }

    public void bind(List<SettingItem> items) {
        if (container == null) {
            return;
        }
        LayoutInflater inflater = host.activity().getLayoutInflater();
        container.removeAllViews();

        for (SettingItem item : items) {
            View row = inflater.inflate(R.layout.item_setting_switch, container, false);
            TextView title = row.findViewById(R.id.setting_title);
            TextView description = row.findViewById(R.id.setting_description);
            Switch toggle = row.findViewById(R.id.setting_switch);

            title.setText(item.title);
            description.setText(item.description);
            toggle.setEnabled(false);
            container.addView(row);

            load(item, toggle);
            toggle.setOnCheckedChangeListener((button, checked) -> {
                if (!button.isEnabled() || button.getTag() != null) {
                    return;
                }
                save(item, toggle, checked);
            });
        }
    }

    private void load(SettingItem item, Switch toggle) {
        host.io().execute(() -> {
            boolean value;
            try {
                value = item.source.load();
            } catch (Exception error) {
                host.main().post(() -> host.toast("读取设置失败：" + host.friendly(error)));
                return;
            }
            host.main().post(() -> {
                toggle.setTag("binding");
                toggle.setChecked(value);
                toggle.setTag(null);
                toggle.setEnabled(true);
            });
        });
    }

    private void save(SettingItem item, Switch toggle, boolean value) {
        toggle.setEnabled(false);
        host.io().execute(() -> {
            Exception failure = null;
            try {
                item.source.save(value);
            } catch (Exception error) {
                failure = error;
            }
            final Exception problem = failure;
            host.main().post(() -> {
                if (problem != null) {
                    host.toast("保存失败：" + host.friendly(problem));
                    // Put the switch back where the stored value actually is.
                    load(item, toggle);
                    return;
                }
                toggle.setEnabled(true);
                if (item.onChanged != null) {
                    item.onChanged.run();
                }
            });
        });
    }
}
