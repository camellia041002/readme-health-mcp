package nodomain.freeyourgadget.gadgetbridge.util;

import static android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED;
import static android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED;
import static android.app.usage.UsageEvents.Event.ACTIVITY_STOPPED;
import static android.app.usage.UsageEvents.Event.DEVICE_STARTUP;
import static android.app.usage.UsageEvents.Event.FOREGROUND_SERVICE_START;
import static android.app.usage.UsageEvents.Event.KEYGUARD_HIDDEN;
import static android.app.usage.UsageEvents.Event.KEYGUARD_SHOWN;
import static android.app.usage.UsageEvents.Event.SCREEN_INTERACTIVE;
import static android.app.usage.UsageEvents.Event.SCREEN_NON_INTERACTIVE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

public class ScreenTimeSummaryTest {
    @Test
    public void countsInputMethodSettingsAndSubpagesButIgnoresTypingPopups() {
        final InputMethodUsageFilter filter = new InputMethodUsageFilter(Map.of(
                "example.keyboard", Set.of("Home", "Settings"),
                "example.systemKeyboard", Set.of("SystemSettings")));
        final ScreenTimePeriods periods = new ScreenTimePeriods(0, "home");

        assertTrue(filter.accepts(FOREGROUND_SERVICE_START, "example.keyboard", "InputService"));
        assertFalse(filter.accepts(ACTIVITY_RESUMED, "example.keyboard", "TypingPopup"));
        assertFalse(filter.accepts(ACTIVITY_PAUSED, "example.keyboard", "TypingPopup"));
        assertFalse(filter.accepts(ACTIVITY_RESUMED, "example.systemKeyboard", "TypingPopup"));

        assertTrue(filter.accepts(ACTIVITY_RESUMED, "example.keyboard", "Settings"));
        periods.accept(ACTIVITY_RESUMED, "example.keyboard", "Settings", 160);
        assertTrue(filter.accepts(ACTIVITY_PAUSED, "example.keyboard", "Settings"));
        periods.accept(ACTIVITY_PAUSED, "example.keyboard", "Settings", 180);
        assertTrue(filter.accepts(ACTIVITY_RESUMED, "example.keyboard", "Subpage"));
        periods.accept(ACTIVITY_RESUMED, "example.keyboard", "Subpage", 180);
        assertTrue(filter.accepts(ACTIVITY_PAUSED, "example.keyboard", "Subpage"));
        periods.accept(ACTIVITY_PAUSED, "example.keyboard", "Subpage", 210);
        assertTrue(filter.accepts(ACTIVITY_RESUMED, "example.chat", "Main"));
        assertFalse(filter.accepts(ACTIVITY_RESUMED, "example.keyboard", "TypingPopup"));
        assertTrue(filter.accepts(ACTIVITY_RESUMED, "example.systemKeyboard", "SystemSettings"));

        assertEquals(Map.of("example.keyboard", List.of(new ScreenTimeSummary.Period(160, 210))),
                periods.finish(240));
    }

    @Test
    public void showsIndividualForegroundPeriodsAndClipsCrossMidnightUsage() {
        final ScreenTimePeriods periods = new ScreenTimePeriods(100, "home");
        periods.accept(ACTIVITY_RESUMED, "app", "First", 20);
        periods.accept(ACTIVITY_PAUSED, "app", "First", 120);
        periods.accept(ACTIVITY_RESUMED, "app", "First", 10_140);
        periods.accept(ACTIVITY_RESUMED, "app", "Second", 10_150);
        periods.accept(ACTIVITY_PAUSED, "app", "First", 10_160);
        periods.accept(ACTIVITY_PAUSED, "app", "Second", 10_170);
        periods.accept(ACTIVITY_RESUMED, "app", "Second", 20_180);

        assertEquals(Map.of("app", List.of(
                new ScreenTimeSummary.Period(100, 120),
                new ScreenTimeSummary.Period(10_140, 10_170),
                new ScreenTimeSummary.Period(20_180, 20_200))), periods.finish(20_200));
    }

