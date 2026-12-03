package nodomain.freeyourgadget.gadgetbridge.util;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Process;
import android.provider.Settings;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Local-only daily foreground-app summary. This never captures screen contents. */
public final class ScreenTimeSummary {
    public record AppUsage(String packageName, String label, long millis) { }
    public record Result(long totalMillis, String topAppLabel, long topAppMillis, List<AppUsage> apps) { }
    public record Period(long startMillis, long endMillis, long millis) {
        public Period(long startMillis, long endMillis) {
            this(startMillis, endMillis, endMillis - startMillis);
        }
    }
    public record AppTimeline(String label, long millis, List<Period> periods, boolean inputMethod) {
        public long lastUsedMillis() {
            return periods.get(periods.size() - 1).endMillis();
        }
    }
    public record Timeline(long totalMillis, List<AppTimeline> apps) { }

    private ScreenTimeSummary() { }

    public static boolean hasPermission(Context context) {
        final AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        return appOps != null && appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    /** Opens this app's usage-access detail page where supported, with an OEM-safe fallback. */
    public static void openUsageAccessSettings(Context context) {
        final Intent detail = new Intent(
                Settings.ACTION_USAGE_ACCESS_SETTINGS,
                Uri.parse("package:" + context.getPackageName()));
        detail.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(detail);
        } catch (RuntimeException ignored) {
            final Intent fallback = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(fallback);
        }
    }

    public static Result today(Context context) {
        final long now = System.currentTimeMillis();
        final Calendar startCalendar = Calendar.getInstance();
        startCalendar.set(Calendar.HOUR_OF_DAY, 0);
        startCalendar.set(Calendar.MINUTE, 0);
        startCalendar.set(Calendar.SECOND, 0);
        startCalendar.set(Calendar.MILLISECOND, 0);
        return between(context, startCalendar.getTimeInMillis(), now);
    }

    public static Timeline todayTimeline(Context context) {
        final UsageStatsManager manager = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
        if (manager == null) return new Timeline(0, List.of());

        final ZoneId zone = ZoneId.systemDefault();
        final long now = System.currentTimeMillis();
        final LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        final long midnight = today.atStartOfDay(zone).toInstant().toEpochMilli();
        // The preceding day supplies the start of sessions that were already active at midnight.
        final long lookback = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        final UsageEvents events = manager.queryEvents(lookback, now);
        if (events == null) return new Timeline(0, List.of());

        final String homePackage = defaultHomePackage(context);
        final ScreenTimePeriods periods = new ScreenTimePeriods(midnight, homePackage);
        final InputMethodUsageFilter inputMethods = InputMethodUsageFilter.from(context);
        final UsageEvents.Event event = new UsageEvents.Event();
        while (events.getNextEvent(event)) {
            final int type = event.getEventType();
            final String packageName = event.getPackageName();
            final String className = event.getClassName();
            if (inputMethods.accepts(type, packageName, className)) {
                periods.accept(type, packageName, className, event.getTimeStamp());
            }
        }

        final String ownPackage = context.getPackageName();
        final Map<String, String> labels = visibleApplicationLabels(context.getPackageManager());
        final List<AppTimeline> apps = new ArrayList<>();
        long total = 0;
        for (Map.Entry<String, List<Period>> entry : periods.finish(now).entrySet()) {
            final String packageName = entry.getKey();
            if (packageName.equals(ownPackage) || packageName.equals(homePackage)) continue;
            final long duration = entry.getValue().stream().mapToLong(Period::millis).sum();
            total += duration;
            apps.add(new AppTimeline(applicationLabel(context, packageName, labels),
                    duration, List.copyOf(entry.getValue()), inputMethods.isInputMethod(packageName)));
        }
        return new Timeline(total, List.copyOf(apps));
    }

