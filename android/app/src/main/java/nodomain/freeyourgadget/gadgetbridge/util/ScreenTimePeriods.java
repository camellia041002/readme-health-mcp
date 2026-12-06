package nodomain.freeyourgadget.gadgetbridge.util;

import static android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED;
import static android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED;
import static android.app.usage.UsageEvents.Event.ACTIVITY_STOPPED;
import static android.app.usage.UsageEvents.Event.DEVICE_SHUTDOWN;
import static android.app.usage.UsageEvents.Event.DEVICE_STARTUP;
import static android.app.usage.UsageEvents.Event.KEYGUARD_HIDDEN;
import static android.app.usage.UsageEvents.Event.KEYGUARD_SHOWN;
import static android.app.usage.UsageEvents.Event.SCREEN_INTERACTIVE;
import static android.app.usage.UsageEvents.Event.SCREEN_NON_INTERACTIVE;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ScreenTimePeriods {
    private static final long MAX_CONTINUATION_GAP_MILLIS = 10_000;

    private record OpenPeriod(long startMillis, boolean followsSameApp) { }

    private final long startOfDay;
    private final String homePackage;
    private final Set<String> foregroundActivities = new HashSet<>();
    private final Map<String, List<ScreenTimeSummary.Period>> periods = new HashMap<>();
    private boolean interactive = true;
    private boolean unlocked = true;
    private String lastForegroundPackage;
    private String foregroundPackage;
    private OpenPeriod openPeriod;

    ScreenTimePeriods(long startOfDay, String homePackage) {
        this.startOfDay = startOfDay;
        this.homePackage = homePackage;
    }

    void accept(int type, String packageName, String activity, long timestamp) {
        switch (type) {
            case ACTIVITY_RESUMED -> {
                if (packageName == null) return;
                if (!packageName.equals(foregroundPackage)) {
                    // A new foreground package ends the old one even if its pause arrives late.
                    closeForeground(timestamp);
                    foregroundActivities.clear();
                    foregroundPackage = packageName;
                }
                foregroundActivities.add(activity);
                if (interactive && unlocked) {
                    final boolean followsSameApp = packageName.equals(lastForegroundPackage);
                    if (openPeriod == null) openPeriod = new OpenPeriod(timestamp, followsSameApp);
                    // Going briefly to the launcher can be a short interruption of the same visit.
                    if (!packageName.equals(homePackage)) lastForegroundPackage = packageName;
                }
            }
            case ACTIVITY_PAUSED, ACTIVITY_STOPPED -> {
                if (packageName != null && packageName.equals(foregroundPackage)
                        && foregroundActivities.remove(activity) && foregroundActivities.isEmpty()) {
                    closeForeground(timestamp);
                    foregroundPackage = null;
                }
            }
            case SCREEN_INTERACTIVE, SCREEN_NON_INTERACTIVE -> {
                interactive = type == SCREEN_INTERACTIVE;
                updateScreenState(timestamp);
            }
            case KEYGUARD_HIDDEN, KEYGUARD_SHOWN -> {
                unlocked = type == KEYGUARD_HIDDEN;
                updateScreenState(timestamp);
            }
            case DEVICE_SHUTDOWN, DEVICE_STARTUP -> {
                // The end of a session interrupted by a restart is unknown.
                openPeriod = null;
                foregroundPackage = null;
                foregroundActivities.clear();
                lastForegroundPackage = null;
                interactive = true;
                unlocked = true;
            }
            default -> { }
        }
    }

    private void updateScreenState(long timestamp) {
        if (interactive && unlocked) {
            if (foregroundPackage != null && openPeriod == null) openPeriod = new OpenPeriod(timestamp, false);
        } else {
            closeForeground(timestamp);
            lastForegroundPackage = null;
        }
    }

    private void closeForeground(long timestamp) {
        if (openPeriod == null) return;
        close(foregroundPackage, openPeriod, timestamp);
        openPeriod = null;
    }

    private void close(String packageName, OpenPeriod start, long end) {
        final long clippedStart = Math.max(startOfDay, start.startMillis());
        if (clippedStart >= end) return;

        final List<ScreenTimeSummary.Period> appPeriods =
                periods.computeIfAbsent(packageName, ignored -> new ArrayList<>());
        final int lastIndex = appPeriods.size() - 1;
        if (start.followsSameApp() && lastIndex >= 0) {
            final ScreenTimeSummary.Period previous = appPeriods.get(lastIndex);
            final long gap = clippedStart - previous.endMillis();
            if (gap >= 0 && gap <= MAX_CONTINUATION_GAP_MILLIS) {
                final long activeMillis = previous.millis() + end - clippedStart;
                appPeriods.set(lastIndex, new ScreenTimeSummary.Period(previous.startMillis(), end, activeMillis));
                return;
            }
        }
        appPeriods.add(new ScreenTimeSummary.Period(clippedStart, end));
    }

    Map<String, List<ScreenTimeSummary.Period>> finish(long now) {
        closeForeground(now);
        return periods;
    }
}
