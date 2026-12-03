package nodomain.freeyourgadget.gadgetbridge.util;

import static android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED;
import static android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED;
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
    private final Map<String, Set<String>> resumedActivities = new HashMap<>();
    private final Map<String, OpenPeriod> openPeriods = new HashMap<>();
    private final Map<String, List<ScreenTimeSummary.Period>> periods = new HashMap<>();
    private boolean interactive = true;
    private boolean unlocked = true;
    private String lastForegroundPackage;

    ScreenTimePeriods(long startOfDay, String homePackage) {
        this.startOfDay = startOfDay;
        this.homePackage = homePackage;
    }

    void accept(int type, String packageName, String activity, long timestamp) {
        switch (type) {
            case ACTIVITY_RESUMED -> {
                if (packageName == null) return;
                resumedActivities.computeIfAbsent(packageName, ignored -> new HashSet<>()).add(activity);
                if (interactive && unlocked) {
                    final boolean followsSameApp = packageName.equals(lastForegroundPackage);
                    openPeriods.putIfAbsent(packageName, new OpenPeriod(timestamp, followsSameApp));
                    // Going briefly to the launcher can be a short interruption of the same visit.
                    if (!packageName.equals(homePackage)) lastForegroundPackage = packageName;
                }
            }
            case ACTIVITY_PAUSED -> {
                final Set<String> activities = resumedActivities.get(packageName);
                if (activities != null && activities.remove(activity) && activities.isEmpty()) {
                    resumedActivities.remove(packageName);
                    close(packageName, openPeriods.remove(packageName), timestamp);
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
                openPeriods.clear();
                resumedActivities.clear();
                lastForegroundPackage = null;
                interactive = true;
                unlocked = true;
            }
            default -> { }
        }
    }

    private void updateScreenState(long timestamp) {
        if (interactive && unlocked) {
            for (String packageName : resumedActivities.keySet()) {
                openPeriods.putIfAbsent(packageName, new OpenPeriod(timestamp, false));
            }
        } else {
            openPeriods.forEach((packageName, start) -> close(packageName, start, timestamp));
            openPeriods.clear();
            lastForegroundPackage = null;
        }
    }

    private void close(String packageName, OpenPeriod start, long end) {
        if (start == null) return;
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
        openPeriods.forEach((packageName, start) -> close(packageName, start, now));
        openPeriods.clear();
        return periods;
    }
}
