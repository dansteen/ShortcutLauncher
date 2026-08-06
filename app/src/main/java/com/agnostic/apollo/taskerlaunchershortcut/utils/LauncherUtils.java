package com.agnostic.apollo.taskerlaunchershortcut.utils;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;

import com.agnostic.apollo.taskerlaunchershortcut.FakeLauncherHome;

import java.util.ArrayList;
import java.util.List;

import static android.content.Context.ROLE_SERVICE;

public class LauncherUtils {

    public static void changeDefaultLauncherInitiate(Activity context) {
        if (context == null)
            return;

        // The old fake-home trick (enable a second HOME activity so firing
        // the HOME intent forces a chooser) no longer works on modern
        // Android — the system just opens the current default launcher.
        // Ask for the HOME role instead; if we already hold it (or the
        // request can't be shown), open the default-home settings screen.
        RoleManager roleManager = (RoleManager) context.getSystemService(ROLE_SERVICE);
        if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)
                && !roleManager.isRoleHeld(RoleManager.ROLE_HOME)) {
            try {
                context.startActivityForResult(
                        roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME), 4001);
                return;
            } catch (Exception ignored) {
                // Fall through to the settings screen.
            }
        }
        try {
            context.startActivity(new Intent(android.provider.Settings.ACTION_HOME_SETTINGS));
        } catch (Exception e) {
            context.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        }
    }

    /**
     * Opens the richest wallpaper picker available: Samsung's "Wallpaper
     * and style" (which fronts its wallpaper services — video and dynamic
     * wallpapers) when present, else the standard chooser.
     */
    public static void openWallpaperPicker(Activity context) {
        if (context == null)
            return;
        try {
            Intent samsung = new Intent(Intent.ACTION_MAIN).setClassName(
                    "com.samsung.android.app.dressroom",
                    "com.samsung.android.app.dressroom.presentation.settings.WallpaperSettingActivity");
            context.startActivity(samsung);
            return;
        } catch (Exception ignored) {
            // Not a Samsung device (or the picker moved): fall through.
        }
        context.startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SET_WALLPAPER), "Set wallpaper"));
    }

    public static boolean isMyAppLauncherDefault(Context context) {

        if (context == null)
            return false;

        final Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        final ResolveInfo resolveInfo = context.getPackageManager().resolveActivity(intent, 0);
        if (resolveInfo!=null && resolveInfo.activityInfo != null && context.getPackageName()
                .equals(resolveInfo.activityInfo.packageName)) {
            return true;
        }
        return false;
    }

    public static void startLauncherHome(Activity context) {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK| Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS | Intent.FLAG_ACTIVITY_NO_HISTORY);
        context.startActivity(intent);
    }
}
