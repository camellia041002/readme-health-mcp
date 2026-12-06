package nodomain.freeyourgadget.gadgetbridge.activities;

import static android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED;
import static android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AppOpsManager;
import android.app.Application;
import android.app.usage.UsageStatsManager;
import android.graphics.Rect;
import android.os.Process;
import android.view.View;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowUsageStatsManager;
import org.robolectric.shadows.ShadowListPopupWindow;
import org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.util.ScreenTimeSummary;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class, qualifiers = "zh-rCN-w320dp-h640dp")
public class ScreenTimeFragmentTest {
    @Test
    public void countsReadMeAndHidesBreaksInsideTheSameDisplayedMinute() {
        final long now = Instant.now().toEpochMilli();
        final long start = now / 60_000L * 60_000L - 180_000L;
        assumeTrue(start >= Instant.now().atZone(ZoneId.systemDefault()).toLocalDate()
                .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
        try (var controller = Robolectric.buildActivity(FragmentActivity.class).setup()) {
            final FragmentActivity activity = controller.get();
            shadowOf(activity.getSystemService(AppOpsManager.class)).setMode(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), activity.getPackageName(),
                    AppOpsManager.MODE_ALLOWED);
            final ShadowUsageStatsManager usage = shadowOf(activity.getSystemService(UsageStatsManager.class));
            addPeriod(usage, activity.getPackageName(), start, 80_000L);
            addPeriod(usage, "example.quick_switch", start + 80_000L, 2_000L);
            addPeriod(usage, activity.getPackageName(), start + 82_000L, 20_000L);

            final ScreenTimeFragment fragment = new ScreenTimeFragment();
            activity.getSupportFragmentManager().beginTransaction()
                    .add(android.R.id.content, fragment).commitNow();
            final LinearLayout apps = fragment.requireView().findViewById(R.id.screen_time_app_list);
            assertEquals(1, apps.getChildCount());
            final LinearLayout app = (LinearLayout) apps.getChildAt(0);
            app.getChildAt(0).performClick();
            final LinearLayout details = (LinearLayout) app.getChildAt(1);
            assertEquals(1, details.getChildCount());
            assertEquals(false, details.getChildAt(0).isClickable());
            assertEquals(100_000L, ScreenTimeSummary.todayTimeline(activity).totalMillis());
            final var uploaded = ScreenTimeSummary.between(activity, start, start + 120_000L);
            assertEquals(activity.getPackageName(), uploaded.apps().get(0).packageName());
            assertEquals(100_000L, uploaded.totalMillis());
        }
    }

