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
import java.util.stream.Collectors;

/** Local-only daily foreground-app summary. This never captures screen contents. */
public final class ScreenTimeSummary {
    private static final long MIN_APP_PERIOD_MILLIS = 5_000L;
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
        final ZoneId zone = ZoneId.systemDefault();
        final long now = System.currentTimeMillis();
        final LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        final long midnight = today.atStartOfDay(zone).toInstant().toEpochMilli();
        final String homePackage = defaultHomePackage(context);
        final InputMethodUsageFilter inputMethods = InputMethodUsageFilter.from(context);
        final Map<String, List<Period>> periods = readPeriods(context, midnight, now, homePackage, inputMethods);
        final Map<String, String> labels = visibleApplicationLabels(context.getPackageManager());
        final List<AppTimeline> apps = new ArrayList<>();
        long total = 0;
        for (Map.Entry<String, List<Period>> entry : periods.entrySet()) {
            final String packageName = entry.getKey();
            if (packageName.equals(homePackage)) continue;
            final boolean inputMethod = inputMethods.isInputMethod(packageName);
            // Isolated flashes are a weak signal of app usage. Keep confirmed input-method app
            // screens, since they already passed a more specific launcher/settings check.
            final List<Period> appPeriods = entry.getValue().stream()
                    .filter(period -> inputMethod || period.millis() >= MIN_APP_PERIOD_MILLIS)
                    .collect(Collectors.toList());
            if (appPeriods.isEmpty()) continue;
            final long duration = appPeriods.stream().mapToLong(Period::millis).sum();
            total += duration;
            apps.add(new AppTimeline(applicationLabel(context, packageName, labels),
                    duration, List.copyOf(appPeriods), inputMethod));
        }
        return new Timeline(total, List.copyOf(apps));
    }

    public static Result between(Context context, long start, long end) {
        final String homePackage = defaultHomePackage(context);
        final InputMethodUsageFilter inputMethods = InputMethodUsageFilter.from(context);
        final Map<String, List<Period>> periods = readPeriods(context, start, end, homePackage, inputMethods);
        long total = 0;
        long top = 0;
        String topPackage = "";
        final List<AppUsage> apps = new ArrayList<>();
        final Map<String, String> visibleLabels = visibleApplicationLabels(context.getPackageManager());
        for (Map.Entry<String, List<Period>> entry : periods.entrySet()) {
            final String packageName = entry.getKey();
            if (packageName.equals(homePackage)) continue;
            final boolean inputMethod = inputMethods.isInputMethod(packageName);
            final long value = entry.getValue().stream()
                    .filter(period -> inputMethod || period.millis() >= MIN_APP_PERIOD_MILLIS)
                    .mapToLong(Period::millis).sum();
            // Sub-minute entries round to "0 minutes" and add noise instead of insight.
            if (value < 60_000L) continue;
            total += value;
            apps.add(new AppUsage(packageName, applicationLabel(context, packageName, visibleLabels), value));
            if (value > top) {
                top = value;
                topPackage = packageName;
            }
        }
        apps.sort(Comparator.comparingLong(AppUsage::millis).reversed());
        return new Result(total, applicationLabel(context, topPackage, visibleLabels), top, List.copyOf(apps));
    }

    private static Map<String, List<Period>> readPeriods(Context context, long start, long end,
                                                        String homePackage, InputMethodUsageFilter inputMethods) {
        final UsageStatsManager manager = context.getSystemService(UsageStatsManager.class);
        if (manager == null || end <= start) return Map.of();
        // The preceding day supplies the start of sessions that were already active at midnight.
        final ZoneId zone = ZoneId.systemDefault();
        final long lookback = Instant.ofEpochMilli(start).atZone(zone).toLocalDate().minusDays(1)
                .atStartOfDay(zone).toInstant().toEpochMilli();
        final UsageEvents events = manager.queryEvents(lookback, end);
        if (events == null) return Map.of();
        final ScreenTimePeriods periods = new ScreenTimePeriods(start, homePackage);
        final UsageEvents.Event event = new UsageEvents.Event();
        while (events.getNextEvent(event)) {
            final int type = event.getEventType();
            final String packageName = event.getPackageName();
            final String className = event.getClassName();
            if (inputMethods.accepts(type, packageName, className)) {
                periods.accept(type, packageName, className, event.getTimeStamp());
            }
        }
        return periods.finish(end);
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