    @Test
    public void joinsReaderAndAdTransitionsButKeepsAnActualAppSwitchSeparate() {
        final ScreenTimePeriods periods = new ScreenTimePeriods(0, "home");
        periods.accept(ACTIVITY_RESUMED, "novel", "Reader", 26_100);
        periods.accept(ACTIVITY_PAUSED, "novel", "Reader", 27_100);
        periods.accept(ACTIVITY_RESUMED, "novel", "OpeningAd", 27_200);
        periods.accept(ACTIVITY_PAUSED, "novel", "OpeningAd", 27_400);
        periods.accept(ACTIVITY_RESUMED, "novel", "Reader", 27_500);
        periods.accept(ACTIVITY_RESUMED, "other", "Main", 84_000);
        periods.accept(ACTIVITY_PAUSED, "novel", "Reader", 84_100);
        periods.accept(ACTIVITY_PAUSED, "other", "Main", 84_500);
        periods.accept(ACTIVITY_RESUMED, "novel", "Reader", 84_600);
        periods.accept(ACTIVITY_PAUSED, "novel", "Reader", 90_000);

        assertEquals(List.of(new ScreenTimeSummary.Period(26_100, 84_000, 57_700),
                new ScreenTimeSummary.Period(84_600, 90_000)), periods.finish(92_000).get("novel"));
    }

    @Test
    public void aNewAppClosesThePreviousOneEvenWhenItsPauseIsLate() {
        final ScreenTimePeriods periods = new ScreenTimePeriods(0, "home");
        periods.accept(ACTIVITY_RESUMED, "first", "Main", 1_000);
        periods.accept(ACTIVITY_RESUMED, "second", "Main", 10_000);
        periods.accept(ACTIVITY_PAUSED, "first", "Main", 16_000);
        periods.accept(ACTIVITY_STOPPED, "second", "Main", 30_000);
        periods.accept(SCREEN_NON_INTERACTIVE, "android", null, 40_000);
        periods.accept(SCREEN_INTERACTIVE, "android", null, 46_000);

        assertEquals(Map.of(
                "first", List.of(new ScreenTimeSummary.Period(1_000, 10_000)),
                "second", List.of(new ScreenTimeSummary.Period(10_000, 30_000))), periods.finish(60_000));
    }

    @Test
    public void joinsAfterBriefHomeVisitWithoutCountingTheGap() {
        final ScreenTimePeriods periods = new ScreenTimePeriods(0, "home");
        periods.accept(ACTIVITY_RESUMED, "novel", "Reader", 20_000);
        periods.accept(ACTIVITY_RESUMED, "home", "Launcher", 80_000);
        periods.accept(ACTIVITY_PAUSED, "novel", "Reader", 80_000);
        periods.accept(ACTIVITY_PAUSED, "home", "Launcher", 83_000);
        periods.accept(ACTIVITY_RESUMED, "novel", "Reader", 83_000);
        periods.accept(ACTIVITY_PAUSED, "novel", "Reader", 150_000);

        assertEquals(List.of(new ScreenTimeSummary.Period(20_000, 150_000, 127_000)),
                periods.finish(151_000).get("novel"));
    }

    @Test
    public void excludesScreenOffAndLockScreenTime() {
        final ScreenTimePeriods periods = new ScreenTimePeriods(100, "home");
        periods.accept(ACTIVITY_RESUMED, "app", "Main", 120);
        periods.accept(SCREEN_NON_INTERACTIVE, null, null, 140);
        periods.accept(KEYGUARD_SHOWN, null, null, 150);
        periods.accept(SCREEN_INTERACTIVE, null, null, 180);
        periods.accept(KEYGUARD_HIDDEN, null, null, 200);
        periods.accept(ACTIVITY_PAUSED, "app", "Main", 230);

        assertEquals(Map.of("app", List.of(
                new ScreenTimeSummary.Period(120, 140),
                new ScreenTimeSummary.Period(200, 230))), periods.finish(250));
    }

    @Test
    public void doesNotInventEndTimeAfterRestart() {
        final ScreenTimePeriods periods = new ScreenTimePeriods(100, "home");
        periods.accept(ACTIVITY_RESUMED, "app", "Main", 120);
        periods.accept(DEVICE_STARTUP, null, null, 180);
        periods.accept(ACTIVITY_PAUSED, "app", "Main", 200);

        assertEquals(Map.of(), periods.finish(250));
    }

    @Test
    public void visibleApplicationLabelsUsesLauncherLabelWithoutBroadPackageAccess() {
        final PackageManager packageManager = mock(PackageManager.class);
        final ResolveInfo resolveInfo = mock(ResolveInfo.class);
        resolveInfo.activityInfo = new ActivityInfo();
        resolveInfo.activityInfo.packageName = "com.example.visible";
        when(resolveInfo.loadLabel(packageManager)).thenReturn("Visible app");
        final Map<String, String> labels = ScreenTimeSummary.visibleApplicationLabels(
                packageManager, List.of(resolveInfo));

        assertEquals("Visible app", labels.get("com.example.visible"));
    }
}