    @Test
    public void showsThreeRecentPeriodsUntilExpandedAndClosesPreviousApp() {
        final ZoneId zone = ZoneId.systemDefault();
        final Instant now = Instant.now();
        final var date = now.atZone(zone).toLocalDate();
        final long today = date.atStartOfDay(zone).toInstant().toEpochMilli();
        final long tomorrow = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        // Keep all five samples inside the current day, even in a run just after midnight.
        assumeTrue(now.toEpochMilli() - today >= 40 * 60_000L && tomorrow - now.toEpochMilli() > 10_000);
        final long spacing = Math.min(3_600_000L, (now.toEpochMilli() - today) / 6);
        final long duration = Math.min(300_000L, spacing / 2);
        try (var controller = Robolectric.buildActivity(FragmentActivity.class).setup()) {
            final FragmentActivity activity = controller.get();
            final ScreenTimeFragment fragment = new ScreenTimeFragment();
            shadowOf(activity.getSystemService(AppOpsManager.class)).setMode(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), activity.getPackageName(),
                    AppOpsManager.MODE_ALLOWED);
            final ShadowUsageStatsManager usage = shadowOf(activity.getSystemService(UsageStatsManager.class));
            shadowOf(activity.getSystemService(InputMethodManager.class)).setInputMethodInfoList(List.of(
                    new InputMethodInfo("example.keyboard", "example.keyboard.Service", "Test keyboard",
                            "example.keyboard.Settings")));
            for (int index = 1; index <= 3; index++) {
                addPeriod(usage, "example.video", today + index * spacing, duration);
            }
            final long latestStart = today + 4 * spacing;
            final long firstPart = duration / 2;
            final long gap = 120_000L;
            addPeriod(usage, "example.video", latestStart, firstPart);
            addPeriod(usage, "example.video", latestStart + firstPart + gap, duration - firstPart);
            addPeriod(usage, "example.preview", today + spacing / 8, 1_500);
            addPeriod(usage, "example.video", today + spacing / 4, 1_500);
            addPeriod(usage, "example.video", today + spacing / 3, 10_000);
            addPeriod(usage, "example.keyboard", "example.keyboard.TypingPopup", today + spacing / 2, duration);
            addPeriod(usage, "example.keyboard", "example.keyboard.Settings", today + 5 * spacing, 1_500);
            addPeriod(usage, "example.yesterday", today - 3_600_000L, 600_000L);
            activity.getSupportFragmentManager().beginTransaction()
                    .add(android.R.id.content, fragment).commitNow();

            final LinearLayout apps = fragment.requireView().findViewById(R.id.screen_time_app_list);
            assertEquals(2, apps.getChildCount());
            final LinearLayout first = (LinearLayout) apps.getChildAt(0);
            final LinearLayout second = (LinearLayout) apps.getChildAt(1);
            final LinearLayout firstRow = (LinearLayout) first.getChildAt(0);
            final LinearLayout firstDetails = (LinearLayout) first.getChildAt(1);
            final LinearLayout secondDetails = (LinearLayout) second.getChildAt(1);
            assertEquals(View.GONE, firstDetails.getVisibility());
            assertEquals(View.GONE, secondDetails.getVisibility());

            firstRow.performClick();
            assertEquals(View.VISIBLE, firstDetails.getVisibility());
            assertEquals(6, firstDetails.getChildCount());
            final DateTimeFormatter time = DateTimeFormatter.ofPattern("HH:mm").withZone(zone);
            final TextView grouped = (TextView) firstDetails.getChildAt(0);
            assertEquals(activity.getString(R.string.screen_time_period,
                            time.format(Instant.ofEpochMilli(latestStart)),
                            time.format(Instant.ofEpochMilli(latestStart + duration + gap)),
                            activity.getString(R.string.screen_time_minutes, duration / 60_000L)),
                    grouped.getText().toString());
            assertTrue(grouped.isClickable());
            grouped.performClick();
            final LinearLayout pieces = (LinearLayout) firstDetails.getChildAt(1);
            assertEquals(2, pieces.getChildCount());
            grouped.performClick();
            assertEquals(6, firstDetails.getChildCount());
            final View screen = fragment.requireView();
            final float density = screen.getResources().getDisplayMetrics().density;
            screen.measure(View.MeasureSpec.makeMeasureSpec(Math.round(320 * density), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(Math.round(640 * density), View.MeasureSpec.EXACTLY));
            screen.layout(0, 0, screen.getMeasuredWidth(), screen.getMeasuredHeight());
            assertTrue(firstRow.getChildAt(0).getRight() <= firstRow.getChildAt(1).getLeft());
            assertTrue(firstRow.getChildAt(1).getRight() <= firstRow.getChildAt(2).getLeft());
            assertEquals(1, ((TextView) firstDetails.getChildAt(0)).getLineCount());
            final View showAll = firstDetails.getChildAt(3);
            assertTrue(showAll.isClickable());
            showAll.performClick();
            assertEquals(6, firstDetails.getChildCount());
            assertTrue(((TextView) firstDetails.getChildAt(3)).getText().toString()
                    .startsWith(time.format(Instant.ofEpochMilli(today + spacing))));
            final LinearLayout shortList = (LinearLayout) firstDetails.getChildAt(5);
            assertEquals(View.GONE, shortList.getVisibility());
            firstDetails.getChildAt(4).performClick();
            assertEquals(View.VISIBLE, shortList.getVisibility());
            assertEquals(1, shortList.getChildCount());
            final String shortStart = time.format(Instant.ofEpochMilli(today + spacing / 3));
            final String shortEnd = time.format(Instant.ofEpochMilli(today + spacing / 3 + 10_000));
            assertEquals(activity.getString(R.string.screen_time_period, shortStart, shortEnd,
                            activity.getString(R.string.screen_time_less_than_minute)),
                    ((TextView) shortList.getChildAt(0)).getText().toString());

            second.getChildAt(0).performClick();
            assertEquals(View.GONE, firstDetails.getVisibility());
            assertEquals(View.VISIBLE, secondDetails.getVisibility());
            final long keyboardStart = today + 5 * spacing;
            assertEquals(activity.getString(R.string.screen_time_period,
                            time.format(Instant.ofEpochMilli(keyboardStart)),
                            time.format(Instant.ofEpochMilli(keyboardStart + 1_500)),
                            activity.getString(R.string.screen_time_less_than_minute)),
                    ((TextView) secondDetails.getChildAt(0)).getText().toString());

            final ImageButton sort = screen.findViewById(R.id.screen_time_app_sort);
            assertEquals(activity.getString(R.string.screen_time_sort), sort.getContentDescription().toString());
            assertEquals("example.video", firstAppLabel(apps));
            sort.performClick();
            final ListPopupWindow firstMenu = ShadowListPopupWindow.getLatestListPopupWindow();
            final Rect menuPadding = new Rect();
            assertTrue(firstMenu.getBackground().getPadding(menuPadding));
            assertEquals(Math.round(6 * density), menuPadding.top);
            assertEquals(menuPadding.top, menuPadding.bottom);
            assertEquals(0, firstMenu.getListView().getPaddingTop());
            assertEquals(0, firstMenu.getListView().getPaddingBottom());
            assertEquals(0, firstMenu.getListView().getDividerHeight());
            assertEquals(0, firstMenu.getListView().getCheckedItemPosition());
            assertEquals("example.video", firstAppLabel(apps));
            firstMenu.dismiss();
            assertEquals("example.video", firstAppLabel(apps));
            sort.performClick();
            final ListPopupWindow chooseRecent = ShadowListPopupWindow.getLatestListPopupWindow();
            assertTrue(chooseRecent.performItemClick(1));
            assertEquals(activity.getString(R.string.screen_time_input_method_app, "example.keyboard"),
                    firstAppLabel(apps));
            sort.performClick();
            final ListPopupWindow chooseDuration = ShadowListPopupWindow.getLatestListPopupWindow();
            assertEquals(1, chooseDuration.getListView().getCheckedItemPosition());
            assertTrue(chooseDuration.performItemClick(0));
            assertEquals("example.video", firstAppLabel(apps));
        }
    }

    private String firstAppLabel(LinearLayout apps) {
        final LinearLayout group = (LinearLayout) apps.getChildAt(0);
        final LinearLayout row = (LinearLayout) group.getChildAt(0);
        return ((TextView) row.getChildAt(0)).getText().toString();
    }

    private void addPeriod(ShadowUsageStatsManager usage, String app, long start, long duration) {
        addPeriod(usage, app, "Main", start, duration);
    }

    private void addPeriod(ShadowUsageStatsManager usage, String app, String className, long start, long duration) {
        usage.addEvent(EventBuilder.buildEvent().setPackage(app).setClass(className)
                .setEventType(ACTIVITY_RESUMED).setTimeStamp(start).build());
        usage.addEvent(EventBuilder.buildEvent().setPackage(app).setClass(className)
                .setEventType(ACTIVITY_PAUSED).setTimeStamp(start + duration).build());
    }
}
