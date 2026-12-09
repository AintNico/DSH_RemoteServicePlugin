package com.aint.dshremote.ui.settings;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** A setting stored on this phone (SharedPreferences). */
public final class PrefsSource implements SettingSource {

    private final BooleanSupplier getter;
    private final Consumer<Boolean> setter;

    public PrefsSource(BooleanSupplier getter, Consumer<Boolean> setter) {
        this.getter = getter;
        this.setter = setter;
    }

    @Override
    public boolean load() {
        return getter.getAsBoolean();
    }

    @Override
    public void save(boolean value) {
        setter.accept(value);
    }
}
