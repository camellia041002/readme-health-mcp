package nodomain.freeyourgadget.gadgetbridge.util;

import static android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED;
import static android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED;
import static android.app.usage.UsageEvents.Event.DEVICE_SHUTDOWN;
import static android.app.usage.UsageEvents.Event.DEVICE_STARTUP;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Counts an input method only after a recognized app or settings screen takes the foreground. */
final class InputMethodUsageFilter {
    private final Map<String, Set<String>> entryPoints;
    private final Set<Component> resumed = new HashSet<>();
    private String foregroundKeyboard;

    private record Component(String packageName, String className) { }

    InputMethodUsageFilter(Map<String, Set<String>> entryPoints) {
        this.entryPoints = entryPoints;
    }

    static InputMethodUsageFilter from(Context context) {
        final Map<String, Set<String>> entries = new HashMap<>();
        final InputMethodManager manager = context.getSystemService(InputMethodManager.class);
        if (manager == null) return new InputMethodUsageFilter(entries);

        final PackageManager packages = context.getPackageManager();
        for (InputMethodInfo keyboard : manager.getInputMethodList()) {
            final String packageName = keyboard.getPackageName();
            final Set<String> activities = entries.computeIfAbsent(packageName, ignored -> new HashSet<>());
            final Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(packageName);
            for (ResolveInfo match : packages.queryIntentActivities(launcher, 0)) {
                addActivity(activities, match.activityInfo);
            }

            final String settings = keyboard.getSettingsActivity();
            if (settings == null || settings.isBlank()) continue;
            final ComponentName component = ComponentName.createRelative(packageName, settings);
            activities.add(component.getClassName());
            try {
                addActivity(activities, packages.getActivityInfo(component, 0));
            } catch (PackageManager.NameNotFoundException ignored) {
                // Keep the settings class declared by Android even when its alias cannot be resolved.
            }
        }
        return new InputMethodUsageFilter(entries);
    }

    private static void addActivity(Set<String> entries, ActivityInfo activity) {
        if (activity == null) return;
        entries.add(activity.name);
        if (activity.targetActivity != null) entries.add(activity.targetActivity);
    }

    boolean isInputMethod(String packageName) {
        return entryPoints.containsKey(packageName);
    }

    boolean accepts(int type, String packageName, String className) {
        if (type == DEVICE_SHUTDOWN || type == DEVICE_STARTUP) {
            foregroundKeyboard = null;
            resumed.clear();
        }
        if (type == ACTIVITY_RESUMED) {
            final Set<String> entries = entryPoints.get(packageName);
            if (entries == null) {
                foregroundKeyboard = null;
                return true;
            }
            if (className == null || (!packageName.equals(foregroundKeyboard) && !entries.contains(className))) {
                foregroundKeyboard = null;
                return false;
            }
            foregroundKeyboard = packageName;
            resumed.add(new Component(packageName, className));
        }
        if (type == ACTIVITY_PAUSED && isInputMethod(packageName)) {
            return resumed.remove(new Component(packageName, className));
        }
        return true;
    }
}
