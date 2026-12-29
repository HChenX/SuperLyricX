/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.hchen.superlyricx.utils;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import androidx.annotation.NonNull;

public final class LauncherIconController {
    private static final String TAG = "LauncherIconController";
    private static final String ALIAS_CLASS = "com.hchen.superlyricx.ui.LauncherAlias";

    private LauncherIconController() {
    }

    public static boolean isHidden(@NonNull Context context) {
        ComponentName alias = new ComponentName(context, ALIAS_CLASS);
        return context.getPackageManager().getComponentEnabledSetting(alias)
            == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
    }

    public static boolean setHidden(@NonNull Context context, boolean hidden) {
        ComponentName alias = new ComponentName(context, ALIAS_CLASS);
        int state = hidden
            ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            : PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        try {
            context.getPackageManager().setComponentEnabledSetting(
                alias,
                state,
                PackageManager.DONT_KILL_APP
            );
            return isHidden(context) == hidden;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to toggle launcher icon", t);
            return false;
        }
    }
}