    public static Result between(Context context, long start, long end) {
        final UsageStatsManager manager = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
        if (manager == null) return new Result(0, "", 0, List.of());

        final Map<String, Long> foregroundSince = new HashMap<>();
        final Map<String, Long> durations = new HashMap<>();
        final UsageEvents events = manager.queryEvents(start, end);
        if (events == null) return new Result(0, "", 0, List.of());
        final InputMethodUsageFilter inputMethods = InputMethodUsageFilter.from(context);
        final UsageEvents.Event event = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(event);
            final String packageName = event.getPackageName();
            final int type = event.getEventType();
            if (!inputMethods.accepts(type, packageName, event.getClassName())) continue;
            if (packageName == null) continue;
            if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                foregroundSince.put(packageName, event.getTimeStamp());
            } else if (type == UsageEvents.Event.ACTIVITY_PAUSED) {
                final Long started = foregroundSince.remove(packageName);
                if (started != null && event.getTimeStamp() >= started) {
                    durations.merge(packageName, event.getTimeStamp() - started, Long::sum);
                }
            }
        }
        for (Map.Entry<String, Long> active : foregroundSince.entrySet()) {
            durations.merge(active.getKey(), Math.max(0, end - active.getValue()), Long::sum);
        }

        long total = 0;
        long top = 0;
        String topPackage = "";
        final List<AppUsage> apps = new ArrayList<>();
        final String ownPackage = context.getPackageName();
        final String homePackage = defaultHomePackage(context);
        final Map<String, String> visibleLabels = visibleApplicationLabels(context.getPackageManager());
        for (Map.Entry<String, Long> duration : durations.entrySet()) {
            if (duration.getKey().equals(ownPackage) || duration.getKey().equals(homePackage)) continue;
            final long value = duration.getValue();
            // Sub-minute entries round to "0 minutes" and add noise instead of insight.
            if (value < 60_000L) continue;
            total += value;
            apps.add(new AppUsage(duration.getKey(), applicationLabel(context, duration.getKey(), visibleLabels), value));
            if (value > top) {
                top = value;
                topPackage = duration.getKey();
            }
        }
        apps.sort(Comparator.comparingLong(AppUsage::millis).reversed());
        return new Result(total, applicationLabel(context, topPackage, visibleLabels), top, List.copyOf(apps));
    }

    private static String defaultHomePackage(Context context) {
        final Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        final var resolved = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        return resolved == null || resolved.activityInfo == null ? "" : resolved.activityInfo.packageName;
    }

    private static String applicationLabel(Context context, String packageName,
                                           Map<String, String> visibleLabels) {
        if (packageName.isEmpty()) return "";
        final String visibleLabel = visibleLabels.get(packageName);
        if (visibleLabel != null && !visibleLabel.isBlank()) return visibleLabel;
        try {
            final PackageManager packageManager = context.getPackageManager();
            final ApplicationInfo info = packageManager.getApplicationInfo(packageName, 0);
            return packageManager.getApplicationLabel(info).toString();
        } catch (PackageManager.NameNotFoundException ignored) {
            return packageName;
        }
    }

    static Map<String, String> visibleApplicationLabels(PackageManager packageManager) {
        final Map<String, String> labels = new LinkedHashMap<>();
        collectVisibleLabels(packageManager,
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), labels);
        collectVisibleLabels(packageManager,
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), labels);
        return labels;
    }

    private static void collectVisibleLabels(PackageManager packageManager, Intent intent,
                                             Map<String, String> labels) {
        collectVisibleLabels(packageManager, packageManager.queryIntentActivities(
                intent, PackageManager.MATCH_DEFAULT_ONLY), labels);
    }

    static Map<String, String> visibleApplicationLabels(PackageManager packageManager,
                                                        List<ResolveInfo> resolvedApps) {
        final Map<String, String> labels = new LinkedHashMap<>();
        collectVisibleLabels(packageManager, resolvedApps, labels);
        return labels;
    }

    private static void collectVisibleLabels(PackageManager packageManager,
                                             List<ResolveInfo> resolvedApps,
                                             Map<String, String> labels) {
        for (ResolveInfo resolved : resolvedApps) {
            if (resolved.activityInfo == null || resolved.activityInfo.packageName == null) continue;
            final CharSequence label = resolved.loadLabel(packageManager);
            if (label != null && !label.toString().isBlank()) {
                labels.putIfAbsent(resolved.activityInfo.packageName, label.toString());
            }
        }
    }
}
